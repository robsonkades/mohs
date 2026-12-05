/*
 * Copyright 2026 The Mohs Authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.mohs.autoconfigure;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import io.mohs.core.JobRequestScheduler;
import io.mohs.core.Mohs;
import io.mohs.core.SubmissionOptions;
import io.mohs.core.definition.JobRegistration;
import io.mohs.core.definition.OnDemandJob;
import io.mohs.core.execution.ExecutionState;
import io.mohs.core.job.JobKey;
import io.mohs.core.job.JobRef;
import io.mohs.core.job.JobRequest;
import io.mohs.core.schedule.IntervalSpec;
import io.mohs.core.schedule.RecurringOptions;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

class JobRequestSchedulerTest {
    record SendInvoice(long invoiceId) implements JobRequest {
    }

    record ArchiveInvoice(long invoiceId) implements JobRequest {
    }

    record UnknownRequest() implements JobRequest {
    }

    @Configuration(proxyBeanMethods = false)
    static class Invoices {
        final List<JobRequest> processed = new CopyOnWriteArrayList<>();

        @OnDemandJob("send-invoice")
        void send(SendInvoice request) {
            processed.add(request);
        }

        @Bean
        JobRegistration<ArchiveInvoice> archive() {
            return JobRegistration.forRequest("archive-invoice", ArchiveInvoice.class, processed::add);
        }
    }

    @Test
    void requestsUseTheRegisteredContractAndExecuteAfterRestart() {
        DataSource database = ProgrammaticJobsTest.database();
        var application = ProgrammaticJobsTest.baseRunner(database).withUserConfiguration(Invoices.class);
        var send = new SendInvoice(4711);
        var archive = new ArchiveInvoice(4712);
        application.run(context -> {
            var jobs = context.getBean(JobRequestScheduler.class);
            var options = SubmissionOptions.defaults().withActor("billing").withIdempotencyKey("invoice-4711");
            var receipt = jobs.enqueue(send, options);
            assertThat(receipt.jobKey()).isEqualTo(JobKey.of("send-invoice"));
            assertThat(receipt.actor()).isEqualTo("billing");
            assertThat(jobs.enqueue(send, options)).isEqualTo(receipt);

            var archived = jobs.scheduleAfter(archive, Duration.ZERO);
            assertThat(archived.jobKey()).isEqualTo(JobKey.of("archive-invoice"));
            Clock clock = context.getBean("mohsClock", Clock.class);
            Instant tomorrow = clock.instant().truncatedTo(ChronoUnit.SECONDS).plus(Duration.ofDays(1));
            var later = jobs.scheduleAt(new SendInvoice(4713), tomorrow);
            assertThat(later.scheduledAt()).isEqualTo(tomorrow);
            var recurrence = jobs.scheduleRecurring(
                    "daily-archive",
                    archive,
                    IntervalSpec.fixedRate(Duration.ofDays(1)),
                    RecurringOptions.defaults().withStartPaused(true)
            );
            assertThat(recurrence.key()).isEqualTo(JobKey.of("daily-archive"));
            assertThat(context.getBean(Invoices.class).processed).isEmpty();
            assertThatThrownBy(() -> jobs.enqueue(new UnknownRequest()))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(UnknownRequest.class.getName());
        });

        application.run(context -> {
            var invoices = context.getBean(Invoices.class);
            context.getBean(Mohs.class).lifecycle().start();
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(invoices.processed).containsExactlyInAnyOrder(send, archive));
        });
    }

    @Test
    void aTypedBatchRunsMixedRequestsAndRejectsAnInvalidMemberAtomically() {
        DataSource database = ProgrammaticJobsTest.database();
        ProgrammaticJobsTest.baseRunner(database).withUserConfiguration(Invoices.class).run(context -> {
            var jobs = context.getBean(JobRequestScheduler.class);
            var mohs = context.getBean(Mohs.class);
            var send = new SendInvoice(4711);
            var archive = new ArchiveInvoice(4712);
            assertThatThrownBy(() -> jobs.batch("invalid", members -> {
                members.add(send);
                members.add(new UnknownRequest());
            })).isInstanceOf(IllegalArgumentException.class).hasMessageContaining(UnknownRequest.class.getName());
            var jdbc = new JdbcTemplate(database);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mohs_batches", Long.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mohs_execution", Long.class)).isZero();

            var batch = jobs.batch("billing", members -> {
                members.add(send);
                members.add(archive);
            });
            assertThat(mohs.findBatch(batch.batchId()).orElseThrow().pending()).isEqualTo(2);
            mohs.lifecycle().start();
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                var progress = mohs.findBatch(batch.batchId()).orElseThrow();
                assertThat(progress.succeeded()).isEqualTo(2);
                assertThat(context.getBean(Invoices.class).processed).containsExactlyInAnyOrder(send, archive);
            });
        });
    }

    @Test
    void aLateAsyncFailureIsRetriedAndSuccessWaitsForTheStage() {
        var first = new CompletableFuture<Void>();
        var second = new CompletableFuture<Void>();
        var enteredFirst = new CountDownLatch(1);
        var enteredSecond = new CountDownLatch(1);
        var attempts = new AtomicInteger();
        var job = JobRegistration.forAsyncRequest("send-invoice", SendInvoice.class, request -> {
            if (attempts.incrementAndGet() == 1) {
                enteredFirst.countDown();
                return first;
            }
            enteredSecond.countDown();
            return second;
        });
        ProgrammaticJobsTest.baseRunner(ProgrammaticJobsTest.database())
                .withBean("sender", JobRegistration.class, () -> job)
                .run(context -> {
                    var mohs = context.getBean(Mohs.class);
                    var jobs = context.getBean(JobRequestScheduler.class);
                    var id = jobs.enqueue(new SendInvoice(4711)).executionId();
                    mohs.lifecycle().start();
                    try {
                        assertThat(enteredFirst.await(10, TimeUnit.SECONDS)).isTrue();
                        first.completeExceptionally(new IllegalStateException("mail service unavailable"));
                        assertThat(enteredSecond.await(10, TimeUnit.SECONDS)).isTrue();
                        assertThat(mohs.findExecution(id).orElseThrow().state()).isEqualTo(ExecutionState.RUNNING);
                        second.complete(null);
                        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                            var execution = mohs.findExecution(id).orElseThrow();
                            assertThat(execution.state()).isEqualTo(ExecutionState.SUCCEEDED);
                            assertThat(execution.lastAttempt().orElseThrow().number()).isEqualTo(2);
                        });
                    } finally {
                        first.cancel(false);
                        second.cancel(false);
                    }
                });
    }

    @Test
    void twoExecutablesCannotClaimTheSameRequestType() {
        var job = JobRef.of("second-sender", SendInvoice.class, "invoice-v2");
        var application = ProgrammaticJobsTest.baseRunner(ProgrammaticJobsTest.database())
                .withUserConfiguration(Invoices.class)
                .withBean("otherSender", JobRegistration.class, () -> JobRegistration.of(job, (request, context) -> {
                    throw new AssertionError("startup invoked the duplicate handler");
                }));
        application.run(context -> assertThat(context.getStartupFailure())
                .hasStackTraceContaining(SendInvoice.class.getName())
                .hasStackTraceContaining("send-invoice")
                .hasStackTraceContaining("second-sender"));
    }
}
