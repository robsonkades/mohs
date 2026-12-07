package io.mohs.store.jdbc;

import io.mohs.core.EngineState;
import io.mohs.core.JobExecutionStart;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.execution.AttemptFinish;
import io.mohs.core.execution.AttemptStart;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.execution.ExecutionState;
import io.mohs.core.job.JobKey;
import io.mohs.core.schedule.IntervalSpec;
import io.mohs.core.schedule.Misfire;
import io.mohs.core.schedule.OnDemandSpec;
import io.mohs.engine.LeaseStore;
import io.mohs.engine.WorkQueue;
import io.mohs.store.jdbc.delegate.JdbcDelegate;
import io.mohs.test.MutableClock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

class AttemptStartJdbcTest {
    private static final Instant NOW = Instant.parse("2026-10-01T12:00:00Z");
    private static final JobKey JOB = JobKey.of("attempt-start");
    private static final String NODE = "01991337-0000-7000-8000-000000000065";
    private static final ExecutionId OLDER = ExecutionId.of("01991337-0000-7000-8000-00000000001c");
    private static final ExecutionId NEWER = ExecutionId.of("01991337-0000-7000-8000-00000000001e");

    @ParameterizedTest(name = "{0}")
    @MethodSource("io.mohs.store.jdbc.JdbcJobBindingTest#backends")
    void latestStartSurvivesCompletionRestartAndRetryOfAnOlderId(JdbcJobBindingTest.Backend backend) {
        var f = new Fixture(backend);
        var first = f.claim(OLDER, NOW);
        assertThat(f.history.find(OLDER, NOW).orElseThrow().firedAt()).isNotNull();
        assertThat(f.history.find(OLDER, NOW).orElseThrow().lastStartedAttempt()).isNull();
        assertThat(f.jobs.find(JOB).orElseThrow().lastExecution()).isNull();
        assertThat(f.leases.start(first).outcome()).isEqualTo(LeaseStore.StartOutcome.STARTED);
        f.finish(first, ExecutionState.FAILED);
        var second = f.claim(NEWER, NOW.plusSeconds(1));
        f.leases.start(second);
        f.finish(second, ExecutionState.SUCCEEDED);
        assertThat(f.jobs.find(JOB).orElseThrow().lastExecution().executionId()).isEqualTo(NEWER);

        assertThat(f.queue.rearmForManualRetry(OLDER, NOW)).isTrue();
        var retry = f.claimExisting(NOW.plusSeconds(2));
        assertThat(retry.attemptNumber()).isEqualTo(2);
        assertThat(f.history.find(OLDER, NOW).orElseThrow().lastStartedAttempt().number()).isEqualTo(1);
        f.leases.start(retry);
        var latest = new JobExecutionStart(OLDER, 2, NOW.plusSeconds(2));
        assertThat(f.jobs.find(JOB).orElseThrow().lastExecution()).isEqualTo(latest);
        var running = f.history.find(OLDER, NOW).orElseThrow();
        assertThat(running.lastAttempt().orElseThrow().number()).isEqualTo(1);
        assertThat(running.lastStartedAttempt()).isEqualTo(new AttemptStart(2, NOW.plusSeconds(2)));
        assertThat(f.history.findPage(JOB, null, null, null, null, 10, NOW))
                .filteredOn(e -> e.id().equals(OLDER)).singleElement()
                .satisfies(e -> assertThat(e.lastStartedAttempt()).isEqualTo(running.lastStartedAttempt()));
        assertThat(f.leases.start(first).outcome()).isEqualTo(LeaseStore.StartOutcome.FENCED_OUT);
        assertThat(f.leases.start(retry).outcome()).isEqualTo(LeaseStore.StartOutcome.ALREADY_STARTED);
        f.finish(retry, ExecutionState.SUCCEEDED);
        f.jobs.pause(JOB);
        f.jobs.upsert(definition());
        f.jobs.reschedule(JOB, new IntervalSpec(Duration.ofHours(1), false));
        var restarted = new JdbcJobStore(backend.dataSource(), MutableClock.startingAt(NOW), backend.delegate());
        assertThat(restarted.find(JOB).orElseThrow().lastExecution()).isEqualTo(latest);
        try (var jobs = restarted.findAll()) {
            assertThat(jobs.toList()).singleElement().satisfies(j -> assertThat(j.lastExecution()).isEqualTo(latest));
        }
        // Retention removes the detail, never invents a more recent job start.
        f.jdbc.update("DELETE FROM mohs_execution WHERE execution_id = ?", OLDER.value());
        assertThat(restarted.find(JOB).orElseThrow().lastExecution()).isEqualTo(latest);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("io.mohs.store.jdbc.JdbcJobBindingTest#backends")
    void ownershipCancellationAndExpiredSessionRejectTheStart(JdbcJobBindingTest.Backend backend) {
        var f = new Fixture(backend);
        var request = f.claim(OLDER, NOW);
        var wrongToken = new LeaseStore.StartRequest(OLDER, JOB, NODE, NEWER.value(), 1, NOW);
        var wrongAttempt = new LeaseStore.StartRequest(OLDER, JOB, NODE, request.claimToken(), 2, NOW);
        var wrongJob = new LeaseStore.StartRequest(OLDER, JobKey.of("wrong"), NODE, request.claimToken(), 1, NOW);
        for (var invalid : List.of(wrongToken, wrongAttempt, wrongJob)) {
            assertThat(f.leases.start(invalid).outcome()).isEqualTo(LeaseStore.StartOutcome.FENCED_OUT);
        }
        f.queue.cancel(OLDER, NOW);
        assertThat(f.leases.start(request).outcome()).isEqualTo(LeaseStore.StartOutcome.CANCEL_REQUESTED);
        assertThat(f.jobs.find(JOB).orElseThrow().lastExecution()).isNull();
        assertThat(f.history.find(OLDER, NOW).orElseThrow().lastStartedAttempt()).isNull();
        f.jdbc.update(
                "UPDATE mohs_nodes SET expires_at = ? WHERE node_id = ?",
                JdbcTimestamps.toUtcLocalDateTime(NOW),
                NODE
        );
        assertThat(f.leases.start(request).outcome()).isEqualTo(LeaseStore.StartOutcome.FENCED_OUT);
        new JdbcNodeStore(backend.dataSource(), backend.delegate()).revokeExpired(NODE);
        assertThat(f.leases.start(request).outcome()).isEqualTo(LeaseStore.StartOutcome.FENCED_OUT);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("io.mohs.store.jdbc.JdbcJobBindingTest#backends")
    void simultaneousAdmissionWritesOnceAndDoesNotReplaceItsTimestamp(JdbcJobBindingTest.Backend backend) throws Exception {
        var f = new Fixture(backend);
        var request = f.claim(OLDER, NOW);
        var later = new LeaseStore.StartRequest(OLDER, JOB, NODE, request.claimToken(), 1, NOW.plusSeconds(1));
        var barrier = new CyclicBarrier(2);
        var workers = Executors.newVirtualThreadPerTaskExecutor();
        try {
            var a = workers.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return f.leases.start(request);
            });
            var b = workers.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return f.leases.start(later);
            });
            var results = List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
            assertThat(results).extracting(LeaseStore.StartResult::outcome).containsExactlyInAnyOrder(
                    LeaseStore.StartOutcome.STARTED, LeaseStore.StartOutcome.ALREADY_STARTED);
            assertThat(results.getFirst().startedAt()).isEqualTo(results.getLast().startedAt());
            assertThat(f.jobs.find(JOB).orElseThrow().lastExecution().startedAt()).isEqualTo(results.getFirst().startedAt());
        } finally {
            workers.shutdownNow();
            assertThat(workers.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("io.mohs.store.jdbc.JdbcJobBindingTest#backends")
    void cancellationAndRevocationCommittedBeforeTheStartGateWin(JdbcJobBindingTest.Backend backend) throws Exception {
        var f = new Fixture(backend);
        var request = f.claim(OLDER, NOW);
        for (boolean revoke : new boolean[]{false, true}) {
            var entered = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var dialect = mock(JdbcDelegate.class, delegatesTo(backend.delegate()));
            doAnswer(_ -> {
                entered.countDown();
                if (!release.await(5, TimeUnit.SECONDS)) {
                    throw new AssertionError("gate was not released");
                }
                return backend.delegate().lockNode();
            }).when(dialect).lockNode();
            var gated = new JdbcLeaseStore(backend.dataSource(), dialect);
            var worker = Executors.newSingleThreadExecutor();
            try {
                var future = worker.submit(() -> gated.start(request));
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                if (revoke) {
                    new JdbcNodeStore(backend.dataSource(), backend.delegate()).stop(NODE);
                } else {
                    f.queue.cancel(OLDER, NOW);
                }
                release.countDown();
                assertThat(future.get(10, TimeUnit.SECONDS).outcome()).isEqualTo(revoke
                        ? LeaseStore.StartOutcome.FENCED_OUT : LeaseStore.StartOutcome.CANCEL_REQUESTED);
                assertThat(f.jobs.find(JOB).orElseThrow().lastExecution()).isNull();
            } finally {
                release.countDown();
                worker.shutdownNow();
                assertThat(worker.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("io.mohs.store.jdbc.JdbcJobBindingTest#backends")
    void expansionKeepsOldRowsUnknownAndPreservesTheirWork(JdbcJobBindingTest.Backend backend) {
        var f = new Fixture(backend);
        var request = f.claim(OLDER, NOW);
        var work = f.jdbc.queryForMap("SELECT * FROM mohs_work");
        for (String name : List.of("last_execution_id", "last_started_attempt", "last_started_at")) {
            f.jdbc.execute("ALTER TABLE mohs_job_definitions DROP COLUMN " + name);
        }
        for (String name : List.of("started_at", "started_attempt", "started_claim_token")) {
            f.jdbc.execute("ALTER TABLE mohs_execution DROP COLUMN " + name);
        }
        new ResourceDatabasePopulator(new ClassPathResource("schema-changes/attempt-start/" + backend.name() + ".sql"))
                .execute(backend.dataSource());
        assertThat(f.jdbc.queryForMap("SELECT * FROM mohs_work")).isEqualTo(work);
        assertThat(f.history.find(OLDER, NOW).orElseThrow().lastStartedAttempt()).isNull();
        assertThat(f.jobs.find(JOB).orElseThrow().lastExecution()).isNull();
        f.leases.start(request);
        new ResourceDatabasePopulator(new ClassPathResource("schema-" + backend.name() + ".sql")).execute(backend.dataSource());
        f.jdbc.update("UPDATE mohs_job_definitions SET name = ? WHERE job_key = ?", "old writer", JOB.value());
        assertThat(f.jobs.find(JOB).orElseThrow().lastExecution().executionId()).isEqualTo(OLDER);
        f.finish(request, ExecutionState.SUCCEEDED);
        assertThat(f.history.find(OLDER, NOW).orElseThrow().lastStartedAttempt()).isNotNull();
    }

    private static JobDefinition definition() {
        return JobDefinition.of(JOB.value(), new OnDemandSpec(), JobOptions.defaults(), Misfire.IGNORE, false);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("io.mohs.store.jdbc.JdbcJobBindingTest#backends")
    void contextKeepsHistoricalRunnerAndSeparatesRetryFromPreviousCompletion(JdbcJobBindingTest.Backend backend) {
        var f = new Fixture(backend);
        var claim = f.claim(OLDER, NOW);
        var first = new LeaseStore.StartRequest(OLDER, JOB, NODE, claim.claimToken(), 1, NOW, "cpu");
        assertThat(f.history.find(OLDER, NOW).orElseThrow().context().attemptStartRecorded()).isFalse();
        f.leases.start(first);
        f.finish(first, ExecutionState.FAILED);
        f.jobs.upsert(JobDefinition.of(
                JOB.value(),
                new OnDemandSpec(),
                JobOptions.defaults().withName("Conciliação atual").withRunner("different-runner"),
                Misfire.IGNORE,
                false
        ));
        var finished = f.history.find(OLDER, NOW).orElseThrow().context();
        assertThat(finished.jobName()).isEqualTo("Conciliação atual");
        assertThat(finished.startedRunner()).isEqualTo("cpu");
        assertThat(finished.startedNodeId()).isEqualTo(NODE);
        assertThat(finished.attemptStartRecorded()).isTrue();
        assertThat(finished.activeAttemptNumber()).isNull();
        assertThat(finished.finishedAt()).isEqualTo(NOW.plusMillis(10));
        assertThat(finished.lastFinishedAttempt()).isEqualTo(new AttemptFinish(
                1,
                NOW.plusMillis(10),
                ExecutionState.FAILED
        ));
        assertThat(f.queue.rearmForManualRetry(OLDER, NOW.plusSeconds(10))).isTrue();
        var waiting = f.history.find(OLDER, NOW).orElseThrow();
        assertThat(waiting.state()).isEqualTo(ExecutionState.RETRY_WAITING);
        assertThat(waiting.context().activeAttemptNumber()).isEqualTo(2);
        assertThat(waiting.context().nextAttemptAt()).isEqualTo(NOW.plusSeconds(10));
        assertThat(waiting.context().attemptStartRecorded()).isFalse();
        assertThat(waiting.context().lastFinishedAttempt()).isEqualTo(finished.lastFinishedAttempt());
        assertThat(waiting.context().finishedAt()).isNull();
        var secondNode = NEWER.value();
        TestSessions.seed(
                backend.dataSource(),
                backend.delegate(),
                secondNode,
                EngineState.RUNNING,
                Duration.ofMinutes(5)
        );
        var retry = f.queue.claim(0, secondNode, 1, List.of(), NOW.plusSeconds(10)).getFirst();
        var request = new LeaseStore.StartRequest(
                OLDER,
                JOB,
                secondNode,
                retry.claimToken(),
                2,
                NOW.plusSeconds(11),
                "io"
        );
        assertThat(f.leases.start(request).outcome()).isEqualTo(LeaseStore.StartOutcome.STARTED);
        var restarted = new JdbcHistoryStore(backend.dataSource(), backend.delegate());
        var running = restarted.find(OLDER, NOW.plusSeconds(12)).orElseThrow();
        assertThat(running.context().activeAttemptNumber()).isEqualTo(2);
        assertThat(running.context().attemptStartRecorded()).isTrue();
        assertThat(running.context().startedRunner()).isEqualTo("io");
        assertThat(running.context().startedNodeId()).isEqualTo(secondNode);
        assertThat(running.lastAttempt().orElseThrow().number()).isEqualTo(1);
        assertThat(restarted.findPage(null, ExecutionState.RUNNING, null, null, null, 8, NOW.plusSeconds(12)))
                .singleElement().satisfies(row -> {
                    assertThat(row.context()).isEqualTo(running.context());
                    assertThat(row.lastAttempt()).isEmpty();
                });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("io.mohs.store.jdbc.JdbcJobBindingTest#backends")
    void duplicateAdmissionAndDifferentOwnershipDoNotInventAttemptTiming(JdbcJobBindingTest.Backend backend) {
        var f = new Fixture(backend);
        var claim = f.claim(OLDER, NOW);
        var first = new LeaseStore.StartRequest(OLDER, JOB, NODE, claim.claimToken(), 1, NOW, "cpu");
        f.leases.start(first);
        assertThat(f.leases.start(new LeaseStore.StartRequest(
                OLDER, JOB, NODE, claim.claimToken(), 1,
                NOW.plusSeconds(1), "other"
        )).outcome()).isEqualTo(LeaseStore.StartOutcome.ALREADY_STARTED);
        assertThat(f.history.find(OLDER, NOW).orElseThrow().context().startedRunner()).isEqualTo("cpu");
        // Same number alone is insufficient: a different acquisition must not borrow this start.
        f.jdbc.update(
                "UPDATE mohs_execution SET started_claim_token = ? WHERE execution_id = ?",
                NEWER.value(),
                OLDER.value()
        );
        assertThat(f.history.find(OLDER, NOW).orElseThrow().context().attemptStartRecorded()).isFalse();
        assertThat(f.history.find(OLDER, NOW).orElseThrow().context().startedRunner()).isNull();
        assertThat(f.history.find(OLDER, NOW).orElseThrow().context().startedNodeId()).isNull();
        f.finish(first, ExecutionState.FAILED);
        assertThat(f.history.find(OLDER, NOW).orElseThrow().context().attemptStartRecorded()).isFalse();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("io.mohs.store.jdbc.JdbcJobBindingTest#backends")
    void failureBeforeAdmissionAndQueuedCancellationKeepStartUnknown(JdbcJobBindingTest.Backend backend) {
        var f = new Fixture(backend);
        var claim = f.claim(OLDER, NOW);
        f.finish(claim, ExecutionState.FAILED);
        var failed = f.history.find(OLDER, NOW).orElseThrow();
        assertThat(failed.lastStartedAttempt()).isNull();
        assertThat(failed.context().attemptStartRecorded()).isFalse();
        assertThat(failed.context().startedRunner()).isNull();
        assertThat(failed.context().lastFinishedAttempt().number()).isEqualTo(1);
        f.queue.rearmForManualRetry(OLDER, NOW.plusSeconds(10));
        f.queue.cancel(OLDER, NOW.plusSeconds(1));
        var cancelled = f.history.find(OLDER, NOW.plusSeconds(2)).orElseThrow();
        assertThat(cancelled.state()).isEqualTo(ExecutionState.CANCELLED);
        assertThat(cancelled.context().activeAttemptNumber()).isNull();
        assertThat(cancelled.context().finishedAt()).isEqualTo(NOW.plusSeconds(1));
        assertThat(cancelled.context().lastFinishedAttempt().outcome()).isEqualTo(ExecutionState.FAILED);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("io.mohs.store.jdbc.JdbcJobBindingTest#backends")
    void contextExpansionCanResumeAndKeepsOldStartsWithoutGuessedRunner(JdbcJobBindingTest.Backend backend) throws Exception {
        var f = new Fixture(backend);
        var first = f.claim(OLDER, NOW);
        f.leases.start(first);
        f.finish(first, ExecutionState.FAILED);
        var pending = f.claim(NEWER, NOW.plusSeconds(1));
        var work = f.jdbc.queryForMap("SELECT * FROM mohs_work");
        var previous = f.history.find(OLDER, NOW).orElseThrow();
        f.jdbc.execute("ALTER TABLE mohs_execution DROP COLUMN started_runner");
        f.jdbc.execute("ALTER TABLE mohs_execution DROP COLUMN started_node_id");
        f.jdbc.execute("ALTER TABLE mohs_execution DROP COLUMN started_context_token");
        String script;
        try (var input = new ClassPathResource("schema-changes/execution-context/" + backend.name() + ".sql").getInputStream()) {
            script = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        var statements = script.replaceAll("(?m)^--.*$", "").trim().split(";");
        f.jdbc.execute(statements[0]); // interruption after the first DDL; resume only the missing column
        assertThatThrownBy(() -> f.history.find(
                OLDER,
                NOW
        )).isInstanceOf(DataAccessException.class);
        f.jdbc.execute(statements[1]);
        f.jdbc.execute(statements[2]);
        var restarted = new JdbcHistoryStore(backend.dataSource(), backend.delegate());
        var legacy = restarted.find(OLDER, NOW).orElseThrow();
        assertThat(legacy.lastStartedAttempt()).isEqualTo(previous.lastStartedAttempt());
        assertThat(legacy.lastAttempt()).isEqualTo(previous.lastAttempt());
        assertThat(legacy.context().lastFinishedAttempt()).isEqualTo(previous.context().lastFinishedAttempt());
        assertThat(legacy.context().startedRunner()).isNull();
        assertThat(legacy.context().startedNodeId()).isNull();
        assertThat(f.jdbc.queryForMap("SELECT * FROM mohs_work")).isEqualTo(work);
        f.leases.start(new LeaseStore.StartRequest(
                NEWER,
                JOB,
                NODE,
                pending.claimToken(),
                1,
                NOW.plusSeconds(2),
                "io"
        ));
        assertThat(restarted.find(NEWER, NOW.plusSeconds(3)).orElseThrow().context().startedRunner()).isEqualTo("io");
    }

    private static final class Fixture {
        final JdbcJobBindingTest.Backend backend;
        final JdbcTemplate jdbc;
        final JdbcJobStore jobs;
        final JdbcHistoryStore history;
        final JdbcLeaseStore leases;
        final JdbcWorkQueue queue;

        Fixture(JdbcJobBindingTest.Backend backend) {
            this.backend = backend;
            jdbc = new JdbcTemplate(backend.dataSource());
            jobs = new JdbcJobStore(backend.dataSource(), MutableClock.startingAt(NOW), backend.delegate());
            history = new JdbcHistoryStore(backend.dataSource(), backend.delegate());
            leases = new JdbcLeaseStore(backend.dataSource(), backend.delegate());
            queue = new JdbcWorkQueue(backend.dataSource(), backend.delegate());
            jobs.upsert(definition());
            TestSessions.seed(
                    backend.dataSource(),
                    backend.delegate(),
                    NODE,
                    EngineState.RUNNING,
                    Duration.ofMinutes(5)
            );
        }

        LeaseStore.StartRequest claim(ExecutionId id, Instant at) {
            jdbc.update(
                    """
                            INSERT INTO mohs_execution (execution_id, job_key, state, scheduled_at, created_at, actor, payload, input_contract)
                            VALUES (?, ?, 'PENDING', ?, ?, 'test', '{}', 'java.lang.Object')
                            """,
                    id.value(),
                    JOB.value(),
                    JdbcTimestamps.toUtcLocalDateTime(NOW),
                    JdbcTimestamps.toUtcLocalDateTime(NOW)
            );
            TestWork.ready(
                    backend.dataSource(),
                    backend.delegate(),
                    List.of(new WorkQueue.ReadyEntry(id, JOB, 0, 20, 1, NOW))
            );
            return claimExisting(at);
        }

        LeaseStore.StartRequest claimExisting(Instant at) {
            var claim = queue.claim(0, NODE, 1, List.of(), NOW).getFirst();
            return new LeaseStore.StartRequest(
                    claim.executionId(),
                    JOB,
                    NODE,
                    claim.claimToken(),
                    claim.attemptNumber(),
                    at
            );
        }

        void finish(LeaseStore.StartRequest r, ExecutionState outcome) {
            var result = new LeaseStore.CompletionResult(
                    r.executionId(), JOB, NODE, r.claimToken(), r.attemptNumber(),
                    r.startedAt(), r.startedAt().plusMillis(10), outcome,
                    outcome == ExecutionState.FAILED ? "java.lang.IllegalStateException" : null,
                    outcome == ExecutionState.FAILED ? "test failure" : null, null
            );
            assertThat(leases.complete(List.of(result)).get(r.executionId()).owned()).isTrue();
        }
    }
}
