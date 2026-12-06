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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import io.mohs.core.EngineState;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.event.ExecutionListener;
import io.mohs.core.event.RetryScheduled;
import io.mohs.core.event.Succeeded;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.execution.ExecutionState;
import io.mohs.core.job.JobKey;
import io.mohs.core.resource.MohsRunner;
import io.mohs.core.schedule.Misfire;
import io.mohs.core.schedule.OnDemandSpec;
import io.mohs.store.jdbc.JdbcHistoryStore;
import io.mohs.store.jdbc.JdbcJobStore;
import io.mohs.store.jdbc.JdbcLeaseStore;
import io.mohs.store.jdbc.JdbcNodeStore;
import io.mohs.store.jdbc.JdbcRateLimitStore;
import io.mohs.store.jdbc.JdbcSubmissionStore;
import io.mohs.store.jdbc.JdbcWorkQueue;
import io.mohs.store.jdbc.SqlServerTestSupport;
import io.mohs.store.jdbc.TestDatabaseClock;
import io.mohs.store.jdbc.TestWork;
import io.mohs.store.jdbc.delegate.H2JdbcDelegate;
import io.mohs.store.jdbc.delegate.JdbcDelegate;
import io.mohs.store.jdbc.delegate.SqlServerJdbcDelegate;
import io.mohs.test.InputFixtures;
import io.mohs.test.MutableClock;
import io.mohs.test.TestIds;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * Two engines over ONE database — the cluster contract the single-engine suite cannot state: work
 * is claimed by exactly one node (Competing Consumers, EIP), and a node that stops heartbeating has
 * its executions reclaimed by a peer and retried there (a lease is failure detection, DDIA). The
 * engines share the stores, the handler registry and the clock; each has its own node id,
 * dispatcher and heartbeat path — which is what a real cluster shares and does not share.
 */
class ClusterEngineTest {

    record Handler() {
    }

    private static final Instant NOW = Instant.parse("2026-08-14T12:00:00Z");
    private static final Duration POLL_INTERVAL = Duration.ofMillis(20);
    private static final Duration LEASE_TTL = Duration.ofSeconds(30);
    private static final int BATCH_SIZE = 10;
    private static final JobKey WELCOME = JobKey.of("welcome-email");

    private JdbcDelegate delegate;
    private Duration leaseTtl = LEASE_TTL;
    private DataSource dataSource;
    private MutableClock clock;
    private JdbcTemplate rawJdbcTemplate;
    private JdbcJobStore jobStore;
    private JdbcHistoryStore historyStore;
    private JdbcWorkQueue workQueue;
    private JdbcLeaseStore leaseStore;
    private JdbcRateLimitStore rateLimitStore;
    private JdbcNodeStore nodeStore;
    private HandlerRegistry handlerRegistry;

