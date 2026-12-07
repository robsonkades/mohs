/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import io.mohs.core.EngineState;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.job.JobKey;
import io.mohs.core.schedule.Misfire;
import io.mohs.core.schedule.OnDemandSpec;
import io.mohs.engine.Shards;
import io.mohs.engine.SubmissionStore;
import io.mohs.engine.WorkQueue;
import io.mohs.store.jdbc.delegate.JdbcDelegate;
import io.mohs.test.InputFixtures;
import io.mohs.test.TestIds;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

abstract class JdbcWorkQueueContract {
    static final Instant NOW = Instant.parse("2026-08-22T12:00:00Z");

    DataSource dataSource;
    JdbcTemplate rawJdbcTemplate;
    JdbcWorkQueue queue;
    private JdbcDelegate dialect;

    final void setUpQueue(DataSource source, JdbcDelegate delegate, String... nodeIds) {
        dataSource = source;
        dialect = delegate;
        rawJdbcTemplate = new JdbcTemplate(source);
        for (String nodeId : nodeIds) {
            TestSessions.seed(source, delegate, nodeId, EngineState.RUNNING, Duration.ofMinutes(5));
        }
        queue = new JdbcWorkQueue(source, delegate);
    }

    final WorkQueue.ReadyEntry entry(String id, String jobName, int priority, int attempt, Instant visibleAt) {
        var jobKey = JobKey.of(jobName);
        var executionId = ExecutionId.of(id);
        var jobs = new JdbcJobStore(dataSource, Clock.fixed(NOW, ZoneOffset.UTC), dialect);
        jobs.upsert(JobDefinition.of(jobName, new OnDemandSpec(), JobOptions.defaults(), Misfire.IGNORE, false));
        var execution = new SubmissionStore.NewExecution(
                executionId,
                jobKey,
                0,
                priority,
                visibleAt,
                NOW,
                "test",
                null,
                null,
                InputFixtures.encode(jobKey, "payload"),
                SubmissionStore.Origin.MANUAL,
                null
        );
        TestWork.history(dataSource, dialect, List.of(execution));
        return new WorkQueue.ReadyEntry(executionId, jobKey, 0, priority, attempt, visibleAt);
    }

    final void ready(WorkQueue.ReadyEntry... entries) {
        TestWork.ready(dataSource, dialect, List.of(entries));
    }

    static WorkQueue.ReadyEntry shardedEntry(String id, int shard, Instant visibleAt) {
        return new WorkQueue.ReadyEntry(ExecutionId.of(id), JobKey.of("job-a"), shard, 20, 1, visibleAt);
    }

    /**
     * Each JDBC driver binds the shard list used to probe for visible work.
     */
    @Test
    void visibilityProbesSeeOnlyDueEntriesInOwnedShards() {
        List<Integer> owned = IntStream.range(0, Shards.SHARD_COUNT)
                .filter(shard -> shard % 2 == 0)
                .boxed()
                .toList();
        assertThat(queue.hasVisibleWork(owned, NOW)).isFalse();

        ready(shardedEntry("01991337-0000-7000-8000-000000000023", 7, NOW.minusSeconds(1)));
        assertThat(queue.hasVisibleWork(owned, NOW)).as("another node's shard").isFalse();

        ready(shardedEntry("01991337-0000-7000-8000-000000000031", 8, NOW.plusSeconds(60)));
        assertThat(queue.hasVisibleWork(owned, NOW)).as("not visible yet").isFalse();

        ready(shardedEntry("01991337-0000-7000-8000-000000000029", 8, NOW.minusSeconds(1)));
        assertThat(queue.hasVisibleWork(owned, NOW)).isTrue();
        ready(shardedEntry("01991337-0000-7000-8000-000000000032", 8, NOW));
        ready(shardedEntry("01991337-0000-7000-8000-000000000033", 2, NOW));
        ready(shardedEntry("01991337-0000-7000-8000-000000000034", 4, NOW.plusSeconds(1)));
        assertThat(queue.visibleShards(owned, NOW)).containsExactlyInAnyOrder(2, 8);
        assertThat(queue.visibleShards(List.of(), NOW)).isEmpty();
    }

    @Test
    void aFullShardSampleKeepsSparseOwnedShardsEligible() {
        List<WorkQueue.ReadyEntry> hot = IntStream.range(0, Shards.SHARD_COUNT)
                .mapToObj(i -> shardedEntry(TestIds.value("hot-" + i), 8, NOW))
                .toList();
        TestWork.ready(dataSource, dialect, hot);
        ready(shardedEntry(TestIds.value("sparse"), 2, NOW));
        assertThat(queue.visibleShards(List.of(2, 8, 12), NOW)).containsExactlyInAnyOrder(2, 8, 12);
    }

    @Test
    void aMixedClaimKeepsUnlimitedJobsEligibleWhenACappedJobIsFull() {
        String nodeId = TestIds.value("mixed-cap-worker");
        TestSessions.seed(dataSource, dialect, nodeId, EngineState.RUNNING, Duration.ofMinutes(5));
        JobKey capped = JobKey.of("capped");
        JobKey unlimited = JobKey.of("unlimited");
        ready(
                entry(TestIds.value("capped-a"), capped.value(), 10, 1, NOW),
                entry(TestIds.value("capped-b"), capped.value(), 10, 1, NOW),
                entry(TestIds.value("unlimited-a"), unlimited.value(), 20, 1, NOW),
                entry(TestIds.value("unlimited-b"), unlimited.value(), 20, 1, NOW)
        );
        rawJdbcTemplate.update(
                "UPDATE mohs_job_definitions SET max_concurrent_executions = 1 WHERE job_key = ?",
                capped.value()
        );

        assertThat(queue.claim(0, nodeId, 1, List.of(capped), NOW)).hasSize(1);
        var claimed = queue.claim(0, nodeId, 4, List.of(capped, unlimited), NOW);
        assertThat(claimed).extracting(WorkQueue.ClaimedWork::jobKey).containsExactly(unlimited, unlimited);
    }
}
