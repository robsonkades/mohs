/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import io.mohs.core.EngineState;
import io.mohs.core.ExecutionBrowseChangedException;
import io.mohs.core.ExecutionBrowseQuery;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.execution.Execution;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.execution.ExecutionState;
import io.mohs.core.job.JobKey;
import io.mohs.core.schedule.Misfire;
import io.mohs.core.schedule.OnDemandSpec;
import io.mohs.engine.LeaseStore;
import io.mohs.engine.WorkQueue;
import io.mohs.test.MutableClock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExecutionBrowseJdbcTest {
    private static final Instant NOW = Instant.parse("2026-11-17T12:00:00Z");
    private static final JobKey JOB = JobKey.of("browse-payments");
    private static final String BACKENDS = "io.mohs.store.jdbc.JdbcJobBindingTest#backends";

    @ParameterizedTest(name = "{0}")
    @MethodSource(BACKENDS)
    void detailFiltersAndCountersAgreeAcrossTheRetryVisibilityBoundary(JdbcJobBindingTest.Backend backend) {
        var fixture = new Fixture(backend, 6);
        var source = backend.dataSource();
        var delegate = backend.delegate();
        var retryAt = NOW.plusSeconds(30);
        var leased = ExecutionId.of(id(4));
        var retry = ExecutionId.of(id(2));
        var scheduled = ExecutionId.of(id(6));
        fixture.jdbc.update("UPDATE mohs_execution SET state = 'CANCELLED' WHERE execution_id = ?", id(3));
        fixture.jdbc.update(
                "UPDATE mohs_execution SET state = 'PENDING', finished_at = NULL WHERE execution_id IN (?, ?, ?)",
                leased.value(),
                retry.value(),
                scheduled.value()
        );
        var entries = List.of(
                new WorkQueue.ReadyEntry(leased, JOB, 0, 20, 2, NOW),
                new WorkQueue.ReadyEntry(retry, JOB, 0, 20, 2, retryAt),
                new WorkQueue.ReadyEntry(scheduled, JOB, 0, 20, 1, retryAt)
        );
        TestWork.ready(source, delegate, entries);
        String node = id(500);
        TestSessions.seed(source, delegate, node, EngineState.RUNNING, Duration.ofMinutes(5));
        var claim = new JdbcWorkQueue(source, delegate).claim(0, node, 1, List.of(), NOW).getFirst();
        assertThat(claim.executionId()).isEqualTo(leased);

        for (var asOf : List.of(retryAt.minusNanos(1_000), retryAt, retryAt.plusNanos(1_000))) {
            var expected = Map.of(
                    ExecutionState.RUNNING, List.of(leased),
                    ExecutionState.ENQUEUED, asOf.isBefore(retryAt) ? List.of(scheduled) : List.of(scheduled, retry),
                    ExecutionState.RETRY_WAITING, asOf.isBefore(retryAt) ? List.of(retry) : List.<ExecutionId>of(),
                    ExecutionState.SUCCEEDED, List.of(ExecutionId.of(id(1))),
                    ExecutionState.FAILED, List.of(ExecutionId.of(id(5))),
                    ExecutionState.CANCELLED, List.of(ExecutionId.of(id(3)))
            );
            assertHistoryViews(fixture.store, asOf, expected);
        }
    }

    private static void assertHistoryViews(
            JdbcHistoryStore store,
            Instant asOf,
            Map<ExecutionState, List<ExecutionId>> expected
    ) {
        assertThat(expected.keySet()).containsExactlyInAnyOrder(ExecutionState.values());
        for (var state : ExecutionState.values()) {
            var ids = expected.get(state);
            var filter = query("", state, ExecutionBrowseQuery.Order.ASC, null, 100);
            var page = store.browse(filter, asOf);
            var listed = store.findPage(JOB, state, null, null, null, 100, asOf);

            assertThat(listed).extracting(Execution::id).containsExactlyInAnyOrderElementsOf(ids);
            assertThat(page.items()).extracting(Execution::id).containsExactlyInAnyOrderElementsOf(ids);
            assertThat(listed).allSatisfy(row -> assertThat(row.state()).isEqualTo(state));
            assertThat(page.items()).allSatisfy(row -> assertThat(row.state()).isEqualTo(state));
            assertThat(page.countsByStatus().get(state)).isEqualTo((long) ids.size());
            assertThat(page.total()).isEqualTo(ids.size());
            for (var executionId : ids) {
                var detail = store.find(executionId, asOf).orElseThrow();
                assertThat(detail.state()).isEqualTo(state);
            }
        }
        var active = store.countActiveByState(asOf);
        for (var state : List.of(ExecutionState.RUNNING, ExecutionState.ENQUEUED, ExecutionState.RETRY_WAITING)) {
            assertThat(active).containsEntry(state, (long) expected.get(state).size());
        }
        var outcomes = store.countTerminalOutcomesSince(NOW);
        assertThat(outcomes).containsExactlyInAnyOrderEntriesOf(Map.of(
                ExecutionState.SUCCEEDED, 1L,
                ExecutionState.FAILED, 1L
        ));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(BACKENDS)
    void legacyHistoryUsesHalfOpenRangesAtStoredPrecision(JdbcJobBindingTest.Backend backend) {
        var fixture = new Fixture(backend);
        Instant boundary = NOW.plusNanos(1_000);
        String boundaryId = id(1);
        fixture.jdbc.update(
                "UPDATE mohs_execution SET scheduled_at = ? WHERE execution_id = ?",
                JdbcTimestamps.toUtcLocalDateTime(boundary),
                boundaryId
        );

        var firstWindow = fixture.store.findPage(JOB, null, NOW, boundary, null, 100, NOW);
        var secondWindow = fixture.store.findPage(JOB, null, boundary, boundary.plusNanos(1), null, 100, NOW);
        var fractionalWindow = fixture.store.findPage(JOB, null, NOW.plusNanos(1), boundary, null, 100, NOW);

        assertThat(firstWindow).hasSize(24);
        assertThat(firstWindow).extracting(row -> row.id().value()).doesNotContain(boundaryId);
        assertThat(secondWindow).extracting(row -> row.id().value()).containsExactly(boundaryId);
        assertThat(fractionalWindow).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(BACKENDS)
    void bothDirectionsCoverEveryIdOnceAndIgnoreNewerInsertions(JdbcJobBindingTest.Backend backend) {
        var fixture = new Fixture(backend);
        for (var order : ExecutionBrowseQuery.Order.values()) {
            var visited = new ArrayList<String>();
            String cursor = null;
            do {
                var page = fixture.store.browse(query("", null, order, cursor, 8), NOW);
                assertThat(page.total()).isEqualTo(25);
                assertThat(page.countsByStatus().get(ExecutionState.FAILED)).isEqualTo(5);
                assertThat(page.items()).hasSizeLessThanOrEqualTo(8).allSatisfy(e -> assertThat(e.lastAttempt()).isEmpty());
                visited.addAll(page.items().stream().map(e -> e.id().value()).toList());
                cursor = page.nextCursor();
            } while (cursor != null);
            var expected = IntStream.rangeClosed(1, 25).mapToObj(ExecutionBrowseJdbcTest::id).sorted(
                    order == ExecutionBrowseQuery.Order.ASC ? Comparator.naturalOrder() : Comparator.reverseOrder()).toList();
            assertThat(visited).containsExactlyElementsOf(expected);
        }
        var first = fixture.store.browse(query("", null, ExecutionBrowseQuery.Order.DESC, null, 8), NOW);
        fixture.insert(26);
        var next = fixture.store.browse(
                query("", null, ExecutionBrowseQuery.Order.DESC, first.nextCursor(), 8),
                NOW.plusSeconds(1)
        );
        assertThat(next.total()).isEqualTo(25);
        assertThat(next.asOf()).isEqualTo(first.asOf());
        assertThat(next.items()).extracting(e -> e.id().value()).doesNotContain(id(26));
        assertThat(fixture.store.browse(
                query("", null, ExecutionBrowseQuery.Order.DESC, null, 8),
                NOW
        ).total()).isEqualTo(26);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(BACKENDS)
    void unicodeLiteralSearchAndCountsShareTheWholeScope(JdbcJobBindingTest.Backend backend) {
        var f = new Fixture(backend);
        for (String text : List.of("CONCILIACAO", "concilia\u0063\u0327a\u0303o", "%_[", "browse-payments")) {
            var page = f.store.browse(
                    query(text, ExecutionState.SUCCEEDED, ExecutionBrowseQuery.Order.ASC, null, 8),
                    NOW
            );
            assertThat(page.total()).isEqualTo(20);
            assertThat(page.countsByStatus().get(ExecutionState.FAILED)).isEqualTo(5);
            assertThat(page.items()).hasSize(8).allSatisfy(e -> assertThat(e.state()).isEqualTo(ExecutionState.SUCCEEDED));
        }
        var one = f.store.browse(query(id(1), null, ExecutionBrowseQuery.Order.DESC, null, 8), NOW);
        assertThat(one.items()).singleElement().satisfies(e -> assertThat(e.id().value()).isEqualTo(id(1)));
        var empty = f.store.browse(query("missing", null, ExecutionBrowseQuery.Order.DESC, null, 8), NOW);
        assertThat(empty.total()).isZero();
        assertThat(empty.countsByStatus().values()).allMatch(n -> n == 0);
        assertThat(empty.nextCursor()).isNull();
        var boundary = f.store.browse(
                new ExecutionBrowseQuery(
                        JOB,
                        null,
                        NOW,
                        NOW.plusSeconds(1),
                        "",
                        ExecutionBrowseQuery.Order.ASC,
                        null,
                        100
                ), NOW
        );
        assertThat(boundary.total()).isEqualTo(25);
        var excluded = f.store.browse(
                new ExecutionBrowseQuery(
                        JOB,
                        null,
                        null,
                        NOW,
                        "",
                        ExecutionBrowseQuery.Order.ASC,
                        null,
                        8
                ), NOW
        );
        assertThat(excluded.total()).isZero();
        assertThat(f.store.browse(
                new ExecutionBrowseQuery(
                        JOB,
                        null,
                        null,
                        NOW.plusNanos(1),
                        "",
                        ExecutionBrowseQuery.Order.ASC,
                        null,
                        8
                ), NOW
        ).total()).isEqualTo(25);
        assertThat(f.store.browse(
                new ExecutionBrowseQuery(
                        JOB,
                        null,
                        NOW.plusNanos(1),
                        null,
                        "",
                        ExecutionBrowseQuery.Order.ASC,
                        null,
                        8
                ), NOW
        ).total()).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(BACKENDS)
    void stateSwapWithUnchangedCountsAndRetentionInvalidateContinuation(JdbcJobBindingTest.Backend backend) {
        var f = new Fixture(backend);
        var first = f.store.browse(query("", null, ExecutionBrowseQuery.Order.DESC, null, 8), NOW);
        f.jdbc.update(
                "UPDATE mohs_execution SET state = CASE WHEN execution_id = ? THEN 'SUCCEEDED' ELSE 'FAILED' END WHERE execution_id IN (?, ?)",
                id(5),
                id(5),
                id(6)
        );
        assertThatThrownBy(() -> f.store.browse(
                query("", null, ExecutionBrowseQuery.Order.DESC, first.nextCursor(), 8),
                NOW
        )).isInstanceOf(ExecutionBrowseChangedException.class);
        var fresh = f.store.browse(query("", null, ExecutionBrowseQuery.Order.DESC, null, 8), NOW);
        assertThat(fresh.countsByStatus()).isEqualTo(first.countsByStatus());
        f.jdbc.update("DELETE FROM mohs_execution WHERE execution_id = ?", id(1));
        assertThatThrownBy(() -> f.store.browse(
                query("", null, ExecutionBrowseQuery.Order.DESC, fresh.nextCursor(), 8),
                NOW
        )).isInstanceOf(ExecutionBrowseChangedException.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(BACKENDS)
    void cursorRejectsChangedFiltersDirectionCorruptionAndExpiry(JdbcJobBindingTest.Backend backend) {
        var f = new Fixture(backend);
        String cursor = f.store.browse(query("", null, ExecutionBrowseQuery.Order.DESC, null, 8), NOW).nextCursor();
        for (var changed : List.of(
                query("new", null, ExecutionBrowseQuery.Order.DESC, cursor, 8),
                query("", ExecutionState.FAILED, ExecutionBrowseQuery.Order.DESC, cursor, 8),
                query("", null, ExecutionBrowseQuery.Order.ASC, cursor, 8),
                query("", null, ExecutionBrowseQuery.Order.DESC, "broken", 8)
        )) {
            assertThatThrownBy(() -> f.store.browse(changed, NOW)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> f.store.browse(
                query("", null, ExecutionBrowseQuery.Order.DESC, cursor, 8),
                NOW.plusSeconds(901)
        ))
                .isInstanceOf(ExecutionBrowseChangedException.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(BACKENDS)
    void historicalRunnerRequiresTheActualAdmittedAttempt(JdbcJobBindingTest.Backend backend) {
        var f = new Fixture(backend);
        f.jdbc.update(
                "UPDATE mohs_execution SET last_attempt_node_id = execution_id, last_attempt_started_at = scheduled_at, started_runner = 'original-runner', started_attempt = 1, last_attempt_number = 1, started_at = ?, last_attempt_finished_at = ?, last_attempt_outcome = state, started_claim_token = ?, started_context_token = ?, last_claim_token = ? WHERE execution_id = ?",
                JdbcTimestamps.toUtcLocalDateTime(NOW),
                JdbcTimestamps.toUtcLocalDateTime(NOW),
                id(99),
                id(99),
                id(99),
                id(1)
        );
        assertThat(f.store.browse(
                query("original-runner", null, ExecutionBrowseQuery.Order.DESC, null, 8),
                NOW
        ).total()).isEqualTo(1);
        f.jdbc.update("UPDATE mohs_execution SET started_context_token = ? WHERE execution_id = ?", id(98), id(1));
        assertThat(f.store.browse(
                query("original-runner", null, ExecutionBrowseQuery.Order.DESC, null, 8),
                NOW
        ).total()).isZero();
        assertThat(f.store.browse(
                query("current-runner", null, ExecutionBrowseQuery.Order.DESC, null, 8),
                NOW
        ).total()).isZero();
    }

    private static ExecutionBrowseQuery query(String text,
            ExecutionState state,
            ExecutionBrowseQuery.Order order,
            String cursor,
            int limit) {
        return new ExecutionBrowseQuery(null, state, null, null, text, order, cursor, limit);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(BACKENDS)
    void activeStatesUseTheSameVisibilityInstantAcrossContinuation(JdbcJobBindingTest.Backend backend) {
        var f = new Fixture(backend);
        for (int i : List.of(30, 31)) {
            f.insert(i);
            f.jdbc.update(
                    "UPDATE mohs_execution SET state = 'PENDING', finished_at = NULL WHERE execution_id = ?",
                    id(i)
            );
        }
        TestWork.ready(
                backend.dataSource(), backend.delegate(), List.of(
                        new WorkQueue.ReadyEntry(ExecutionId.of(id(30)), JOB, 0, 20, 1, NOW),
                        new WorkQueue.ReadyEntry(ExecutionId.of(id(31)), JOB, 0, 20, 2, NOW.plusSeconds(30))
                )
        );
        var first = f.store.browse(query("", null, ExecutionBrowseQuery.Order.DESC, null, 8), NOW);
        assertThat(first.countsByStatus().get(ExecutionState.ENQUEUED)).isEqualTo(1);
        assertThat(first.countsByStatus().get(ExecutionState.RETRY_WAITING)).isEqualTo(1);
        var next = f.store.browse(
                query("", null, ExecutionBrowseQuery.Order.DESC, first.nextCursor(), 8),
                NOW.plusSeconds(60)
        );
        assertThat(next.countsByStatus()).isEqualTo(first.countsByStatus());
        assertThat(f.store.browse(query("", null, ExecutionBrowseQuery.Order.DESC, null, 8), NOW.plusSeconds(60))
                .countsByStatus().get(ExecutionState.ENQUEUED)).isEqualTo(2);
        TestSessions.seed(
                backend.dataSource(),
                backend.delegate(),
                id(500),
                EngineState.RUNNING,
                Duration.ofMinutes(5)
        );
        var claim = new JdbcWorkQueue(backend.dataSource(), backend.delegate()).claim(
                0,
                id(500),
                1,
                List.of(),
                NOW
        ).getFirst();
        assertThat(f.store.browse(
                query("", ExecutionState.RUNNING, ExecutionBrowseQuery.Order.DESC, null, 8),
                NOW
        ).total()).isEqualTo(1);
        new JdbcLeaseStore(
                backend.dataSource(),
                backend.delegate()
        ).start(new LeaseStore.StartRequest(
                claim.executionId(),
                JOB,
                id(500),
                claim.claimToken(),
                claim.attemptNumber(),
                NOW,
                "admitted-runner"
        ));
        assertThat(f.store.browse(
                query(
                        "admitted-runner",
                        ExecutionState.RUNNING,
                        ExecutionBrowseQuery.Order.DESC,
                        null,
                        8
                ), NOW
        ).total()).isEqualTo(1);
        assertThatThrownBy(() -> f.store.browse(
                query("", null, ExecutionBrowseQuery.Order.DESC, first.nextCursor(), 8),
                NOW
        )).isInstanceOf(ExecutionBrowseChangedException.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(BACKENDS)
    void concurrentCompletionCannotSplitCountsAndPage(JdbcJobBindingTest.Backend backend) throws Exception {
        var f = new Fixture(backend);
        var writer = Executors.newSingleThreadExecutor();
        var completed = new AtomicReference<Future<Integer>>();
        var source = new DelegatingDataSource(backend.dataSource()) {
            @Override
            public Connection getConnection() throws SQLException {
                var connection = super.getConnection();
                return (Connection) Proxy.newProxyInstance(
                        getClass().getClassLoader(),
                        new Class<?>[]{Connection.class},
                        (proxy, method, args) -> {
                            Object result = invoke(method, connection, args);
                            if (!(result instanceof PreparedStatement statement)) {
                                return result;
                            }
                            return Proxy.newProxyInstance(
                                    getClass().getClassLoader(),
                                    new Class<?>[]{PreparedStatement.class},
                                    (p, m, a) -> {
                                        Object executed = invoke(m, statement, a);
                                        if (!(executed instanceof ResultSet rows)) {
                                            return executed;
                                        }
                                        var seen = new AtomicInteger();
                                        return Proxy.newProxyInstance(
                                                getClass().getClassLoader(),
                                                new Class<?>[]{ResultSet.class},
                                                (r, operation, values) -> {
                                                    Object advanced = invoke(operation, rows, values);
                                                    if (operation.getName().equals("next") && Boolean.TRUE.equals(
                                                            advanced) && seen.incrementAndGet() == 2) {
                                                        var update = writer.submit(() -> f.jdbc.update(
                                                                "UPDATE mohs_execution SET state = 'CANCELLED' WHERE execution_id = ?",
                                                                id(5)
                                                        ));
                                                        completed.set(update);
                                                        // Must commit while the read is still open: no serializable read locks.
                                                        assertThat(update.get(
                                                                2,
                                                                TimeUnit.SECONDS
                                                        )).isEqualTo(1);
                                                    }
                                                    return advanced;
                                                }
                                        );
                                    }
                            );
                        }
                );
            }
        };
        try {
            var page = new JdbcHistoryStore(source, backend.delegate()).browse(
                    query(
                            "",
                            null,
                            ExecutionBrowseQuery.Order.DESC,
                            null,
                            8
                    ), NOW
            );
            assertThat(page.countsByStatus().get(ExecutionState.FAILED)).isEqualTo(5);
            assertThat(page.items().getFirst().state()).isEqualTo(ExecutionState.FAILED);
            assertThat(completed.get().get(3, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(f.store.find(
                    ExecutionId.of(id(5)),
                    NOW
            ).orElseThrow().state()).isEqualTo(ExecutionState.CANCELLED);
        } finally {
            writer.shutdownNow();
        }
    }

    private static Object invoke(Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }

    private static String id(int n) {
        return "01991337-0000-7000-8000-%012x".formatted(n);
    }

    private static final class Fixture {
        final JdbcTemplate jdbc;
        final JdbcHistoryStore store;

        Fixture(JdbcJobBindingTest.Backend backend) {
            this(backend, 25);
        }

        Fixture(JdbcJobBindingTest.Backend backend, int executions) {
            jdbc = new JdbcTemplate(backend.dataSource());
            store = new JdbcHistoryStore(backend.dataSource(), backend.delegate());
            new JdbcJobStore(backend.dataSource(), MutableClock.startingAt(NOW), backend.delegate()).upsert(
                    JobDefinition.of(
                            JOB.value(),
                            new OnDemandSpec(),
                            JobOptions.defaults().withName("Conciliação %_[ de contas").withRunner("current-runner"),
                            Misfire.IGNORE,
                            false
                    ));
            for (int i = 1; i <= executions; i++) {
                insert(i);
            }
        }

        void insert(int i) {
            jdbc.update(
                    "INSERT INTO mohs_execution (execution_id, job_key, state, scheduled_at, created_at, finished_at, actor, payload, input_contract) VALUES (?, ?, ?, ?, ?, ?, 'test', '{}', 'java.lang.Object')",
                    id(i),
                    JOB.value(),
                    i % 5 == 0 ? "FAILED" : "SUCCEEDED",
                    JdbcTimestamps.toUtcLocalDateTime(NOW),
                    JdbcTimestamps.toUtcLocalDateTime(NOW),
                    JdbcTimestamps.toUtcLocalDateTime(NOW)
            );
        }
    }
}
