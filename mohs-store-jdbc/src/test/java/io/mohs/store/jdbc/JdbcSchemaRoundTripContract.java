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
package io.mohs.store.jdbc;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import javax.sql.DataSource;

import io.mohs.core.RateLimitSnapshot;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.event.Enqueued;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.job.JobKey;
import io.mohs.core.resource.RateLimit;
import io.mohs.core.schedule.Misfire;
import io.mohs.core.schedule.OnDemandSpec;
import io.mohs.engine.BatchCounters;
import io.mohs.engine.HistoryStore;
import io.mohs.engine.StoredJob;
import io.mohs.engine.SubmissionStore;
import io.mohs.store.jdbc.delegate.JdbcDelegate;
import io.mohs.test.InputFixtures;
import io.mohs.test.MutableClock;
import io.mohs.test.TestIds;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The concrete suites install a fresh vendor schema before each store operation is tested.
 */
abstract class JdbcSchemaRoundTripContract {

    record WelcomeEmail(String user, int age) {
    }

    DataSource dataSource;
    JdbcDelegate delegate;
    private MutableClock clock;

    final void setUpSchema(DataSource source, JdbcDelegate dialect) {
        dataSource = source;
        delegate = dialect;
        clock = new MutableClock(Instant.parse("2026-08-13T00:00:00Z"), ZoneId.of("UTC"));
    }

    @Test
    void jobStoreRoundTrips() {
        JobDefinition definition = storeWelcomeEmailJob();
        var jobs = new JdbcJobStore(dataSource, clock, delegate);
        var stored = jobs.find(JobKey.of("welcome-email"));

        assertThat(stored).map(StoredJob::definition).contains(definition);
    }