    private void setUpH2() {
        JdbcDataSource h2 = new JdbcDataSource();
        h2.setURL("jdbc:h2:mem:cluster-test-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        h2.setUser("sa");
        h2.setPassword("");
        new ResourceDatabasePopulator(new ClassPathResource("schema-h2.sql")).execute(h2);
        setUpStores(h2, new H2JdbcDelegate());
    }

    private void setUpStores(DataSource source, JdbcDelegate dialect) {
        dataSource = source;
        delegate = dialect;
        clock = new MutableClock(NOW, ZoneId.of("UTC"));
        rawJdbcTemplate = new JdbcTemplate(dataSource);
        jobStore = new JdbcJobStore(dataSource, clock, delegate);
        historyStore = new JdbcHistoryStore(dataSource, delegate);
        workQueue = new JdbcWorkQueue(dataSource, delegate);
        leaseStore = new JdbcLeaseStore(dataSource, delegate);
        rateLimitStore = new JdbcRateLimitStore(dataSource, TestDatabaseClock.at(delegate, clock));
        nodeStore = new JdbcNodeStore(dataSource, delegate);
        handlerRegistry = new HandlerRegistry();
    }

    /**
     * One node of the cluster: its own id, dispatcher and heartbeat path over the shared stores.
     */
    private Engine node(NodeStore heartbeatPath, List<ExecutionListener> listeners) {
        return node(heartbeatPath, listeners, BATCH_SIZE);
    }

    private Engine node(NodeStore heartbeatPath, List<ExecutionListener> listeners, int runnerCapacity) {
        AsyncTaskExecutor eventExecutor = MohsExecutors.ioBoundExecutor("mohs-events-test", 16);
        EngineMetrics metrics = new EngineMetrics(new SimpleMeterRegistry());
        Dispatcher dispatcher = new Dispatcher(
                leaseStore,
                jobStore,
                handlerRegistry,
                clock,
                List.of(),
                listeners,
                eventExecutor,
                metrics
        );
        MohsRunner runner = MohsRunner.io(RunnerRegistry.DEFAULT_RUNNER).maxConcurrent(runnerCapacity).build();
        RunnerRegistry runners = new RunnerRegistry(List.of(runner));
        return new Engine(
                workQueue, dispatcher, historyStore, leaseStore, jobStore, heartbeatPath,
                new JdbcSubmissionStore(dataSource, delegate, Duration.ofDays(7)),
                new ExecutionWindowRegistry(List.of()), rateLimitStore, clock,
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        leaseTtl,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                ), runners, metrics
        );
    }

    private void offer(String id) {
        ExecutionId executionId = ExecutionId.of(id);
        int shard = Shards.of(executionId);
        Instant scheduledAt = NOW.minusSeconds(1);
        var execution = new SubmissionStore.NewExecution(
                executionId,
                WELCOME,
                shard,
                20,
                scheduledAt,
                NOW,
                "test",
                null,
                null,
                InputFixtures.encode(WELCOME, id),
                SubmissionStore.Origin.MANUAL,
                null
        );
        var ready = new WorkQueue.ReadyEntry(executionId, WELCOME, shard, 20, 1, scheduledAt);
        TestWork.history(dataSource, delegate, List.of(execution));
        TestWork.ready(dataSource, delegate, List.of(ready));
    }

    /**
     * Observe each engine's own membership read before offering work, avoiding a startup overlap.
     */
    private NodeStore observingMembership(CompletableFuture<Void> joined) {
        NodeStore observing = mock(NodeStore.class, delegatesTo(nodeStore));
        doAnswer(_ -> {
            List<StoredNode> nodes = nodeStore.findAll();
            if (nodes.size() == 2 && nodes.stream().allMatch(node -> node.state() == EngineState.RUNNING)) {
                joined.complete(null);
            }
            return nodes;
        }).when(observing).findAll();
        return observing;
    }

    private static ExecutionListener countDownOnSucceeded(CountDownLatch succeeded) {
        return event -> {
            if (event instanceof Succeeded) {
                succeeded.countDown();
            }
        };
    }

    /**
     * The heartbeat path of a node that lost its network: every heartbeat fails, and with it the whole tick — the node neither claims nor reaps while it lasts.
     */
    private static final class PartitionableNodeStore implements NodeStore {
        private final NodeStore delegate;
        private volatile boolean partitioned;

        PartitionableNodeStore(NodeStore delegate) {
            this.delegate = delegate;
        }

        void partition() {
            partitioned = true;
        }

        @Override
        public Optional<Instant> observeLiveSession(String nodeId, EngineState state) {
            if (partitioned) {
                throw new IllegalStateException("session observation interrupted by the simulated partition");
            }
            return delegate.observeLiveSession(nodeId, state);
        }

        @Override
        public StoredNode register(String nodeId,
                EngineState state,
                Duration ttl,
                ExecutableCatalog catalog) {
            if (partitioned) {
                throw new IllegalStateException("simulated network partition: the heartbeat never reaches the database");
            }
            var result = delegate.register(nodeId, state, ttl, catalog);
            return result;
        }

