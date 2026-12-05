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
package io.mohs.engine;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import io.mohs.core.Mohs;
import io.mohs.core.MohsLifecycle;
import io.mohs.core.SubmissionOptions;
import io.mohs.core.TimePrecision;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.event.Enqueued;
import io.mohs.core.event.ExecutionEvent;
import io.mohs.core.execution.Execution;
import io.mohs.core.job.JobKey;
import io.mohs.core.job.JobRef;
import io.mohs.core.resource.MohsRunner;
import io.mohs.core.schedule.Misfire;
import io.mohs.core.schedule.OnDemandSpec;
import io.mohs.store.jdbc.JdbcBatchStore;
import io.mohs.store.jdbc.JdbcHistoryStore;
import io.mohs.store.jdbc.JdbcJobStore;
import io.mohs.store.jdbc.JdbcLeaseStore;
import io.mohs.store.jdbc.JdbcNodeStore;
import io.mohs.store.jdbc.JdbcSubmissionStore;
import io.mohs.store.jdbc.JdbcWorkQueue;
import io.mohs.store.jdbc.delegate.H2JdbcDelegate;
import io.mohs.test.MutableClock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * {@code ScheduleCommand}'s terminal against the real JDBC ports (H2) — the Idempotent Receiver (EIP)
 * contract depends on {@code mohs_idempotency}'s primary-key conflict in the schema, so a mocked store
 * would prove nothing here.
 */
class JdbcSubmissionFacadeTest {

    private static final Instant NOW = Instant.parse("2026-08-15T12:00:00Z");

    record Handler() {
    }