    final JobDefinition storeWelcomeEmailJob() {
        var definition = JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withRunner("io"),
                Misfire.IGNORE,
                false
        );
        new JdbcJobStore(dataSource, clock, delegate).upsert(definition);
        return definition;
    }

    @Test
    void historyStoreRoundTripsTheStoredPayload() {
        storeWelcomeEmailJob();
        var store = new JdbcHistoryStore(dataSource, delegate);
        var id = ExecutionId.of("01991337-0000-7000-8000-000000000002");

        submitEmail(id, clock.instant(), null);
        HistoryStore.PayloadBatch batch = store.findPayloads(List.of(id));

        assertThat(batch.unreadable()).isEmpty();
        var payload = batch.rows().get(id).payload();
        assertThat(InputFixtures.decode(payload, WelcomeEmail.class)).isEqualTo(new WelcomeEmail("ana", 31));
    }

    @Test
    void idempotencyPrimaryKeyRejectsDuplicatesAndAllowsNullKeys() {
        storeWelcomeEmailJob();
        var store = new JdbcHistoryStore(dataSource, delegate);
        Instant when = clock.instant();
        var original = ExecutionId.of("01991337-0000-7000-8000-000000000052");
        var duplicate = ExecutionId.of(TestIds.value("idem-2"));

        submitEmail(original, when, "req-1");
        assertThatThrownBy(() -> submitEmail(duplicate, when, "req-1")).isInstanceOf(DuplicateKeyException.class);
        submitEmail(ExecutionId.of(TestIds.value("idem-3")), when, null);
        submitEmail(ExecutionId.of(TestIds.value("idem-4")), when, null);

        var receipt = store.findReceiptByIdempotencyKey(JobKey.of("welcome-email"), "req-1");
        assertThat(receipt).map(Enqueued::executionId).contains(original);
    }

    final void submitEmail(ExecutionId id, Instant when, @Nullable String idempotencyKey) {
        var job = JobKey.of("welcome-email");
        var payload = InputFixtures.encode(job, new WelcomeEmail("ana", 31));
        var execution = new SubmissionStore.NewExecution(
                id,
                job,
                0,
                20,
                when,
                when,
                "application",
                null,
                idempotencyKey,
                payload,
                SubmissionStore.Origin.MANUAL,
                null
        );
        TestSubmissions.accept(dataSource, delegate, List.of(execution));
    }

    @Test
    void batchStoreRoundTrips() {
        JdbcBatchStore store = new JdbcBatchStore(dataSource, delegate);

        TestWork.batch(dataSource, delegate, "01991337-0000-7000-8000-00000000000e", "nightly", 10);
        BatchCounters counters = store.find("01991337-0000-7000-8000-00000000000e").orElseThrow();

        assertThat(counters.total()).isEqualTo(10);
    }

    @Test
    void rateLimitStoreRoundTrips() {
        JdbcRateLimitStore store = new JdbcRateLimitStore(dataSource, delegate);
        RateLimit rateLimit = new RateLimit("smtp", 100, Duration.ofMinutes(1));

        store.upsert(rateLimit);

        assertThat(store.find("smtp").map(RateLimitSnapshot::rateLimit)).contains(rateLimit);
    }

    /**
     * The token bucket lives in two columns, and {@code refilled_at} is the one carrying the fraction: the
     * refill counts tokens from the time elapsed since it and writes back the instant advanced by what it
     * converted — never "now".
     *
     * <p>If the delegate swallows that instant's sub-second fraction, the bucket wakes with the wrong age:
     * older releases an extra token and blows precisely the limit protecting the external resource;
     * younger holds a job back without a single error in the log. Until now the {@code charge} path only
     * ran on H2.
     *
     * <p>The arithmetic is chosen so as not to absorb the error. At 100/min a token comes every 600ms, the
     * row is born at {@code .500} and the second charge comes 1s later: with the fraction intact the
     * elapsed time yields exactly 1 token and 50 remain. What this test catches is a deviation of
     * {@code refilled_at} from 200ms into the past (giving 51) or beyond 400ms into the future (giving 49)
     * — a whole-second column falls outside on both sides: truncating gives 51, rounding gives 49,
     * measured by degrading MySQL to a {@code DATETIME} with no declared precision. Finer loss passes
     * here, and is harmless within any real limit's per-token interval.
     */
    @Test
    void chargingAcrossATokenBoundaryProvesRefilledAtKeepsItsFraction() {
        clock.advance(Duration.ofMillis(500));
        JdbcRateLimitStore store = new JdbcRateLimitStore(
                dataSource,
                TestDatabaseClock.at(delegate, clock)
        );
        store.upsert(new RateLimit("smtp", 100, Duration.ofMinutes(1)));

        assertThat(store.charge("smtp", 50)).isTrue();
        clock.advance(Duration.ofSeconds(1));
        assertThat(store.charge("smtp", 1)).isTrue();

        assertThat(store.available("smtp")).isEqualTo(50);
    }

    /**
     * Executes both retention deletes against the installed vendor schema.
     */
    @Test
    void historySweepRoundTripsTheDialectShapes() {
        JdbcHistoryStore store = new JdbcHistoryStore(dataSource, delegate);
        JdbcTemplate raw = new JdbcTemplate(dataSource);
        Instant old = clock.instant().minus(Duration.ofDays(60));
        long ms = old.toEpochMilli();
        String executionId = "%08x-%04x-7fff-8fff-000000000001".formatted(ms >>> 16, ms & 0xFFFF);
        String batchId = "%08x-%04x-7fff-8fff-000000000002".formatted(ms >>> 16, ms & 0xFFFF);
        raw.update(
                "INSERT INTO mohs_batches (id, name, total, succeeded, failed, created_at) VALUES (?, 'nightly', 1, 1, 0, ?)",
                batchId,
                delegate.splitTimestamp(old)
        );
        raw.update(
                """
                        INSERT INTO mohs_execution (execution_id, job_key, shard, priority, state, scheduled_at, created_at,
                            finished_at, actor, batch_id, payload, input_contract)
                        VALUES (?, 'welcome-email', 0, 20, 'SUCCEEDED', ?, ?, ?, 'test', ?, '{}', 'x')
                        """, executionId, delegate.splitTimestamp(old), delegate.splitTimestamp(old),
                delegate.splitTimestamp(old), batchId
        );
        raw.update(
                """
                        UPDATE mohs_execution SET last_attempt_number = 1, last_attempt_node_id = '01991337-0000-7000-8000-000000000065', last_attempt_started_at = ?, last_attempt_finished_at = ?, last_attempt_outcome = 'SUCCEEDED'
                        WHERE execution_id = ?
                        """, delegate.splitTimestamp(old), delegate.splitTimestamp(old), executionId
        );

        assertThat(store.pruneHistoryBefore(clock.instant().minus(Duration.ofDays(30)), 100))
                .isEqualTo(new HistoryStore.PrunedHistory(1, 1));
    }
}