        @Override
        public Optional<StoredNode> renew(String nodeId, EngineState state, Duration ttl) {
            if (partitioned) {
                throw new IllegalStateException("simulated network partition: the heartbeat never reaches the database");
            }
            var result = delegate.renew(nodeId, state, ttl);
            return result;
        }

        @Override
        public boolean revokeExpired(String nodeId) {
            return delegate.revokeExpired(nodeId);
        }

        @Override
        public void stop(String nodeId) {
            delegate.stop(nodeId);
        }

        @Override
        public List<StoredNode> findAll() {
            return delegate.findAll();
        }

        @Override
        public int deleteHeartbeatsBefore(Instant cutoff) {
            return delegate.deleteHeartbeatsBefore(cutoff);
        }
    }

    @Test
    void everyExecutionRunsExactlyOnceAcrossTwoLiveNodes() throws Exception {
        setUpH2();
        assertSkewedQueueDrainsAcrossTwoNodes();
    }

    @Test
    @Tag("docker")
    void everyExecutionRunsExactlyOnceAcrossTwoSqlServerNodes() throws Exception {
        setUpStores(SqlServerTestSupport.freshSchema(), new SqlServerJdbcDelegate());
        assertSkewedQueueDrainsAcrossTwoNodes();
    }

    private void assertSkewedQueueDrainsAcrossTwoNodes() throws Exception {
        jobStore.upsert(JobDefinition.of(
                WELCOME.value(),
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(0),
                Misfire.IGNORE,
                false
        ));
        Map<Integer, String> executionByShard = new HashMap<>();
        for (int i = 1; i <= 10_000 && executionByShard.size() < Shards.SHARD_COUNT; i++) {
            String id = TestIds.value("exec-" + i);
            executionByShard.putIfAbsent(Shards.of(ExecutionId.of(id)), id);
        }
        assertThat(executionByShard).hasSize(Shards.SHARD_COUNT);
        // One shard alone can fill the visibility sample. Its peers have one execution each.
        List<String> offered = new ArrayList<>(executionByShard.values());
        int executions = Shards.SHARD_COUNT * 2;
        for (int i = 1; i <= 10_000 && offered.size() < executions; i++) {
            String id = TestIds.value("hot-" + i);
            if (Shards.of(ExecutionId.of(id)) == 0) {
                offered.add(id);
            }
        }
        assertThat(offered).hasSize(executions);
        Map<String, Integer> handlerCalls = new ConcurrentHashMap<>();
        handlerRegistry.register(
                WELCOME,
                (payload, ctx) -> handlerCalls.merge((String) payload, 1, Integer::sum),
                Object.class
        );
        CountDownLatch succeeded = new CountDownLatch(executions);
        CompletableFuture<Void> joinedA = new CompletableFuture<>();
        CompletableFuture<Void> joinedB = new CompletableFuture<>();
        Engine nodeA = node(observingMembership(joinedA), List.of(countDownOnSucceeded(succeeded)));
        Engine nodeB = node(observingMembership(joinedB), List.of(countDownOnSucceeded(succeeded)));

        nodeA.start();
        nodeB.start();
        try {
            CompletableFuture.allOf(joinedA, joinedB).get(10, TimeUnit.SECONDS);
            var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
            transaction.executeWithoutResult(_ -> offered.forEach(this::offer));
            assertThat(succeeded.await(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            nodeA.stop(Duration.ofSeconds(5));
            nodeB.stop(Duration.ofSeconds(5));
        }

        assertThat(handlerCalls).hasSize(executions);
        assertThat(handlerCalls.values()).containsOnly(1);
        assertThat(rawJdbcTemplate.queryForList(
                "SELECT execution_id FROM mohs_execution WHERE last_attempt_number <> 1", String.class))
                .as("an execution with more or less than one attempt").isEmpty();
        assertThat(rawJdbcTemplate.queryForList(
                "SELECT DISTINCT last_attempt_node_id FROM mohs_execution WHERE last_attempt_number > 0",
                String.class
        ))
                .containsExactlyInAnyOrder(nodeA.nodeId(), nodeB.nodeId());
        assertThat(rawJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM mohs_execution WHERE state = 'SUCCEEDED'",
                Integer.class
        ))
                .isEqualTo(executions);
        assertThat(rawJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM mohs_work WHERE work_state = 'LEASED'",
                Integer.class
        )).isZero();
    }