    private DataSource dataSource;
    private MutableClock clock;
    private Mohs mohs;
    private final AtomicInteger wakes = new AtomicInteger();
    /**
     * Delivered synchronously ({@code Runnable::run} as the event executor), so publication order is observable without latches.
     */
    private final List<ExecutionEvent> published = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        dataSource = freshH2DataSource();
        clock = new MutableClock(NOW, ZoneId.of("UTC"));
        JdbcJobStore jobStore = new JdbcJobStore(dataSource, clock, new H2JdbcDelegate());
        JdbcBatchStore batchStore = new JdbcBatchStore(dataSource, new H2JdbcDelegate());
        JdbcHistoryStore historyStore = new JdbcHistoryStore(dataSource, new H2JdbcDelegate());
        JdbcWorkQueue workQueue = new JdbcWorkQueue(dataSource, new H2JdbcDelegate());
        JdbcLeaseStore leaseStore = new JdbcLeaseStore(dataSource, new H2JdbcDelegate());
        var handlers = new HandlerRegistry();
        handlers.register(
                JobKey.of("welcome-email"), (_, _) -> {
                }, String.class
        );
        mohs = new MohsImpl(
                jobStore,
                workQueue,
                historyStore,
                leaseStore,
                new JdbcSubmissionStore(dataSource, new H2JdbcDelegate(), Duration.ofDays(7)),
                new JdbcNodeStore(dataSource, new H2JdbcDelegate()),
                mock(RateLimitStore.class),
                handlers,
                clock,
                mock(MohsLifecycle.class),
                batchStore,
                new RunnerRegistry(List.of(MohsRunner.io("io").build())),
                wakes::incrementAndGet,
                List.of(published::add),
                Runnable::run
        );
        jobStore.upsert(JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        ));
    }

    private static DataSource freshH2DataSource() {
        JdbcDataSource h2 = new JdbcDataSource();
        h2.setURL("jdbc:h2:mem:schedule-command-test-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        h2.setUser("sa");
        h2.setPassword("");
        new ResourceDatabasePopulator(new ClassPathResource("schema-h2.sql")).execute(h2);
        return h2;
    }

    private int executionCount() {
        Integer count = new JdbcTemplate(dataSource).queryForObject(
                "SELECT COUNT(*) FROM mohs_execution",
                Integer.class
        );
        return count == null ? 0 : count;
    }

    /**
     * The host application's own transaction, the one the enqueue unit joins.
     */
    private TransactionTemplate hostTransaction() {
        return new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    /**
     * The local wake-up tier: an already-due terminal fires the local signal; a future schedule does not — waking the loop for a row that is still invisible would be a wasted lap.
     */
    @Test
    void aDueTerminalFiresTheLocalWakeSignalAndAFutureOneDoesNot() {
        mohs.enqueue(
                JobRef.of("welcome-email", String.class),
                "hello",
                SubmissionOptions.defaults()
        );
        assertThat(wakes.get()).isEqualTo(1);

        mohs.scheduleAfter(
                JobRef.of("welcome-email", String.class),
                "hello",
                Duration.ofHours(1),
                SubmissionOptions.defaults()
        );
        assertThat(wakes.get()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 100, 200, 300, 400, 500, 600, 700, 800, 900})
    void immediateTerminalsWakeEvenWhenReceiptRoundingIsAheadOfTheClock(long fraction) {
        clock.setTo(NOW.plusNanos(fraction));
        var ref = JobRef.of("welcome-email", String.class);
        var options = SubmissionOptions.defaults();
        var receipts = List.of(
                mohs.enqueue(ref, "a", options),
                mohs.scheduleAfter(ref, "b", Duration.ZERO, options),
                mohs.scheduleAt(ref, "c", clock.instant(), options)
        );

        assertThat(wakes).hasValue(3);
        assertThat(receipts).allSatisfy(receipt -> {
            assertThat(receipt.scheduledAt()).isEqualTo(TimePrecision.eligible(clock.instant()));
            assertThat(mohs.findExecution(receipt.executionId()).orElseThrow().scheduledAt())
                    .isEqualTo(receipt.scheduledAt());
        });
        var queue = new JdbcWorkQueue(dataSource, new H2JdbcDelegate());
        assertThat(queue.countVisible(clock.instant())).isEqualTo(fraction == 0 ? 3 : 0);
        clock.advance(Duration.ofNanos(1000));
        assertThat(queue.countVisible(clock.instant())).isEqualTo(3);
    }

    @Test
    void roundedWakeWaitsForCommitAndDeduplicationAndRollbackDoNotSignal() {
        clock.setTo(NOW.plusNanos(400));
        var ref = JobRef.of("welcome-email", String.class);
        var options = SubmissionOptions.defaults().withIdempotencyKey("fractional");
        Enqueued receipt = hostTransaction().execute(_ -> {
            var accepted = mohs.enqueue(ref, "hello", options);
            assertThat(wakes).hasValue(0);
            return accepted;
        });
        assertThat(wakes).hasValue(1);
        assertThat(mohs.enqueue(ref, "hello", options)).isEqualTo(receipt);
        assertThat(wakes).hasValue(1);
        hostTransaction().executeWithoutResult(status -> {
            mohs.enqueue(ref, "rolled back", SubmissionOptions.defaults());
            status.setRollbackOnly();
        });
        assertThat(wakes).hasValue(1);
        assertThat(executionCount()).isEqualTo(1);
        assertThat(published).containsExactly(receipt);
    }

    @Test
    void aFutureRequestWakesOnlyIfItsRequestedInstantIsReachedByCommit() {
        var ref = JobRef.of("welcome-email", String.class);
        var when = NOW.plusNanos(400);
        mohs.scheduleAt(ref, "still future", when, SubmissionOptions.defaults());
        assertThat(wakes).hasValue(0);
        hostTransaction().executeWithoutResult(_ -> {
            mohs.scheduleAt(ref, "due at commit", when, SubmissionOptions.defaults());
            assertThat(wakes).hasValue(0);
            clock.setTo(when);
        });
        assertThat(wakes).hasValue(1);
        assertThat(new JdbcWorkQueue(dataSource, new H2JdbcDelegate()).countVisible(clock.instant())).isZero();
    }

    @Test
    void schedulingWithAnUnknownJobFailsWithAnErrorThatTeaches() {
        assertThatThrownBy(() -> mohs.enqueue(
                JobRef.of("ghost", String.class),
                "payload",
                SubmissionOptions.defaults()
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JobRegistration");
    }

    /**
     * Audit labels never grant membership of an automatic series.
     */
    @Test
    void schedulerActorRemainsAManualSubmissionInEveryCase() {
        for (String forged : new String[]{Execution.SCHEDULER_ACTOR, "Scheduler", " scheduler ", "SCHEDULER"}) {
            Enqueued receipt = mohs.enqueue(
                    JobRef.of("welcome-email", String.class),
                    "hello",
                    SubmissionOptions.defaults().withActor(forged)
            );
            assertThat(mohs.findExecution(receipt.executionId()).orElseThrow().actor()).isEqualTo(forged);
        }
    }

    /**
     * The header's use case: a client resends the POST after a network timeout — the same receipt, zero duplication.
     */
    @Test
    void sameIdempotencyKeyReturnsTheOriginalReceiptWithoutDuplicating() {
        Enqueued first = mohs.enqueue(
                JobRef.of("welcome-email", String.class),
                "hello",
                SubmissionOptions.defaults().withIdempotencyKey("req-1")
        );

        Enqueued retry = mohs.enqueue(
                JobRef.of("welcome-email", String.class),
                "hello",
                SubmissionOptions.defaults().withIdempotencyKey("req-1")
        );

        assertThat(retry.executionId()).isEqualTo(first.executionId());
        assertThat(retry.scheduledAt()).isEqualTo(first.scheduledAt());
        assertThat(executionCount()).isEqualTo(1);
        // The deduplicated repeat accepted nothing, so it announces nothing
        assertThat(published).containsExactly(first);
    }

    /**
     * The receipt is also the event: with no transaction bound, the enqueue is durable when the terminal returns and the listeners hear it then.
     */
    @Test
    void aTerminalPublishesTheEnqueuedReceiptToTheListeners() {
        Enqueued receipt = mohs.enqueue(
                JobRef.of("welcome-email", String.class),
                "hello",
                SubmissionOptions.defaults().withActor("ana")
        );

        assertThat(published).containsExactly(receipt);
    }

    /**
     * Inside a host transaction the enqueue unit joins it, so the execution is not durable until the
     * HOST commits — and the listeners must not hear of an execution a rollback could still erase.
     */
    @Test
    void insideAHostTransactionEnqueuedIsPublishedOnlyAfterTheHostsCommit() {
        Enqueued receipt = hostTransaction().execute(_ -> {
            Enqueued inside = mohs.enqueue(
                    JobRef.of("welcome-email", String.class),
                    "hello",
                    SubmissionOptions.defaults()
            );
            assertThat(published).as("not before the host commits").isEmpty();
            assertThat(wakes).as("the local wake waits for the same commit").hasValue(0);
            return inside;
        });

        assertThat(published).containsExactly(receipt);
        assertThat(wakes).hasValue(1);
    }

    /**
     * A batch is N executions accepted at once: one {@code Enqueued} per member, and only once the batch is durable.
     */
    @Test
    void aBatchPublishesOneEnqueuedPerMemberOnceDurable() {
        mohs.batch(
                "nightly", members -> {
                    members.add(JobRef.of("welcome-email", String.class), "a");
                    members.add(JobRef.of("welcome-email", String.class), "b");
                }
        );

        assertThat(published).hasSize(2).allMatch(Enqueued.class::isInstance);
        assertThat(published).map(event -> ((Enqueued) event).executionId().value())
                .containsExactlyInAnyOrderElementsOf(
                        new JdbcTemplate(dataSource).queryForList(
                                "SELECT execution_id FROM mohs_execution",
                                String.class
                        ));
    }

    @Test
    void aHostRollbackOfABatchPublishesNoMemberEnqueued() {
        hostTransaction().executeWithoutResult(status -> {
            mohs.batch("nightly", members -> members.add(JobRef.of("welcome-email", String.class), "a"));
            status.setRollbackOnly();
        });

        assertThat(executionCount()).isZero();
        assertThat(published).isEmpty();
    }

    @Test
    void aHostRollbackErasesTheExecutionAndItsEnqueuedIsNeverPublished() {
        hostTransaction().executeWithoutResult(status -> {
            mohs.enqueue(
                    JobRef.of("welcome-email", String.class),
                    "hello",
                    SubmissionOptions.defaults()
            );
            status.setRollbackOnly();
        });

        assertThat(executionCount()).isZero();
        assertThat(published).isEmpty();
    }

    @Test
    void distinctIdempotencyKeysProduceDistinctExecutions() {
        Enqueued first = mohs.enqueue(
                JobRef.of("welcome-email", String.class),
                "hello",
                SubmissionOptions.defaults().withIdempotencyKey("req-1")
        );
        Enqueued second = mohs.enqueue(
                JobRef.of("welcome-email", String.class),
                "hello",
                SubmissionOptions.defaults().withIdempotencyKey("req-2")
        );

        assertThat(second.executionId()).isNotEqualTo(first.executionId());
        assertThat(executionCount()).isEqualTo(2);
    }

    /**
     * Refused at the call, not at the write: a dialect that truncated it would let two keys collide and deduplicate a new schedule away.
     */
    @Test
    void aBlankIdempotencyKeyIsRefusedBeforeAnyWrite() {
        assertThatThrownBy(() -> SubmissionOptions.defaults().withIdempotencyKey("  "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("spaces are not allowed");
        assertThat(executionCount()).isZero();
    }

    @Test
    void anIdempotencyKeyWiderThanTheColumnIsRefusedBeforeAnyWrite() {
        assertThatThrownBy(() -> SubmissionOptions.defaults().withIdempotencyKey("k".repeat(256)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("255");
        assertThat(executionCount()).isZero();
    }

    @Test
    void executionsWithoutAnIdempotencyKeyNeverCollide() {
        mohs.enqueue(
                JobRef.of("welcome-email", String.class),
                "hello",
                SubmissionOptions.defaults()
        );
        mohs.enqueue(
                JobRef.of("welcome-email", String.class),
                "hello",
                SubmissionOptions.defaults()
        );

        assertThat(executionCount()).isEqualTo(2);
    }

    /**
     * The showcase scenario: deduplication INSIDE the host's transaction. The Idempotent Receiver's
     * primary-key conflict must not doom the caller's transaction — the savepoint (NESTED in
     * {@code JdbcSubmissionStore}) undoes only the enqueue unit, the connection stays healthy (on
     * Postgres, without a savepoint it would be aborted — 25P02) and the host's commit remains possible.
     * With REQUIRED this blew up with an {@code UnexpectedRollbackException} AFTER we had returned a
     * successful receipt.
     */
    @Test
    void duplicateIdempotencyKeyInsideAHostTransactionLeavesItCommittable() {
        Enqueued[] receipts = new Enqueued[2];

        hostTransaction().executeWithoutResult(_ -> {
            receipts[0] = mohs.enqueue(
                    JobRef.of("welcome-email", String.class),
                    "hello",
                    SubmissionOptions.defaults().withIdempotencyKey("req-1")
            );
            receipts[1] = mohs.enqueue(
                    JobRef.of("welcome-email", String.class),
                    "hello",
                    SubmissionOptions.defaults().withIdempotencyKey("req-1")
            );
        });

        assertThat(receipts[1].executionId()).isEqualTo(receipts[0].executionId());
        assertThat(executionCount()).isEqualTo(1);
    }

    /**
     * The real retry race: two simultaneous POSTs with the same key — the database decides, and both receive the same receipt.
     */
    @Test
    void concurrentSchedulesWithTheSameKeyConvergeOnASingleExecution() throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        Callable<Enqueued> schedule = () -> {
            barrier.await();
            return mohs.enqueue(
                    JobRef.of("welcome-email", String.class),
                    "hello",
                    SubmissionOptions.defaults().withIdempotencyKey("req-1")
            );
        };

        Future<Enqueued> futureA = executor.submit(schedule);
        Future<Enqueued> futureB = executor.submit(schedule);
        Enqueued a = futureA.get(10, TimeUnit.SECONDS);
        Enqueued b = futureB.get(10, TimeUnit.SECONDS);
        executor.shutdown();
        assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        assertThat(a.executionId()).isEqualTo(b.executionId());
        assertThat(executionCount()).isEqualTo(1);
    }
}