    @Test
    void recoversOnlyTheStrayBehindAFullPageOfActiveHandlers() throws Exception {
        setUpH2();
        assertOnlyTheSecondPageStrayIsRecovered();
    }

    @Test
    @Tag("docker")
    void sqlServerRecoversOnlyTheStrayBehindAFullPageOfActiveHandlers() throws Exception {
        setUpStores(SqlServerTestSupport.freshSchema(), new SqlServerJdbcDelegate());
        assertOnlyTheSecondPageStrayIsRecovered();
    }

    private void assertOnlyTheSecondPageStrayIsRecovered() throws Exception {
        String stray = TestIds.value("local-stray");
        int active = Engine.CANDIDATE_JOBS_PER_PAGE;
        jobStore.upsert(JobDefinition.of(
                WELCOME.value(),
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(0),
                Misfire.IGNORE,
                false
        ));
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transaction.executeWithoutResult(_ -> {
            offer(stray);
            for (int index = 0; index < active; index++) {
                offer(TestIds.value("long-handler-" + index));
            }
        });

        var started = new CountDownLatch(active);
        var release = new CountDownLatch(1);
        var recovered = new CountDownLatch(1);
        var completed = new CountDownLatch(active + 1);
        handlerRegistry.register(
                WELCOME,
                (payload, ctx) -> {
                    if (stray.equals(payload)) {
                        recovered.countDown();
                    } else {
                        started.countDown();
                        release.await();
                    }
                },
                Object.class
        );
        Engine engine = node(nodeStore, List.of(countDownOnSucceeded(completed)), active + 1);
        var orphanClaimedAt = delegate.splitTimestamp(NOW.plusSeconds(1));
        rawJdbcTemplate.update(
                """
                UPDATE mohs_work SET work_state = 'LEASED', visible_at = NULL,
                    node_id = ?, claim_token = ?, claimed_at = ?
                WHERE execution_id = ?
                """,
                engine.nodeId(),
                TestIds.value("undispatched-token"),
                orphanClaimedAt,
                stray
        );
        engine.start();
        try {
            assertThat(started.await(60, TimeUnit.SECONDS)).isTrue();
            // All active leases sort before the orphan. Move only the timestamp, preserving each fencing token.
            int aged = rawJdbcTemplate.update(
                    """
                    UPDATE mohs_work SET claimed_at = ? WHERE work_state = 'LEASED' AND execution_id <> ?
                    """,
                    delegate.splitTimestamp(NOW),
                    stray
            );
            assertThat(aged).isEqualTo(active);
            String activeTokens = "SELECT claim_token FROM mohs_work WHERE execution_id <> ? ORDER BY execution_id";
            var originalTokens = rawJdbcTemplate.queryForList(activeTokens, String.class, stray);
            clock.advance(Duration.ofSeconds(3));
            assertThat(recovered.await(10, TimeUnit.SECONDS)).as("the orphan on page two").isTrue();
            assertThat(rawJdbcTemplate.queryForList(activeTokens, String.class, stray)).isEqualTo(originalTokens);
            release.countDown();
            assertThat(completed.await(60, TimeUnit.SECONDS)).isTrue();
            int finished = rawJdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*) FROM mohs_execution WHERE state = 'SUCCEEDED' AND last_attempt_number = 1
                    """,
                    Integer.class
            );
            assertThat(finished).isEqualTo(active + 1);
        } finally {
            release.countDown();
            engine.stop(Duration.ofSeconds(5));
        }
    }

    /**
     * Failure detection, then the fence. Node A claims and starts a handler, then loses its network —
     * its heartbeat stops reaching the database while the handler is still running. Once A's lease
     * expires, node B reclaims the execution (attempt 1 fails as the node presumed dead) and retries
     * it (the budget allows one). While B's attempt 2 is RUNNING, A's handler finally returns: its
     * completion carries {@code (A, epoch, attempt 1)}, the lease now says {@code (B, attempt 2)},
     * and the fenced delete matches nothing — the zombie writes no attempt and touches no lease. Only
     * then does B finish. A zombie released after B had already completed would prove nothing: the
     * lease would be gone by any predicate.
     */
    @Test
    void aPeerReclaimsAndRetriesTheExecutionOfANodeThatStoppedHeartbeatingAndFencesItsZombie() throws Exception {
        setUpH2();
        leaseTtl = Duration.ofSeconds(3);
        assertRecoveryAfterLeaseExpires();
    }

    @Test
    @Tag("docker")
    void sqlServerPeerRecoversAfterRealLeaseExpiryAndRejectsTheOldHandlersCompletion() throws Exception {
        setUpStores(SqlServerTestSupport.freshSchema(), new SqlServerJdbcDelegate());
        leaseTtl = Duration.ofSeconds(15);
        assertRecoveryAfterLeaseExpires();
    }

    private void assertRecoveryAfterLeaseExpires() throws Exception {
        jobStore.upsert(JobDefinition.of(
                WELCOME.value(),
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(1),
                Misfire.IGNORE,
                false
        ));
        offer("01991337-0000-7000-8000-00000000001c");
        AtomicInteger handlerCalls = new AtomicInteger();
        CountDownLatch firstAttemptStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstAttempt = new CountDownLatch(1);
        CountDownLatch secondAttemptStarted = new CountDownLatch(1);
        CountDownLatch releaseSecondAttempt = new CountDownLatch(1);
        handlerRegistry.register(
                WELCOME, (payload, ctx) -> {
                    switch (handlerCalls.incrementAndGet()) {
                        case 1 -> {
                            firstAttemptStarted.countDown();
                            releaseFirstAttempt.await(leaseTtl.plusSeconds(20).toMillis(), TimeUnit.MILLISECONDS);
                        }
                        case 2 -> {
                            secondAttemptStarted.countDown();
                            releaseSecondAttempt.await(10, TimeUnit.SECONDS);
                        }
                        default -> throw new AssertionError("a third attempt ran");
                    }
                }, Object.class
        );
        PartitionableNodeStore heartbeatOfA = new PartitionableNodeStore(nodeStore);
        CompletableFuture<Instant> retryAtOnB = new CompletableFuture<>();
        CountDownLatch succeededOnB = new CountDownLatch(1);
        ExecutionListener recordRetryAt = event -> {
            if (event instanceof RetryScheduled scheduled) {
                retryAtOnB.complete(scheduled.retryAt());
            }
        };
        Engine nodeA = node(heartbeatOfA, List.of());
        Engine nodeB = node(nodeStore, List.of(recordRetryAt, countDownOnSucceeded(succeededOnB)));

        nodeA.start();
        try {
            assertThat(firstAttemptStarted.await(5, TimeUnit.SECONDS)).isTrue();
            // Interrupt heartbeats while the handler is in flight. The database expires the actual lease.
            heartbeatOfA.partition();
            nodeB.start();
            try {
                // The reclaim requeues attempt 2 behind the retry backoff; on a frozen clock that
                // instant never arrives by itself
                Instant retryAt = retryAtOnB.get(leaseTtl.plusSeconds(5).toMillis(), TimeUnit.MILLISECONDS);
                Instant observedRecovery = rawJdbcTemplate.queryForObject(
                        delegate.nowQuery(),
                        (rs, _) -> delegate.readNow(rs)
                );
                StoredNode lost = nodeStore.findAll().stream()
                        .filter(node -> node.nodeId().equals(nodeA.nodeId()))
                        .findFirst().orElseThrow();
                assertThat(lost.revoked()).isTrue();
                assertThat(Duration.between(lost.expiresAt(), observedRecovery))
                        .isBetween(Duration.ZERO, Duration.ofSeconds(5));
                clock.setTo(retryAt.plusSeconds(1));
                assertThat(secondAttemptStarted.await(10, TimeUnit.SECONDS)).isTrue();
                Map<String, Object> reclaimed = rawJdbcTemplate.queryForMap(
                        "SELECT last_attempt_number, last_attempt_node_id, last_attempt_outcome, last_attempt_error FROM mohs_execution WHERE execution_id = '01991337-0000-7000-8000-00000000001c'");
                assertThat(reclaimed).containsEntry("LAST_ATTEMPT_NUMBER", 1)
                        .containsEntry("LAST_ATTEMPT_NODE_ID", nodeA.nodeId())
                        .containsEntry("LAST_ATTEMPT_OUTCOME", "FAILED");
                assertThat(reclaimed.get("LAST_ATTEMPT_ERROR").toString()).contains("presumed dead");
                // The zombie finishes while B owns attempt 2; stop returns only after A's dispatch —
                // and its fenced delete — ran
                releaseFirstAttempt.countDown();
                nodeA.stop(Duration.ofSeconds(5));
                List<Map<String, Object>> leases = rawJdbcTemplate.queryForList(
                        "SELECT node_id, attempt FROM mohs_work WHERE work_state = 'LEASED' AND  execution_id = '01991337-0000-7000-8000-00000000001c'");
                assertThat(leases).as("B's lease survives the zombie's completion").singleElement()
                        .satisfies(lease -> assertThat(lease).containsEntry("NODE_ID", nodeB.nodeId()).containsEntry(
                                "ATTEMPT",
                                2
                        ));
                assertThat(rawJdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM mohs_execution WHERE execution_id = '01991337-0000-7000-8000-00000000001c' AND last_attempt_outcome = 'SUCCEEDED'",
                        Integer.class
                ))
                        .as("the zombie's SUCCEEDED must not have been written").isZero();
                releaseSecondAttempt.countDown();
                assertThat(succeededOnB.await(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                releaseSecondAttempt.countDown();
                nodeB.stop(Duration.ofSeconds(5));
            }
        } finally {
            releaseFirstAttempt.countDown();
            if (nodeA.state() != EngineState.STOPPED) {
                nodeA.stop(Duration.ofSeconds(5));
            }
        }

        assertThat(handlerCalls).hasValue(2);
        assertThat(historyStore.find(
                ExecutionId.of("01991337-0000-7000-8000-00000000001c"),
                clock.instant()
        ).orElseThrow().state())
                .isEqualTo(ExecutionState.SUCCEEDED);
        Map<String, Object> latest = rawJdbcTemplate.queryForMap(
                "SELECT last_attempt_number, last_attempt_node_id, last_attempt_outcome, last_attempt_error FROM mohs_execution WHERE execution_id = '01991337-0000-7000-8000-00000000001c'");
        assertThat(latest).containsEntry("LAST_ATTEMPT_NUMBER", 2).containsEntry("LAST_ATTEMPT_NODE_ID", nodeB.nodeId())
                .containsEntry("LAST_ATTEMPT_OUTCOME", "SUCCEEDED").containsEntry("LAST_ATTEMPT_ERROR", null);
        assertThat(rawJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM mohs_work WHERE work_state = 'LEASED'",
                Integer.class
        )).isZero();
    }
}
