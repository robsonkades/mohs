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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import javax.sql.DataSource;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.awaitility.Awaitility;
import org.h2.jdbcx.JdbcDataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.json.JsonMapper;
import io.mohs.core.EngineState;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.event.AttemptFailed;
import io.mohs.core.event.BatchCompleted;
import io.mohs.core.event.Cancelled;
import io.mohs.core.event.ExecutionListener;
import io.mohs.core.event.Failed;
import io.mohs.core.event.RetryScheduled;
import io.mohs.core.event.Succeeded;
import io.mohs.core.execution.Execution;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.execution.ExecutionState;
import io.mohs.core.job.JobKey;
import io.mohs.core.resource.ExecutionWindow;
import io.mohs.core.resource.MohsRunner;
import io.mohs.core.schedule.IntervalSpec;
import io.mohs.core.schedule.Misfire;
import io.mohs.core.schedule.OnDemandSpec;
import io.mohs.store.jdbc.JdbcBatchStore;
import io.mohs.store.jdbc.JdbcHistoryStore;
import io.mohs.store.jdbc.JdbcJobStore;
import io.mohs.store.jdbc.JdbcLeaseStore;
import io.mohs.store.jdbc.JdbcNodeStore;
import io.mohs.store.jdbc.JdbcRateLimitStore;
import io.mohs.store.jdbc.JdbcTimestamps;
import io.mohs.store.jdbc.JdbcSubmissionStore;
import io.mohs.store.jdbc.JdbcWorkQueue;
import io.mohs.store.jdbc.TestDatabaseClock;
import io.mohs.store.jdbc.TestWork;
import io.mohs.store.jdbc.delegate.H2JdbcDelegate;
import io.mohs.test.InputFixtures;
import io.mohs.test.MutableClock;
import io.mohs.test.TestIds;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

class EngineTest {

    record Handler() {
    }

    private static final Instant NOW = Instant.parse("2026-08-14T12:00:00Z");
    private static final Duration POLL_INTERVAL = Duration.ofMillis(20);
    private static final Duration LEASE_TTL = Duration.ofSeconds(30);
    private static final int BATCH_SIZE = 10;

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

    private final Logger engineLogger = (Logger) LoggerFactory.getLogger(
            Engine.class);

    @BeforeEach
    void setUp() {
        dataSource = freshH2DataSource();
        clock = new MutableClock(NOW, ZoneId.of("UTC"));
        rawJdbcTemplate = new JdbcTemplate(dataSource);
        jobStore = new JdbcJobStore(dataSource, clock, new H2JdbcDelegate());
        JdbcBatchStore batchStore = new JdbcBatchStore(dataSource, new H2JdbcDelegate());
        historyStore = new JdbcHistoryStore(dataSource, new H2JdbcDelegate());
        workQueue = new JdbcWorkQueue(dataSource, new H2JdbcDelegate());
        leaseStore = new JdbcLeaseStore(dataSource, new H2JdbcDelegate());
        rateLimitStore = new JdbcRateLimitStore(
                dataSource,
                TestDatabaseClock.at(new H2JdbcDelegate(), clock)
        );
        nodeStore = new JdbcNodeStore(dataSource, new H2JdbcDelegate());
        handlerRegistry = new HandlerRegistry();
    }

    private static DataSource freshH2DataSource() {
        JdbcDataSource h2 = new JdbcDataSource();
        h2.setURL("jdbc:h2:mem:engine-test-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        h2.setUser("sa");
        h2.setPassword("");
        new ResourceDatabasePopulator(new ClassPathResource("schema-h2.sql")).execute(h2);
        return h2;
    }

    private Engine newEngine(NodeStore nodeStoreOverride, List<ExecutionListener> listeners) {
        return newEngine(nodeStoreOverride, listeners, defaultRunnerRegistry());
    }

    private Engine newEngine(NodeStore nodeStoreOverride,
            List<ExecutionListener> listeners,
            RunnerRegistry runnerRegistry) {
        return newEngine(
                nodeStoreOverride,
                listeners,
                runnerRegistry,
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );
    }

    private Engine newEngine(NodeStore nodeStoreOverride,
            List<ExecutionListener> listeners,
            RunnerRegistry runnerRegistry,
            EngineSettings settings) {
        return assembleEngine(
                workQueue,
                leaseStore,
                historyStore,
                nodeStoreOverride,
                listeners,
                runnerRegistry,
                settings
        );
    }

    /**
     * The common assembly: a real dispatcher, trigger firer and tick scheduler over the fixture's ports —
     * the overrides simulate a failure at a single point (queue, ownership, history or node) without
     * touching the rest.
     */
    private Engine assembleEngine(WorkQueue workQueueOverride,
            LeaseStore leaseStoreOverride,
            HistoryStore historyStoreOverride,
            NodeStore nodeStoreOverride,
            List<ExecutionListener> listeners,
            RunnerRegistry runnerRegistry,
            EngineSettings settings) {
        return assembleEngine(
                jobStore, workQueueOverride, leaseStoreOverride, historyStoreOverride, nodeStoreOverride,
                listeners, runnerRegistry, settings
        );
    }

    private Engine assembleEngine(JobStore jobStoreOverride, WorkQueue workQueueOverride, LeaseStore leaseStoreOverride,
            HistoryStore historyStoreOverride, NodeStore nodeStoreOverride, List<ExecutionListener> listeners,
            RunnerRegistry runnerRegistry, EngineSettings settings) {
        return assembleEngine(
                jobStoreOverride, workQueueOverride, leaseStoreOverride, historyStoreOverride,
                nodeStoreOverride, new ExecutionWindowRegistry(List.of()), listeners, runnerRegistry, settings
        );
    }

    private Engine assembleEngine(JobStore jobStoreOverride, WorkQueue workQueueOverride, LeaseStore leaseStoreOverride,
            HistoryStore historyStoreOverride, NodeStore nodeStoreOverride, ExecutionWindowRegistry windowRegistry,
            List<ExecutionListener> listeners, RunnerRegistry runnerRegistry, EngineSettings settings) {
        return assembleEngine(
                jobStoreOverride, workQueueOverride, leaseStoreOverride, historyStoreOverride,
                nodeStoreOverride, windowRegistry, listeners, runnerRegistry, settings, clock
        );
    }

    /**
     * An explicit {@code engineClock}, because the loop's cadence is the one behaviour
     * {@link MutableClock} cannot exercise: the sleep is real, the clock is frozen, and a PUNCTUALITY
     * test needs both on the same scale (see
     * {@code recurringJobFiresOnItsOwnIntervalNotOnTheBackoffPoints}).
     *
     * <p>It swaps the ENGINE's clock, not the fixture's: the {@code batchStore} inside
     * {@code leaseStore}/{@code workQueue} and the {@code rateLimitStore} stay on the frozen
     * {@link MutableClock}. Harmless while neither batches nor rate limits enter the test — anyone
     * copying this overload into a scenario that uses both must pass the same clock to the stores too.
     */
    private Engine assembleEngine(JobStore jobStoreOverride,
            WorkQueue workQueueOverride,
            LeaseStore leaseStoreOverride,
            HistoryStore historyStoreOverride,
            NodeStore nodeStoreOverride,
            ExecutionWindowRegistry windowRegistry,
            List<ExecutionListener> listeners,
            RunnerRegistry runnerRegistry,
            EngineSettings settings,
            Clock engineClock) {
        return assembleEngine(
                jobStoreOverride, workQueueOverride, leaseStoreOverride, historyStoreOverride,
                nodeStoreOverride, windowRegistry, listeners, runnerRegistry, settings, engineClock,
                new SimpleMeterRegistry()
        );
    }

    /**
     * The overload with the registry in the caller's hands — for the tests that read a meter back.
     */
    private Engine assembleEngine(JobStore jobStoreOverride,
            WorkQueue workQueueOverride,
            LeaseStore leaseStoreOverride,
            HistoryStore historyStoreOverride,
            NodeStore nodeStoreOverride,
            ExecutionWindowRegistry windowRegistry,
            List<ExecutionListener> listeners,
            RunnerRegistry runnerRegistry,
            EngineSettings settings,
            Clock engineClock,
            MeterRegistry meterRegistry) {
        return assembleEngine(
                jobStoreOverride,
                workQueueOverride,
                leaseStoreOverride,
                historyStoreOverride,
                nodeStoreOverride,
                new JdbcSubmissionStore(dataSource, new H2JdbcDelegate(), Duration.ofDays(7)),
                windowRegistry,
                listeners,
                runnerRegistry,
                settings,
                engineClock,
                meterRegistry
        );
    }

    /**
     * The overload with the trigger firer in the caller's hands — for the tests that slow the firing down.
     */
    private Engine assembleEngine(JobStore jobStoreOverride, WorkQueue workQueueOverride, LeaseStore leaseStoreOverride,
            HistoryStore historyStoreOverride, NodeStore nodeStoreOverride, TriggerFirer triggerFirer,
            ExecutionWindowRegistry windowRegistry, List<ExecutionListener> listeners, RunnerRegistry runnerRegistry,
            EngineSettings settings, Clock engineClock, MeterRegistry meterRegistry) {
        AsyncTaskExecutor eventExecutor = MohsExecutors.ioBoundExecutor("mohs-events-test", 16);
        EngineMetrics metrics = new EngineMetrics(meterRegistry);
        Dispatcher dispatcher = new Dispatcher(
                leaseStoreOverride,
                jobStoreOverride,
                handlerRegistry,
                engineClock,
                List.of(),
                listeners,
                eventExecutor,
                metrics
        );
        return new Engine(
                workQueueOverride,
                dispatcher,
                historyStoreOverride,
                leaseStoreOverride,
                jobStoreOverride,
                nodeStoreOverride,
                triggerFirer,
                windowRegistry,
                rateLimitStore,
                engineClock,
                settings,
                runnerRegistry,
                metrics
        );
    }

    private static RunnerRegistry defaultRunnerRegistry() {
        return new RunnerRegistry(List.of(MohsRunner.io(RunnerRegistry.DEFAULT_RUNNER).maxConcurrent(BATCH_SIZE).build()));
    }

    /**
     * An engine whose queue and node store record a single trail of {@code tick}/{@code claim:N} — since
     * both run only on the tick's thread, the trail's order IS the tick's structure, and it proves how
     * many claim rounds happened INSIDE each one.
     */
    private Engine newEngineWithTickTrace(List<String> trace,
            CountingNodeStore counting,
            List<ExecutionListener> listeners,
            EngineSettings settings) {
        return newEngineWithTickTrace(trace, counting, listeners, settings, workQueue);
    }

    private Engine newEngineWithTickTrace(List<String> trace, CountingNodeStore counting,
            List<ExecutionListener> listeners, EngineSettings settings, WorkQueue source) {
        WorkQueue tracingQueue = new WorkQueue() {
            @Override
            public List<JobKey> findCandidateJobs(int shard, @Nullable JobKey after, int limit, Instant horizon) {
                var page = source.findCandidateJobs(shard, after, limit, horizon);
                trace.add("page:" + page.size());
                return page;
            }

            @Override
            public List<ClaimedWork> claim(int shard,
                    String nodeId,
                    int limit,
                    Collection<JobKey> inadmissible,
                    Instant now) {
                List<ClaimedWork> claimed = source.claim(shard, nodeId, limit, inadmissible, now);
                trace.add("claim:" + claimed.size());
                return claimed;
            }

            @Override
            public boolean hasVisibleWork(Collection<Integer> shards, Instant now) {
                boolean found = source.hasVisibleWork(shards, now);
                trace.add("probe:" + found);
                return found;
            }

            @Override
            public long countVisible(Instant now) {
                return source.countVisible(now);
            }

            @Override
            public int requeue(List<Requeue> orders) {
                return source.requeue(orders);
            }

            @Override
            public boolean cancel(ExecutionId id, Instant now) {
                return source.cancel(id, now);
            }

            @Override
            public boolean rearmForManualRetry(ExecutionId id, Instant now) {
                return source.rearmForManualRetry(id, now);
            }
        };
        NodeStore tracingNodeStore = new NodeStore() {
            @Override
            public StoredNode register(String nodeId,
                    EngineState state,
                    Duration ttl,
                    ExecutableCatalog catalog) {
                trace.add("tick");
                var result = counting.register(nodeId, state, ttl, catalog);
                return result;
            }

            @Override
            public Optional<StoredNode> renew(String nodeId, EngineState state, Duration ttl) {
                trace.add("tick");
                var result = counting.renew(nodeId, state, ttl);
                return result;
            }

            @Override
            public boolean revokeExpired(String nodeId) {
                return counting.revokeExpired(nodeId);
            }

            @Override
            public void stop(String nodeId) {
                counting.stop(nodeId);
            }

            @Override
            public List<StoredNode> findAll() {
                return counting.findAll();
            }

            @Override
            public int deleteHeartbeatsBefore(Instant cutoff) {
                return counting.deleteHeartbeatsBefore(cutoff);
            }
        };
        return assembleEngine(
                tracingQueue,
                leaseStore,
                historyStore,
                tracingNodeStore,
                listeners,
                defaultRunnerRegistry(),
                settings
        );
    }

    /**
     * Complete windows of the trail: claims grouped by tick, discarding the window still open at the end.
     *
     * <p>Since the lap arrived, each statement probes ONE shard and the fixture seeds everything into
     * shard 0 — the empty probes ({@code claim:0}) are just the lap circling owned-but-empty shards. The
     * structure being asserted (how many batches per tick, the chaining, the early stop) is that of the
     * claims that found work, so the zeros leave the window.
     */
    private static List<List<Integer>> claimsPerTick(List<String> trace) {
        List<String> snapshot;
        synchronized (trace) {
            snapshot = List.copyOf(trace);
        }
        List<List<Integer>> ticks = new ArrayList<>();
        List<Integer> current = null;
        for (String entry : snapshot) {
            if (entry.equals("tick")) {
                current = new ArrayList<>();
                ticks.add(current);
            } else if (current != null && entry.startsWith("claim:")) {
                int claimed = Integer.parseInt(entry.substring("claim:".length()));
                if (claimed > 0) {
                    current.add(claimed);
                }
            }
        }
        if (!ticks.isEmpty()) {
            ticks.removeLast();
        }
        return ticks;
    }

    /**
     * The RAW probes (empty ones included) of the tick — it pins the SELECT savings the empty-filter above would hide.
     */
    private static long rawClaimStatementsInTick(List<String> trace, int tickIndex) {
        return entriesInTick(trace, tickIndex, "claim:");
    }

    /**
     * The idle gate's existence probes — the ONE-statement alternative to the whole lap.
     */
    private static long emptyGateProbesInTick(List<String> trace, int tickIndex) {
        return entriesInTick(trace, tickIndex, "probe:");
    }

    private static long entriesInTick(List<String> trace, int tickIndex, String prefix) {
        List<String> snapshot;
        synchronized (trace) {
            snapshot = List.copyOf(trace);
        }
        int tick = -1;
        long statements = 0;
        for (String entry : snapshot) {
            if (entry.equals("tick")) {
                tick++;
            } else if (tick == tickIndex && entry.startsWith(prefix)) {
                statements++;
            }
        }
        return statements;
    }

    private void seedEnqueuedExecution(String id, String jobKey, Object payload) {
        seedEnqueuedExecution(id, jobKey, payload, NOW.minusSeconds(1), null);
    }

    private void seedEnqueuedExecution(String id, String jobKey, Object payload, Instant scheduledAt) {
        seedEnqueuedExecution(id, jobKey, payload, scheduledAt, null);
    }

    /**
     * {@code retries(0)} declared, not inherited: half this fixture's tests measure the TERMINAL path
     * (timeout, watchdog, shutdown, missing handler), which is only reachable without a retry budget.
     * Whoever needs the path with a retry declares their own, as
     * {@link #aManuallyRearmedExecutionRunsOnceMoreAndFailsTerminally} does.
     */
    private void seedEnqueuedExecution(String id,
            String jobKey,
            Object payload,
            Instant scheduledAt,
            @Nullable String runner) {
        var options = JobOptions.defaults().withRetries(0);
        if (runner != null) {
            options = options.withRunner(runner);
        }
        jobStore.upsert(JobDefinition.of(
                jobKey, new OnDemandSpec(), options,
                Misfire.IGNORE, false
        ));
        recordAndOffer(id, jobKey, payload, scheduledAt);
    }

    /**
     * The enqueue unit without the upsert — for tests that register the definition themselves.
     */
    private void recordAndOffer(String id, String jobKey, Object payload, Instant scheduledAt) {
        recordAndOffer(id, jobKey, payload, scheduledAt, 0);
    }

    private void recordAndOffer(String id, String jobKey, Object payload, Instant scheduledAt, int shard) {
        TestWork.history(
                dataSource, new H2JdbcDelegate(), List.of(new SubmissionStore.NewExecution(
                        ExecutionId.of(id),
                        JobKey.of(jobKey),
                        shard,
                        20,
                        scheduledAt,
                        NOW,
                        "test",
                        null,
                        null,
                        InputFixtures.encode(JobKey.of(jobKey), payload),
                        SubmissionStore.Origin.MANUAL,
                        null
                ))
        );
        TestWork.ready(
                dataSource,
                new H2JdbcDelegate(),
                List.of(new WorkQueue.ReadyEntry(ExecutionId.of(id), JobKey.of(jobKey), shard, 20, 1, scheduledAt))
        );
    }

    /**
     * The derived read model's state: advisory plus lease plus queue — what the public API sees.
     */
    private ExecutionState stateOf(String id) {
        return historyStore.find(ExecutionId.of(id), clock.instant()).orElseThrow().state();
    }

    /**
     * RUNNING derivado = posse viva ({@code mohs_lease}); ENQUEUED = entrada na fila.
     */
    private int leaseCount() {
        Integer count = rawJdbcTemplate.queryForObject(
                "SELECT count(*) FROM mohs_work WHERE work_state = 'LEASED'",
                Integer.class
        );
        return count == null ? 0 : count;
    }

    private int readyCount() {
        Integer count = rawJdbcTemplate.queryForObject(
                "SELECT count(*) FROM mohs_work WHERE work_state = 'READY'",
                Integer.class
        );
        return count == null ? 0 : count;
    }

    private int terminalCount(ExecutionState state) {
        Integer count = rawJdbcTemplate.queryForObject(
                "SELECT count(*) FROM mohs_execution WHERE state = ?",
                Integer.class,
                state.name()
        );
        return count == null ? 0 : count;
    }

    @Test
    void startClaimsAndDispatchesUntilSuccess() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );
        CountDownLatch succeeded = new CountDownLatch(1);
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                succeeded.countDown();
            }
        };
        Engine engine = newEngine(nodeStore, List.of(listener));

        engine.start();
        try {
            assertThat(succeeded.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
    }

    /**
     * The worst failure mode this cycle fixed: the tick's seven steps sat under ONE try/catch, and the
     * heartbeat is the first — when a maintenance step blew up, the node stayed alive and RUNNING to its
     * peers, owning 1/n of the shards, and claimed NOTHING. {@code purgeStaleNodeRows} is the natural
     * candidate: it issues the same DELETE on every node on every tick, a SQL Server deadlock classic.
     *
     * <p>Without this test, the next refactor that regroups the tick under a single try returns to the
     * previous state with nothing to flag it — and the production symptom (a node heartbeating, idle,
     * with no visible error) is among the most expensive to diagnose.
     */
    @Test
    void aFailingMaintenanceStepDoesNotStopTheClaimInTheSameTick() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "poll",
                new IntervalSpec(Duration.ofSeconds(10), false),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        ));
        handlerRegistry.register(
                JobKey.of("poll"), (payload, ctx) -> {
                }, Object.class
        );
        CountDownLatch succeeded = new CountDownLatch(1);
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                succeeded.countDown();
            }
        };
        NodeStore purgeAlwaysFails = new NodeStore() {
            @Override
            public StoredNode register(String nodeId,
                    EngineState state,
                    Duration ttl,
                    ExecutableCatalog catalog) {
                var result = nodeStore.register(nodeId, state, ttl, catalog);
                return result;
            }

            @Override
            public Optional<StoredNode> renew(String nodeId, EngineState state, Duration ttl) {
                var result = nodeStore.renew(nodeId, state, ttl);
                return result;
            }

            @Override
            public boolean revokeExpired(String nodeId) {
                return nodeStore.revokeExpired(nodeId);
            }

            @Override
            public void stop(String nodeId) {
                nodeStore.stop(nodeId);
            }

            @Override
            public List<StoredNode> findAll() {
                return nodeStore.findAll();
            }

            @Override
            public int deleteHeartbeatsBefore(Instant cutoff) {
                throw new DataAccessResourceFailureException("deadlock on mohs_nodes — every node deletes these rows");
            }
        };
        clock.advance(Duration.ofSeconds(15)); // the firing armed at upsert (NOW+10s) becomes due
        Engine engine = newEngine(purgeAlwaysFails, List.of(listener));

        engine.start();
        try {
            assertThat(succeeded.await(5, TimeUnit.SECONDS))
                    .as("failing maintenance must not steal the tick's fire and claim — the claim is why it exists")
                    .isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
    }

    /**
     * End to end: a due trigger materialises the occurrence within the tick (history plus queue), the SAME tick's claim takes it and the dispatch runs it — and the trigger advances along the series.
     */
    @Test
    void recurringJobFiresWhenDueAndAdvancesTheTrigger() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "poll",
                new IntervalSpec(Duration.ofSeconds(10), false),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        ));
        handlerRegistry.register(
                JobKey.of("poll"), (payload, ctx) -> {
                }, Object.class
        );
        CountDownLatch succeeded = new CountDownLatch(1);
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                succeeded.countDown();
            }
        };
        // The firing armed at upsert (NOW+10s) becomes due, 5s late — within the threshold, so it fires normally
        clock.advance(Duration.ofSeconds(15));
        Engine engine = newEngine(nodeStore, List.of(listener));

        engine.start();
        try {
            assertThat(succeeded.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }

        // Exactly one occurrence (the clock frozen at NOW+15s: the next one, NOW+20s, is not due yet)
        String actor = rawJdbcTemplate.queryForObject(
                "SELECT actor FROM mohs_execution WHERE job_key = 'poll'", String.class);
        assertThat(actor).isEqualTo(Execution.SCHEDULER_ACTOR);
        Instant scheduledAt = JdbcTimestamps.fromUtcLocalDateTime(rawJdbcTemplate.queryForObject(
                "SELECT scheduled_at FROM mohs_execution WHERE job_key = 'poll'", LocalDateTime.class));
        assertThat(scheduledAt).isEqualTo(NOW.plusSeconds(10)); // the occurrence's identity, not the insertion's instant
        Instant nextFireAt = JdbcTimestamps.fromUtcLocalDateTime(rawJdbcTemplate.queryForObject(
                "SELECT next_fire_at FROM mohs_job_definitions WHERE job_key = 'poll'", LocalDateTime.class));
        assertThat(nextFireAt).isEqualTo(NOW.plusSeconds(20));
    }

    /**
     * The regression guard: the loop must not sleep past a {@code next_fire_at} it knows about.
     *
     * <p>It reproduces the REPORTED symptom — the demo's {@code PT1S} job firing in pairs of ~0.4s and
     * ~1.6s, never at 1.0s — with the same configuration shape that produced it: a 25ms floor and a 2s
     * ceiling, with the backoff waking at {@code 25, 75, 175, 375, 775, 1575ms}. None of those points is
     * the round second: without the cap, an occurrence due at {@code +1000ms} waits until {@code 1575}
     * and the next comes out almost on time — the pair repeats.
     *
     * <p>Hence the assertion is about the INTERVAL between successive executions, not the total time: the
     * count was always right in the defect (one firing per second), what was wrong was the spacing. And
     * it is ONE-SIDED: in the defect, every ~1.6s interval comes paired with a ~0.4s one, so the floor
     * discriminates on its own — a ceiling would only convert a machine pause into a failure.
     *
     * <p>The floor is NOT immune to a slow machine: the stamp is taken INSIDE the handler, so a dispatch
     * delay inflates one interval and steals the same amount from the next. Measured under an
     * oversubscribed CPU: 0.83s. The 600ms is the margin between the defect (0.39-0.43s) and that
     * jitter. A known residue: a tick more than a second late makes {@code FiringPlanner} materialise the
     * overdue occurrences in the same firing — they come out in one batch and the interval goes to zero.
     *
     * <p>A REAL clock in this test (not the fixture's {@link MutableClock}): punctuality is precisely the
     * relationship between the schedule's time and the sleep's time — freezing either erases the
     * behaviour being measured.
     */
    @Test
    void recurringJobFiresOnItsOwnIntervalNotOnTheBackoffPoints() throws Exception {
        Clock realClock = Clock.systemUTC();
        JdbcJobStore punctualJobStore = new JdbcJobStore(dataSource, realClock, new H2JdbcDelegate());
        punctualJobStore.upsert(JobDefinition.of(
                "punctual",
                new IntervalSpec(Duration.ofSeconds(1), false),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        ));
        List<Instant> firedAt = new CopyOnWriteArrayList<>();
        CountDownLatch fired = new CountDownLatch(4);
        handlerRegistry.register(
                JobKey.of("punctual"), (payload, ctx) -> {
                    firedAt.add(realClock.instant());
                    fired.countDown();
                }, Object.class
        );
        Engine engine = assembleEngine(
                punctualJobStore, workQueue, leaseStore, historyStore, nodeStore,
                new ExecutionWindowRegistry(List.of()), List.of(), defaultRunnerRegistry(),
                new EngineSettings(
                        Duration.ofMillis(25),
                        Duration.ofSeconds(2),
                        BATCH_SIZE,
                        10,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                ), realClock
        );

        engine.start();
        try {
            assertThat(fired.await(10, TimeUnit.SECONDS))
                    .as("four occurrences of a PT1S job must fire inside a 10s budget")
                    .isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }

        List<Duration> gaps = new ArrayList<>();
        for (int i = 1; i < firedAt.size(); i++) {
            gaps.add(Duration.between(firedAt.get(i - 1), firedAt.get(i)));
        }
        assertThat(gaps)
                .as("successive occurrences of a PT1S job — never the 0,4s leg of the backoff-point pair")
                .isNotEmpty()
                .allSatisfy(gap -> assertThat(gap).isGreaterThanOrEqualTo(Duration.ofMillis(600)));
    }

    /**
     * The pairing the sleep cap depends on and that {@link EngineSleepTest} cannot reach: the sleep's
     * horizon must not see a trigger {@code findDueRecurring} would not fire.
     *
     * <p>One side is the Java filter ({@code !paused && !orphaned}), the other is the SQL {@code WHERE} —
     * and this is the only test that submits both to the SAME fixture, including the
     * {@code retired = false} the horizon inherits from {@code findAll} and cannot repeat on its own.
     * Diverging the two sides is a silent failure: the node wakes at the cadence of a trigger nobody
     * fires, and only ticks per second reveals it.
     */
    @Test
    void theHorizonSeesExactlyWhatFindDueRecurringWouldFire() {
        for (String key : List.of("paused", "retired")) {
            jobStore.upsert(JobDefinition.of(
                    key,
                    new IntervalSpec(Duration.ofMinutes(5), false),
                    JobOptions.defaults(),
                    Misfire.IGNORE,
                    false
            ));
        }
        jobStore.pause(JobKey.of("paused"));
        jobStore.remove(JobKey.of("retired"));
        // The healthy one is armed LATER, and therefore LATER in time: if any of the three leaked into the
        // horizon, the earliest of them would win the comparison
        clock.advance(Duration.ofMinutes(1));
        jobStore.upsert(JobDefinition.of(
                "healthy",
                new IntervalSpec(Duration.ofMinutes(5), false),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        ));
        Instant healthyFire = jobStore.find(JobKey.of("healthy")).orElseThrow().nextFireAt();
        List<StoredJob> snapshot;
        try (var all = jobStore.findAll()) {
            snapshot = all.toList();
        }

        assertThat(jobStore.findDueRecurring(NOW.plusSeconds(600), 100).jobs())
                .extracting(job -> job.definition().key().value())
                .containsExactly("healthy");
        assertThat(jobStore.nextFireAfter(NOW).orElse(null))
                .as("waking for a trigger nobody fires is a silent failure — visible only in ticks per second")
                .isEqualTo(healthyFire);
    }

    @Test
    void heartbeatReflectsCurrentStateAcrossPauseAndResume() throws Exception {
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(2));
        Engine engine = newEngine(counting, List.of());

        engine.start();
        try {
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(nodeStore.findAll()).extracting(StoredNode::state).containsExactly(EngineState.RUNNING);

            counting.resetLatch(new CountDownLatch(2));
            engine.pause();
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(nodeStore.findAll()).extracting(StoredNode::state).containsExactly(EngineState.PAUSED);

            counting.resetLatch(new CountDownLatch(2));
            engine.resume();
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(nodeStore.findAll()).extracting(StoredNode::state).containsExactly(EngineState.RUNNING);
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
    }

    @Test
    void pauseStopsNewClaimsUntilResumed() throws Exception {
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(2));
        Engine engine = newEngine(counting, List.of());
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );

        jobStore.upsert(JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        ));
        engine.start();
        try {
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
            engine.pause();

            // Ticks are serialised by scheduleWithFixedDelay (the next is only scheduled when the previous
            // returns). Within the tick, state.get() — the claim's gate — comes BEFORE the heartbeat: the
            // 1st fresh heartbeat may belong to a tick already in flight that read RUNNING and is still
            // going to claim. The 2nd heartbeat necessarily belongs to a tick that only started after the
            // in-flight one finished, claim included — only then is it safe to seed (a real flake was
            // observed with the seeding before this marker).
            counting.resetLatch(new CountDownLatch(2));
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();

            seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
            counting.resetLatch(new CountDownLatch(3));
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.ENQUEUED);

            // No listener here — the final assertion is about persisted state, not an event; waiting a few
            // more real ticks is enough for a no-op handler to be claimed and completed.
            engine.resume();
            counting.resetLatch(new CountDownLatch(3));
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
    }

    /**
     * Liveness lives on the NODE: a handler slower than any TTL survives while the node keeps ticking,
     * with no per-execution renewal (the lease does not even carry an expiry of its own). The clock's
     * advance deliberately exceeds {@code lease-ttl}: nothing reclaims the ownership, because the
     * heartbeat runs BEFORE the reaper within the same tick (the ordering that kills self-reaping) and
     * the node's promise stays fresh.
     */
    @Test
    void aHandlerOutlivingItsExecutionLeaseSurvivesWhileTheNodeTicks() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        CountDownLatch handlerStarted = new CountDownLatch(1);
        CountDownLatch releaseHandler = new CountDownLatch(1);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    handlerStarted.countDown();
                    releaseHandler.await(10, TimeUnit.SECONDS);
                }, Object.class
        );
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(2));
        Engine engine = newEngine(counting, List.of());

        engine.start();
        try {
            assertThat(handlerStarted.await(5, TimeUnit.SECONDS)).isTrue();
            clock.advance(LEASE_TTL.plusSeconds(5));
            counting.resetLatch(new CountDownLatch(2));
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();

            // The ownership still belongs to this node and no synthetic attempt was written
            assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.RUNNING);
            assertThat(rawJdbcTemplate.queryForObject(
                    "SELECT COALESCE(SUM(last_attempt_number), 0) FROM mohs_execution WHERE execution_id = '01991337-0000-7000-8000-00000000001c'",
                    Integer.class
            )).isZero();
        } finally {
            releaseHandler.countDown();
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
    }

    /**
     * Each tick's claim is bounded by the dispatch headroom ({@code dispatchConcurrency} minus in-flight)
     * — a saturated node stops claiming rather than exceeding the runner's ceiling. The surplus stays in
     * the queue ({@code mohs_ready}), claimable by any node with headroom.
     */
    @Test
    void claimIsBoundedByTheFreeDispatchCapacity() throws Exception {
        for (int i = 1; i <= 5; i++) {
            seedEnqueuedExecution(TestIds.value("exec-" + i), "welcome-email", "hello");
        }
        int dispatchConcurrency = 2;
        CountDownLatch handlersStarted = new CountDownLatch(dispatchConcurrency);
        CountDownLatch releaseHandlers = new CountDownLatch(1);
        CountDownLatch allSucceeded = new CountDownLatch(5);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    handlersStarted.countDown();
                    releaseHandlers.await(10, TimeUnit.SECONDS);
                }, Object.class
        );
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                allSucceeded.countDown();
            }
        };
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(2));
        Engine engine = newEngine(
                counting, List.of(listener), defaultRunnerRegistry(),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        BATCH_SIZE,
                        dispatchConcurrency,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            assertThat(handlersStarted.await(5, TimeUnit.SECONDS)).isTrue();
            // At least 2 complete ticks with the node saturated: headroom 0, so no new claim can happen
            counting.resetLatch(new CountDownLatch(3));
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(leaseCount()).isEqualTo(dispatchConcurrency);
            assertThat(readyCount()).isEqualTo(3);

            releaseHandlers.countDown();
            // With the headroom back, the following ticks drain the surplus
            assertThat(allSucceeded.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseHandlers.countDown();
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(terminalCount(ExecutionState.SUCCEEDED)).isEqualTo(5);
    }

    /**
     * The define-plus-schedule race within one tick (a real bug — about 50% failure in the starter's
     * end-to-end test that defines and schedules in sequence): the tick's definitions snapshot PRECEDES
     * the claim, so a newborn job may be outside the snapshot with its entry already in the queue — and
     * it is NOT a removed job.
     *
     * <p>A snapshot miss cures with a fresh query ({@code jobStore.find}); without it, the execution died
     * a terminal FAILED with the "removed" message. A jobStore blind in findAll makes the miss
     * deterministic.
     */
    @Test
    void aJobBornAfterTheTickSnapshotStillDispatches() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );
        JobStore snapshotBlind = mock(JobStore.class, delegatesTo(jobStore));
        doAnswer(_ -> Stream.<StoredJob>empty()).when(snapshotBlind).findAll();
        CountDownLatch succeeded = new CountDownLatch(1);
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                succeeded.countDown();
            }
        };
        Engine engine = assembleEngine(
                snapshotBlind,
                workQueue,
                leaseStore,
                historyStore,
                nodeStore,
                List.of(listener),
                defaultRunnerRegistry(),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            assertThat(succeeded.await(
                    5,
                    TimeUnit.SECONDS
            )).as("a just-born job dispatches despite the stale snapshot").isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
    }

    /**
     * The heal's complement: the fresh query's find is MEMOISED into the snapshot — without that, the
     * Admission of the same tick's later rounds would not see the newborn's leases ({@code leaseCount}
     * = 0) and {@code maxConcurrentExecutions}'s mutex would become a no-op, up to
     * {@code claimRounds x cap} concurrent executions on a single node.
     *
     * <p>{@code batchSize=1} plus {@code claimRounds=2} forces exactly round 2 inside the birth tick (the
     * findAll is blind only on the first call).
     */
    @Test
    void aJobBornAfterTheSnapshotStillHonoursItsConcurrencyCapAcrossClaimRounds() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "single-file",
                new OnDemandSpec(),
                JobOptions.defaults().withMaxConcurrentExecutions(1),
                Misfire.IGNORE,
                false
        ));
        recordAndOffer("01991337-0000-7000-8000-00000000001c", "single-file", "hello", NOW.minusSeconds(2));
        recordAndOffer("01991337-0000-7000-8000-00000000001e", "single-file", "hello", NOW.minusSeconds(1));
        CountDownLatch handlerStarted = new CountDownLatch(1);
        CountDownLatch releaseHandlers = new CountDownLatch(1);
        CountDownLatch bothSucceeded = new CountDownLatch(2);
        handlerRegistry.register(
                JobKey.of("single-file"), (payload, ctx) -> {
                    handlerStarted.countDown();
                    releaseHandlers.await(10, TimeUnit.SECONDS);
                }, Object.class
        );
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                bothSucceeded.countDown();
            }
        };
        JobStore blindOnce = mock(JobStore.class, delegatesTo(jobStore));
        AtomicBoolean firstSnapshot = new AtomicBoolean(true);
        doAnswer(_ -> firstSnapshot.getAndSet(false) ? Stream.<StoredJob>empty() : jobStore.findAll())
                .when(blindOnce).findAll();
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(2));
        Engine engine = assembleEngine(
                blindOnce, workQueue, leaseStore, historyStore, counting, List.of(listener),
                defaultRunnerRegistry(),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        1,
                        10,
                        2,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            assertThat(handlerStarted.await(5, TimeUnit.SECONDS)).isTrue();
            counting.resetLatch(new CountDownLatch(3));
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();

            // The blind tick's round 2 did NOT break the mutex: one ownership, one in the queue
            assertThat(leaseCount()).isEqualTo(1);
            assertThat(readyCount()).isEqualTo(1);

            releaseHandlers.countDown();
            assertThat(bothSucceeded.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseHandlers.countDown();
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(rawJdbcTemplate.queryForList(
                "SELECT last_attempt_number FROM mohs_execution WHERE last_attempt_number > 0",
                Integer.class
        )).containsExactly(1, 1);
    }

    /**
     * The window as a second line of defence: a newborn job (outside the snapshot) with a CLOSED window
     * does not run — {@code admitFor} blocks it and returns it to the queue with the SAME attempt. It is
     * the only guard between the queue and the window when the pre-claim filter does not know the job (or
     * was discarded in {@code MAX_INADMISSIBLE_FILTER}'s degraded mode).
     */
    @Test
    void aJobBornAfterTheSnapshotInsideAClosedWindowIsRequeuedNotDispatched() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "night-batch",
                new OnDemandSpec(),
                JobOptions.defaults().withWindow("night"),
                Misfire.IGNORE,
                false
        ));
        recordAndOffer("01991337-0000-7000-8000-00000000001c", "night-batch", "hello", NOW.minusSeconds(1));
        AtomicBoolean handlerRan = new AtomicBoolean();
        handlerRegistry.register(JobKey.of("night-batch"), (payload, ctx) -> handlerRan.set(true), Object.class);
        JobStore alwaysBlind = mock(JobStore.class, delegatesTo(jobStore));
        // ALWAYS blind: every round exercises the heal path — the guard's worst case
        doAnswer(_ -> Stream.<StoredJob>empty()).when(alwaysBlind).findAll();
        ExecutionWindowRegistry closedWindow = new ExecutionWindowRegistry(
                List.of(new ExecutionWindow("night", List.of(_ -> true))));
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(3));
        Engine engine = assembleEngine(
                alwaysBlind,
                workQueue,
                leaseStore,
                historyStore,
                counting,
                closedWindow,
                List.of(),
                defaultRunnerRegistry(),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(handlerRan.get()).isFalse();
            assertThat(leaseCount()).isZero();
            assertThat(readyCount()).isEqualTo(1);
            assertThat(rawJdbcTemplate.queryForObject(
                    "SELECT attempt FROM mohs_work WHERE work_state = 'READY'",
                    Integer.class
            )).isEqualTo(1);
            assertThat(rawJdbcTemplate.queryForObject(
                    "SELECT COALESCE(SUM(last_attempt_number), 0) FROM mohs_execution",
                    Integer.class
            )).isZero();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
    }

    @Test
    void closedPagesDoNotStarveAnAdmissibleSuccessorOrConsumeAttempts() throws Exception {
        int closedJobs = Engine.CANDIDATE_JOBS_PER_PAGE * 2 + 1;
        for (int i = 0; i < closedJobs; i++) {
            String key = "closed-%04d".formatted(i);
            handlerRegistry.register(
                    JobKey.of(key), (payload, ctx) -> {
                    }, Object.class
            );
            jobStore.upsert(JobDefinition.of(
                    key,
                    new OnDemandSpec(),
                    JobOptions.defaults().withWindow("closed"),
                    Misfire.IGNORE,
                    false
            ));
            recordAndOffer(TestIds.value("closed-page-" + i), key, "input", NOW.minusSeconds(1), 0);
        }
        jobStore.upsert(JobDefinition.of(
                "zzz-admissible", new OnDemandSpec(),
                JobOptions.defaults(), Misfire.IGNORE, false
        ));
        CountDownLatch ran = new CountDownLatch(1);
        handlerRegistry.register(JobKey.of("zzz-admissible"), (payload, ctx) -> ran.countDown(), Object.class);
        recordAndOffer(TestIds.value("last-page-open"), "zzz-admissible", "input", NOW, 0);
        JobStore bounded = mock(JobStore.class, delegatesTo(jobStore));
        doThrow(new AssertionError("the coordinator must not scan all definitions")).when(bounded).findAll();
        doThrow(new AssertionError("policies must be loaded in bulk")).when(bounded).find(any());
        ExecutionWindowRegistry windows = new ExecutionWindowRegistry(
                List.of(new ExecutionWindow("closed", List.of(_ -> true))));
        Engine engine = assembleEngine(
                bounded,
                workQueue,
                leaseStore,
                historyStore,
                nodeStore,
                windows,
                List.of(),
                defaultRunnerRegistry(),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        1,
                        Integer.MAX_VALUE,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );
        engine.start();
        try {
            assertThat(ran.await(10, TimeUnit.SECONDS)).as(
                    "the third page progresses beyond 257 earlier closed jobs on the same shard").isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(readyCount()).isEqualTo(closedJobs);
        assertThat(rawJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(last_attempt_number), 0) FROM mohs_execution WHERE job_key LIKE 'closed-%'",
                Integer.class
        )).isZero();
        assertThat(leaseCount()).isZero();
    }

    /**
     * The admission race resolved post-claim: a partial cap (headroom 1, the round brought 2) admits one
     * and returns the other to the queue with the SAME attempt and no synthetic attempt — an admission
     * loss never consumes budget.
     *
     * <p>While the live ownership saturates the cap, the returned one waits in the queue (the guard makes
     * it inadmissible on later rounds); once the cap frees up, it runs normally.
     */
    @Test
    void admissionCapOverflowRequeuesTheLoserWithoutBurningBudget() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "single-file",
                new OnDemandSpec(),
                JobOptions.defaults().withMaxConcurrentExecutions(1),
                Misfire.IGNORE,
                false
        ));
        recordAndOffer("01991337-0000-7000-8000-00000000001c", "single-file", "hello", NOW.minusSeconds(2));
        recordAndOffer("01991337-0000-7000-8000-00000000001e", "single-file", "hello", NOW.minusSeconds(1));
        CountDownLatch handlerStarted = new CountDownLatch(1);
        CountDownLatch releaseHandlers = new CountDownLatch(1);
        CountDownLatch bothSucceeded = new CountDownLatch(2);
        handlerRegistry.register(
                JobKey.of("single-file"), (payload, ctx) -> {
                    handlerStarted.countDown();
                    releaseHandlers.await(10, TimeUnit.SECONDS);
                }, Object.class
        );
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                bothSucceeded.countDown();
            }
        };
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(2));
        Engine engine = newEngine(counting, List.of(listener));

        engine.start();
        try {
            assertThat(handlerStarted.await(5, TimeUnit.SECONDS)).isTrue();
            counting.resetLatch(new CountDownLatch(3));
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();

            // one running, one back in the queue — the attempt intact, no attempt recorded
            assertThat(leaseCount()).isEqualTo(1);
            assertThat(readyCount()).isEqualTo(1);
            assertThat(rawJdbcTemplate.queryForObject(
                    "SELECT attempt FROM mohs_work WHERE work_state = 'READY'",
                    Integer.class
            )).isEqualTo(1);
            assertThat(rawJdbcTemplate.queryForObject(
                    "SELECT COALESCE(SUM(last_attempt_number), 0) FROM mohs_execution",
                    Integer.class
            )).isZero();

            releaseHandlers.countDown();
            assertThat(bothSucceeded.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseHandlers.countDown();
            engine.stop(Duration.ofSeconds(5));
        }
        // Each ran exactly once — the admission loss did not become an attempt
        assertThat(rawJdbcTemplate.queryForList(
                "SELECT last_attempt_number FROM mohs_execution WHERE last_attempt_number > 0",
                Integer.class
        )).containsExactly(1, 1);
    }

    /**
     * The failure path of the failure path, end to end: a FAILED execution with attempts 1 and 2 already
     * recorded is manually rearmed ({@code WorkQueue.rearmForManualRetry}: the advisory returns to
     * PENDING and the queue gains the attempt-3 entry, COUNT(attempts)+1), the claim takes it, attempt 3
     * is written WITHOUT a primary-key collision and, with the budget already exhausted, the new failure
     * ends as a terminal FAILED — a manual retry buys exactly one attempt, never a loop.
     */
    @Test
    void aManuallyRearmedExecutionRunsOnceMoreAndFailsTerminally() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        rawJdbcTemplate.update(
                "DELETE FROM mohs_work WHERE work_state = 'READY' AND  execution_id = '01991337-0000-7000-8000-00000000001c'");
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    throw new RuntimeException("still broken");
                }, Object.class
        );
        rawJdbcTemplate.update(
                "UPDATE mohs_execution SET state = 'FAILED' WHERE execution_id = '01991337-0000-7000-8000-00000000001c'");
        for (int number = 1; number <= 2; number++) {
            rawJdbcTemplate.update(
                    "UPDATE mohs_execution SET last_attempt_number = ?, last_attempt_node_id = '01991337-0000-7000-8000-000000000065', last_attempt_started_at = ?, last_attempt_finished_at = ?, last_attempt_outcome = 'FAILED', last_attempt_error_type = 'java.lang.RuntimeException', last_attempt_error = 'boom' WHERE execution_id = ?",
                    number,
                    JdbcTimestamps.toUtcLocalDateTime(NOW),
                    JdbcTimestamps.toUtcLocalDateTime(NOW),
                    "01991337-0000-7000-8000-00000000001c"
            );
        }
        CountDownLatch failedTerminally = new CountDownLatch(1);
        ExecutionListener listener = event -> {
            if (event instanceof Failed failed && failed.attemptsExhausted()) {
                failedTerminally.countDown();
            }
        };
        assertThat(workQueue.rearmForManualRetry(ExecutionId.of("01991337-0000-7000-8000-00000000001c"), NOW)).isTrue();
        Engine engine = newEngine(nodeStore, List.of(listener));

        engine.start();
        try {
            assertThat(failedTerminally.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.FAILED);
        Integer attempts = rawJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(last_attempt_number), 0) FROM mohs_execution WHERE execution_id = '01991337-0000-7000-8000-00000000001c'",
                Integer.class
        );
        assertThat(attempts).isEqualTo(3);
    }

    /**
     * A graceful shutdown writes the last heartbeat as STOPPED — without it, a clean stop and a crash were
     * indistinguishable in the database (a row RUNNING forever).
     *
     * <p>The poll is deliberately unreachable: the first tick runs immediately and is the ONLY one —
     * deterministic against the accepted, documented race of a tick in flight committing after the final
     * write.
     */
    @Test
    void stopWritesAFinalStoppedHeartbeat() throws Exception {
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(1));
        Engine engine = newEngine(
                counting, List.of(), defaultRunnerRegistry(),
                new EngineSettings(
                        Duration.ofMinutes(5),
                        Duration.ofMinutes(5),
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );
        engine.start();
        assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();

        engine.stop(Duration.ofSeconds(5));

        assertThat(nodeStore.findAll()).singleElement()
                .extracting(StoredNode::state).isEqualTo(EngineState.STOPPED);
    }

    /**
     * The final heartbeat is best-effort — a database down during shutdown becomes a WARN, never a failed stop.
     */
    @Test
    void stopCompletesEvenWhenTheFinalHeartbeatWriteFails() throws Exception {
        NodeStore blinkingStore = mock(NodeStore.class, delegatesTo(nodeStore));
        // The purge is the tick's LAST NodeStore call — waiting for it guarantees the tick's thread no
        // longer touches the mock during the stubbing below (Mockito detects the interleaving as
        // UnfinishedStubbing)
        CountDownLatch tickDone = new CountDownLatch(1);
        NodeStore tickCompletionProbe = new NodeStore() {
            @Override
            public StoredNode register(String nodeId,
                    EngineState state,
                    Duration ttl,
                    ExecutableCatalog catalog) {
                var result = blinkingStore.register(nodeId, state, ttl, catalog);
                return result;
            }

            @Override
            public Optional<StoredNode> renew(String nodeId, EngineState state, Duration ttl) {
                var result = blinkingStore.renew(nodeId, state, ttl);
                return result;
            }

            @Override
            public boolean revokeExpired(String nodeId) {
                return blinkingStore.revokeExpired(nodeId);
            }

            @Override
            public void stop(String nodeId) {
                blinkingStore.stop(nodeId);
            }

            @Override
            public List<StoredNode> findAll() {
                return blinkingStore.findAll();
            }

            @Override
            public int deleteHeartbeatsBefore(Instant cutoff) {
                int purged = blinkingStore.deleteHeartbeatsBefore(cutoff);
                tickDone.countDown();
                return purged;
            }
        };
        Engine engine = newEngine(
                tickCompletionProbe, List.of(), defaultRunnerRegistry(),
                new EngineSettings(
                        Duration.ofMinutes(5),
                        Duration.ofMinutes(5),
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );
        engine.start();
        assertThat(tickDone.await(5, TimeUnit.SECONDS)).isTrue();
        doThrow(new DataAccessResourceFailureException("database down during shutdown"))
                .when(blinkingStore).stop(any());

        engine.stop(Duration.ofSeconds(5));

        assertThat(engine.state()).isEqualTo(EngineState.STOPPED);
    }

    /**
     * A heartbeat older than 10x lease-ttl is purged as a passenger on the tick — each boot generates a new node_id, and without the purge every dead instance left an orphan row forever.
     */
    @Test
    void tickPurgesNodeRowsWithStaleHeartbeats() throws Exception {
        Instant staleAt = NOW.minus(LEASE_TTL.multipliedBy(10)).minusSeconds(1);
        nodeStore.register(
                "01991337-0001-7000-8000-000000000092",
                EngineState.RUNNING,
                Duration.between(staleAt, staleAt.plus(LEASE_TTL)),
                handlerRegistry.freeze()
        );
        nodeStore.register(
                "01991337-0001-7000-8000-000000000093",
                EngineState.RUNNING,
                Duration.between(NOW.minusSeconds(1), NOW.minusSeconds(1).plus(LEASE_TTL)),
                handlerRegistry.freeze()
        );
        nodeStore.stop("01991337-0001-7000-8000-000000000092");
        rawJdbcTemplate.update(
                "UPDATE mohs_nodes SET last_heartbeat_at = ? WHERE node_id = '01991337-0001-7000-8000-000000000092'",
                JdbcTimestamps.toUtcLocalDateTime(staleAt)
        );
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(2));
        Engine engine = newEngine(counting, List.of());

        engine.start();
        try {
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(nodeStore.findAll()).extracting(StoredNode::nodeId)
                    .doesNotContain("01991337-0001-7000-8000-000000000092")
                    .contains("01991337-0001-7000-8000-000000000093");
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
    }

    /**
     * With {@code claimRounds > 1}, ONE tick chains claims while the batch keeps coming back full —
     * bounded by the number of rounds and by the dispatch headroom, which shrinks with each round.
     *
     * <p>The tick/claim trail recorded by the wrappers proves the shape from the inside: [2,2] on the
     * saturating tick, [2] when only enough headroom for one round remains, [] with the node full.
     */
    @Test
    void aFullBatchChainsAnotherClaimRoundWithinTheSameTick() throws Exception {
        for (int i = 1; i <= 6; i++) {
            seedEnqueuedExecution(TestIds.value("exec-" + i), "welcome-email", "hello");
        }
        CountDownLatch releaseHandlers = new CountDownLatch(1);
        CountDownLatch allSucceeded = new CountDownLatch(6);
        handlerRegistry.register(
                JobKey.of("welcome-email"),
                (payload, ctx) -> releaseHandlers.await(10, TimeUnit.SECONDS),
                Object.class
        );
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                allSucceeded.countDown();
            }
        };
        List<String> trace = Collections.synchronizedList(new ArrayList<>());
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(4));
        Engine engine = newEngineWithTickTrace(
                trace, counting, List.of(listener),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        2,
                        6,
                        2,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
            List<List<Integer>> ticks = claimsPerTick(trace);

            assertThat(ticks.get(0)).containsExactly(
                    2,
                    2
            ); // rounds chained within the same tick, ceiling claimRounds=2
            assertThat(ticks.get(1)).containsExactly(2);    // the dispatch headroom (6-4) bounds the single round
            assertThat(ticks.get(2)).isEmpty();             // a full node: a tick with no claim
            assertThat(emptyGateProbesInTick(trace, 1)).as("a full round retains the direct claim path").isZero();
            assertThat(emptyGateProbesInTick(trace, 2)).as("saturation is not an underfilled pass").isZero();

            releaseHandlers.countDown();
            assertThat(allSucceeded.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseHandlers.countDown();
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(terminalCount(ExecutionState.SUCCEEDED)).isEqualTo(6);
    }

    /**
     * A batch that comes back smaller than requested ends the rounds — the next round would be a SELECT over an already drained queue.
     */
    @Test
    void aShortBatchEndsTheClaimRoundsEarly() throws Exception {
        for (int i = 1; i <= 3; i++) {
            seedEnqueuedExecution(TestIds.value("exec-" + i), "welcome-email", "hello");
        }
        CountDownLatch releaseHandlers = new CountDownLatch(1);
        CountDownLatch allSucceeded = new CountDownLatch(3);
        handlerRegistry.register(
                JobKey.of("welcome-email"),
                (payload, ctx) -> releaseHandlers.await(10, TimeUnit.SECONDS),
                Object.class
        );
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                allSucceeded.countDown();
            }
        };
        List<String> trace = Collections.synchronizedList(new ArrayList<>());
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(2));
        Engine engine = newEngineWithTickTrace(
                trace, counting, List.of(listener),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        2,
                        10,
                        3,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
            List<List<Integer>> ticks = claimsPerTick(trace);

            assertThat(ticks.get(0)).containsExactly(2, 1); // the 3rd round does not happen despite claimRounds=3
            // Raw saving: lap 1 stops at the 1st probe (a full budget), lap 2 goes all the way round (64)
            // and does not fill up, so there is NO lap 3 — one extra lap of empty probes would exceed this
            // ceiling
            assertThat(rawClaimStatementsInTick(trace, 0)).isLessThanOrEqualTo(1 + Shards.SHARD_COUNT);

            releaseHandlers.countDown();
            assertThat(allSucceeded.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseHandlers.countDown();
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(terminalCount(ExecutionState.SUCCEEDED)).isEqualTo(3);
    }

    /**
     * A nonempty pass below the batch limit needs one fresh existence check, not another 64 reads.
     */
    @Test
    void anUnderfilledNonemptyLapProbesBeforeScanningAgain() throws Exception {
        assertUnderfilledLapFollowup(false, false);
    }

    /**
     * Fresh work arriving after that pass must still be claimed on the tick that observes it.
     */
    @Test
    void workAfterAnUnderfilledLapRunsOnTheProbeTick() throws Exception {
        assertUnderfilledLapFollowup(true, false);
    }

    /**
     * The optimization must retain the existing fallback when its advisory probe fails.
     */
    @Test
    void aFailedProbeAfterAnUnderfilledLapStillClaimsOnTheSameTick() throws Exception {
        assertUnderfilledLapFollowup(true, true);
    }

    private void assertUnderfilledLapFollowup(boolean offerMore, boolean failProbe) throws Exception {
        seedEnqueuedExecution(TestIds.value("underfilled-first"), "welcome-email", "first");
        CountDownLatch releaseHandlers = new CountDownLatch(1);
        CountDownLatch succeeded = new CountDownLatch(offerMore ? 2 : 1);
        handlerRegistry.register(
                JobKey.of("welcome-email"),
                (_, _) -> releaseHandlers.await(10, TimeUnit.SECONDS), Object.class
        );
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                succeeded.countDown();
            }
        };
        List<String> trace = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean firstProbe = new AtomicBoolean(true);
        WorkQueue source = mock(WorkQueue.class, delegatesTo(workQueue));
        doAnswer(invocation -> {
            if (firstProbe.getAndSet(false)) {
                if (offerMore) {
                    seedEnqueuedExecution(TestIds.value("underfilled-next"), "welcome-email", "next");
                }
                if (failProbe) {
                    trace.add("probe:failed");
                    throw new DataAccessResourceFailureException("injected existence probe failure");
                }
            }
            return workQueue.hasVisibleWork(invocation.getArgument(0), invocation.getArgument(1));
        }).when(source).hasVisibleWork(any(), any());
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(4));
        Engine engine = newEngineWithTickTrace(
                trace, counting, List.of(listener),
                new EngineSettings(
                        POLL_INTERVAL, POLL_INTERVAL, BATCH_SIZE, Integer.MAX_VALUE, 1,
                        LEASE_TTL, null, EngineSettings.DEFAULT_MISFIRE_THRESHOLD, Duration.ZERO, Duration.ZERO
                ), source
        );
        engine.start();
        try {
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(claimsPerTick(trace).getFirst()).containsExactly(1);
            assertThat(entriesInTick(trace, 0, "page:")).isEqualTo(Shards.SHARD_COUNT);
            assertThat(emptyGateProbesInTick(trace, 1)).as("first tick after a complete underfilled pass").isEqualTo(1);
            if (offerMore) {
                assertThat(claimsPerTick(trace).get(1)).as("fresh work runs without another tick").containsExactly(1);
                assertThat(entriesInTick(trace, 1, "page:")).isEqualTo(Shards.SHARD_COUNT);
            } else {
                assertThat(entriesInTick(trace, 1, "page:")).as("no redundant empty shard pass").isZero();
            }
            releaseHandlers.countDown();
            assertThat(succeeded.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseHandlers.countDown();
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(terminalCount(ExecutionState.SUCCEEDED)).isEqualTo(offerMore ? 2 : 1);
        assertThat(readyCount()).isZero();
        assertThat(leaseCount()).isZero();
    }

    /**
     * The 64-probe lap was measured at 96% of an IDLE node's query cost. While the previous round came back
     * empty, the tick asks ONCE whether there is visible work in its own shards — contention is a
     * phenomenon of load, and there is nothing to spread when the answer is "nothing". The first tick does
     * not know that yet and does the whole lap.
     */
    @Test
    void anIdleTickProbesOnceInsteadOfLappingEveryShard() throws Exception {
        List<String> trace = Collections.synchronizedList(new ArrayList<>());
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(3));
        Engine engine = newEngineWithTickTrace(
                trace, counting, List.of(),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }

        assertThat(rawClaimStatementsInTick(trace, 0)).isZero();
        assertThat(trace.stream().filter(item -> item.equals("page:0")).count()).isEqualTo(Shards.SHARD_COUNT);
        assertThat(emptyGateProbesInTick(trace, 0)).isZero();
        assertThat(rawClaimStatementsInTick(trace, 1)).isZero();
        assertThat(emptyGateProbesInTick(trace, 1)).isEqualTo(1);
    }

    /**
     * The idle gate is a saving, never a correctness filter: a probe that finds work returns the SAME tick
     * to the lap — an enqueue does not pay one extra poll for having arrived at a parked engine.
     */
    @Test
    void workOfferedWhileIdleRunsWithoutAnExtraTick() throws Exception {
        CountDownLatch succeeded = new CountDownLatch(1);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                succeeded.countDown();
            }
        };
        List<String> trace = Collections.synchronizedList(new ArrayList<>());
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(3));
        Engine engine = newEngineWithTickTrace(
                trace, counting, List.of(listener),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        jobStore.upsert(JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        ));
        engine.start();
        try {
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
            seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
            assertThat(succeeded.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(terminalCount(ExecutionState.SUCCEEDED)).isEqualTo(1);
        // The latch alone would pass even with a tick's delay (this fixture's poll is 20ms): what proves
        // the guarantee is the lap being in the SAME tick
        assertThat(rawClaimStatementsInTick(trace, tickThatProbedTrue(trace)))
                .as("the probe that found work returns the same tick to the lap").isPositive();
    }

    /**
     * The index of the tick in which the idle gate probed and FOUND work — the tick that must contain the lap.
     */
    private static int tickThatProbedTrue(List<String> trace) {
        List<String> snapshot;
        synchronized (trace) {
            snapshot = List.copyOf(trace);
        }
        int tick = -1;
        for (String entry : snapshot) {
            if (entry.equals("tick")) {
                tick++;
            } else if (entry.equals("probe:true")) {
                return tick;
            }
        }
        throw new AssertionError("the idle gate never probed true — trace: " + snapshot);
    }

    /**
     * The phase's number-one risk: the backoff at its ceiling must NOT space the heartbeat beyond
     * {@code node-lease-ttl/3} — the heartbeat goes out once per tick, so the loop's sleep is bounded by
     * the liveness promise's cadence; otherwise a merely IDLE node would be declared dead by its peers'
     * reaper and have future work claimed for nothing.
     *
     * <p>An absurd ceiling (1h) on purpose: without the cap, the second heartbeat would only come in about
     * an hour and the await would time out.
     */
    @Test
    void idleBackoffNeverStretchesTheHeartbeatPastAThirdOfTheNodeLease() throws Exception {
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(4));
        Engine engine = newEngine(
                counting, List.of(), defaultRunnerRegistry(),
                new EngineSettings(
                        Duration.ofMillis(20),
                        Duration.ofHours(1),
                        BATCH_SIZE,
                        10,
                        1,
                        Duration.ofMillis(300),
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            // 4 heartbeats at 100ms or less (300ms/3) fit comfortably; at a 1h ceiling, never
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
    }

    /**
     * An empty tick doubles the interval up to the ceiling — an idle engine polls less and less, and returns to the floor when there is work (covered by the claim tests, which run at the floor).
     */
    @Test
    void emptyTicksBackOffTheLoopTowardsTheCeiling() throws Exception {
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(3));
        Engine engine = newEngine(
                counting, List.of(), defaultRunnerRegistry(),
                new EngineSettings(
                        Duration.ofMillis(20),
                        Duration.ofSeconds(1),
                        BATCH_SIZE,
                        10,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
            // After 3 empty ticks the interval has already doubled to 160ms or more: 9 more ticks in 500ms
            // are IMPOSSIBLE with backoff (at most 4 fit) — and trivial at the fixed 20ms cadence a
            // regression would restore (25 would fit)
            CountDownLatch nineMore = new CountDownLatch(9);
            counting.resetLatch(nineMore);
            engine.signalWorkScheduled(); // one empty wake must not disable subsequent idle backoff
            assertThat(nineMore.await(500, TimeUnit.MILLISECONDS)).isFalse();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
    }

    /**
     * The local wake-up tier: an already-due local enqueue wakes the loop immediately — dispatch latency does not wait for the poll interval.
     */
    @Test
    void aDueLocalEnqueueWakesTheLoopWithoutWaitingThePoll() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        ));
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );
        CountDownLatch succeeded = new CountDownLatch(1);
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                succeeded.countDown();
            }
        };
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(1));
        // A 2s floor: without the wake, the next claim would only come 2s after the first empty tick — the
        // 1s await below is impossible without the local tier
        Engine engine = newEngine(
                counting, List.of(listener), defaultRunnerRegistry(),
                new EngineSettings(
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(2),
                        BATCH_SIZE,
                        10,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue(); // the first (empty) tick has already passed
            recordAndOffer("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello", NOW.minusSeconds(1));
            engine.signalWorkScheduled(); // what the enqueue unit calls once the row is durable
            assertThat(succeeded.await(1, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
    }

    @Test
    void anEmptyAwakenedTickRetriesAtTheFloorWithoutExecutingBeforeEligibility() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "welcome-email", new OnDemandSpec(),
                JobOptions.defaults(), Misfire.IGNORE, false
        ));
        Instant eligible = NOW.plusNanos(1000);
        clock.setTo(NOW.plusNanos(400));
        List<Instant> starts = new CopyOnWriteArrayList<>();
        handlerRegistry.register(JobKey.of("welcome-email"), (_, _) -> starts.add(clock.instant()), Object.class);
        CountDownLatch backedOff = new CountDownLatch(1);
        CountDownLatch releaseTick = new CountDownLatch(1);
        CountDownLatch awakened = new CountDownLatch(1);
        CountDownLatch followUp = new CountDownLatch(1);
        CountDownLatch succeeded = new CountDownLatch(1);
        AtomicInteger renewals = new AtomicInteger();
        NodeStore controlled = mock(NodeStore.class, delegatesTo(nodeStore));
        doAnswer(call -> {
            int renewal = renewals.incrementAndGet();
            if (renewal == 5) { // sixth empty tick: the next wait would be 1.28 s
                backedOff.countDown();
                if (!releaseTick.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("tick not released");
                }
            } else if (renewal == 6) {
                awakened.countDown(); // this entire tick still observes a future queue entry
            } else if (renewal == 7) {
                clock.setTo(eligible);
                followUp.countDown();
            }
            return nodeStore.renew(call.getArgument(0), call.getArgument(1), call.getArgument(2));
        }).when(controlled).renew(any(), any(), any());
        Engine engine = newEngine(
                controlled, List.of(event -> {
                    if (event instanceof Succeeded) {
                        succeeded.countDown();
                    }
                }), defaultRunnerRegistry(), new EngineSettings(
                        POLL_INTERVAL, Duration.ofSeconds(2), BATCH_SIZE,
                        10, 1, LEASE_TTL, null, EngineSettings.DEFAULT_MISFIRE_THRESHOLD, Duration.ZERO, Duration.ZERO
                )
        );
        engine.start();
        try {
            assertThat(backedOff.await(5, TimeUnit.SECONDS)).isTrue();
            recordAndOffer("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello", eligible);
            engine.signalWorkScheduled(); // deliberately before await: the flag must preserve it
            releaseTick.countDown();
            assertThat(awakened.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(followUp.await(1, TimeUnit.SECONDS)).as("empty wake must not resume the 2 s backoff").isTrue();
            assertThat(succeeded.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(starts).containsExactly(eligible);
        } finally {
            releaseTick.countDown();
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(engine.state()).isEqualTo(EngineState.STOPPED);
    }

    /**
     * With a live RUNNING peer, the partition derived from the ordered node ids gives each node half the
     * shards — this node does NOT claim from the peer's shards, even with the execution due and plenty of
     * headroom. "ffffffff-ffff-7fff-bfff-fffffffffff0" sorts after this engine's UUID node_id, so this node is index 0 and owns the
     * EVEN shards.
     */
    @Test
    void shardOwnershipLeavesThePeersShardsUnclaimed() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        ));
        recordAndOffer("01991337-0000-7000-8000-00000000003a", "welcome-email", "hello", NOW.minusSeconds(1), 0);
        recordAndOffer("01991337-0000-7000-8000-000000000045", "welcome-email", "hello", NOW.minusSeconds(1), 1);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );
        CountDownLatch succeeded = new CountDownLatch(1);
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                succeeded.countDown();
            }
        };
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(1));
        nodeStore.register(
                "ffffffff-ffff-7fff-bfff-fffffffffff0",
                EngineState.RUNNING,
                Duration.between(NOW, NOW.plusSeconds(3600)),
                handlerRegistry.freeze()
        );
        Engine engine = newEngine(counting, List.of(listener));

        engine.start();
        try {
            assertThat(succeeded.await(5, TimeUnit.SECONDS)).isTrue();
            // Two more complete ticks AFTER the success: the chance the node would have had to claim the
            // other's shard, if it were going to
            CountDownLatch twoMoreTicks = new CountDownLatch(2);
            counting.resetLatch(twoMoreTicks);
            assertThat(twoMoreTicks.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(stateOf("01991337-0000-7000-8000-00000000003a")).isEqualTo(ExecutionState.SUCCEEDED);
            assertThat(stateOf("01991337-0000-7000-8000-000000000045")).isEqualTo(ExecutionState.ENQUEUED);
            assertThat(readyCount()).isEqualTo(1);
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
    }

    /**
     * A non-RUNNING peer (DRAINING/PAUSED) does not claim — keeping it in the assignment would leave 1/n of the queue stalled; with both excluded, their shards come back here and the execution runs.
     */
    @Test
    void aNonRunningPeerIsExcludedFromShardAssignment() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        ));
        recordAndOffer("01991337-0000-7000-8000-00000000002e", "welcome-email", "hello", NOW.minusSeconds(1), 0);
        recordAndOffer("01991337-0000-7000-8000-000000000040", "welcome-email", "hello", NOW.minusSeconds(1), 1);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );
        CountDownLatch bothSucceeded = new CountDownLatch(2);
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                bothSucceeded.countDown();
            }
        };
        nodeStore.register(
                "ffffffff-ffff-7fff-bfff-fffffffffff0",
                EngineState.DRAINING,
                Duration.between(NOW, NOW.plusSeconds(3600)),
                handlerRegistry.freeze()
        );
        nodeStore.register(
                "ffffffff-ffff-7fff-bfff-fffffffffff1",
                EngineState.PAUSED,
                Duration.between(NOW, NOW.plusSeconds(3600)),
                handlerRegistry.freeze()
        );
        Engine engine = newEngine(nodeStore, List.of(listener));

        engine.start();
        try {
            assertThat(bothSucceeded.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(terminalCount(ExecutionState.SUCCEEDED)).isEqualTo(2);
    }

    /**
     * Lost ownership (an external reclaim) has no active detection — the zombie finishes on its own and its
     * late result is discarded by the {@code (node_id, claim_token, attempt_number)} fence: the lease now belongs to the new
     * incarnation, and the zombie's completion neither deletes somebody else's ownership, nor writes an
     * attempt, nor touches the advisory. Without the fence, the zombie's completion would kill the healthy
     * new incarnation.
     */
    @Test
    void aZombieResultAfterAnExternalReclaimIsDiscardedByTheFencedCompletion() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        CountDownLatch handlerStarted = new CountDownLatch(1);
        CountDownLatch releaseHandler = new CountDownLatch(1);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    handlerStarted.countDown();
                    releaseHandler.await(10, TimeUnit.SECONDS);
                }, Object.class
        );
        Engine engine = newEngine(nodeStore, List.of());

        engine.start();
        try {
            assertThat(handlerStarted.await(5, TimeUnit.SECONDS)).isTrue();
            // A simulated external re-claim: another LIVE node (otherwise this engine's reaper would declare
            // it dead and reclaim mid-test) is already re-executing the same row — the ownership belongs to
            // another incarnation
            nodeStore.register(
                    "01991337-0001-7000-8000-000000000096",
                    EngineState.RUNNING,
                    Duration.between(NOW, NOW.plusSeconds(3600)),
                    handlerRegistry.freeze()
            );
            rawJdbcTemplate.update(
                    "UPDATE mohs_work SET node_id = '01991337-0001-7000-8000-000000000096', claim_token = '01991337-0001-7000-8000-000000000097' WHERE execution_id = '01991337-0000-7000-8000-00000000001c'");
        } finally {
            releaseHandler.countDown();
            engine.stop(Duration.ofSeconds(5)); // drains the handler — the late completion runs and loses the FENCE
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.RUNNING);
        assertThat(rawJdbcTemplate.queryForObject(
                "SELECT node_id FROM mohs_work WHERE work_state = 'LEASED' AND  execution_id = '01991337-0000-7000-8000-00000000001c'",
                String.class
        )).isEqualTo("01991337-0001-7000-8000-000000000096");
        assertThat(rawJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(last_attempt_number), 0) FROM mohs_execution WHERE execution_id = '01991337-0000-7000-8000-00000000001c'",
                Integer.class
        )).isZero();
    }

    /**
     * End to end: the job's timeout fires as a passenger on the tick, interrupts the blocked handler, and
     * the outcome is passive — following the budget when the handler responds (here retries=0, so FAILED
     * with a timeout cause).
     */
    @Test
    void jobTimeoutInterruptsTheHandlerAndTheOutcomeFollowsTheRetryBudget() throws Exception {
        // retries(0) declared: it is what makes the timeout the OUTCOME rather than one more attempt — the
        // test measures the outcome with the budget exhausted
        jobStore.upsert(JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withTimeout(Duration.ofMillis(50)).withRetries(0),
                Misfire.IGNORE,
                false
        ));
        recordAndOffer("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello", NOW.minusSeconds(1));
        CountDownLatch handlerStarted = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    handlerStarted.countDown();
                    try {
                        never.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        interrupted.set(true);
                        throw e;
                    }
                }, Object.class
        );
        CountDownLatch failedPublished = new CountDownLatch(1);
        AtomicReference<Failed> failed = new AtomicReference<>();
        ExecutionListener listener = event -> {
            if (event instanceof Failed f) {
                failed.set(f);
                failedPublished.countDown();
            }
        };
        Engine engine = newEngine(nodeStore, List.of(listener));

        engine.start();
        try {
            assertThat(handlerStarted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(failedPublished.await(
                    5,
                    TimeUnit.SECONDS
            )).as("timeout interrupts and the attempt fails").isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(interrupted).isTrue();
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.FAILED);
        assertThat(failed.get().error().getMessage()).contains("exceeded job timeout");
    }

    /**
     * An expired grace escalates through the cancellation machinery — flag plus interrupt; the attempt fails
     * with a NodeShutdown cause and follows the normal retry (here retries=0, so FAILED). During the grace
     * none of this happens: a drain is not a cancel.
     */
    @Test
    void drainGraceOverflowInterruptsTheHandlerAndFencesItsLateCompletion() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        CountDownLatch handlerStarted = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch releaseLateResult = new CountDownLatch(1);
        CountDownLatch handlerExited = new CountDownLatch(1);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    handlerStarted.countDown();
                    try {
                        new CountDownLatch(1).await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        interrupted.countDown();
                        // stop may interrupt twice, once in drain and once after joining the loop.
                        // Keep this result late until the test has observed the revoked node session.
                        long releaseDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                        while (releaseLateResult.getCount() != 0) {
                            long remaining = releaseDeadline - System.nanoTime();
                            if (remaining <= 0) {
                                throw new AssertionError("test did not release the late handler result");
                            }
                            try {
                                releaseLateResult.await(remaining, TimeUnit.NANOSECONDS);
                            } catch (InterruptedException repeatedShutdownSignal) {
                                // This fixture deliberately withholds completion across repeated signals.
                            }
                        }
                        throw e;
                    } finally {
                        handlerExited.countDown();
                    }
                }, Object.class
        );
        Engine engine = newEngine(nodeStore, List.of());
        engine.start();
        try {
            assertThat(handlerStarted.await(5, TimeUnit.SECONDS)).isTrue();
            engine.stop(Duration.ofMillis(50));
            assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(nodeStore.findAll()).filteredOn(n -> n.nodeId().equals(engine.nodeId()))
                    .singleElement().satisfies(n -> assertThat(n.revoked()).isTrue());
            assertThat(handlerExited.getCount()).as("completion stays blocked until after revocation").isEqualTo(1);
            releaseLateResult.countDown();
            assertThat(handlerExited.await(5, TimeUnit.SECONDS)).isTrue();
            var lease = leaseStore.findOrphaned(10).getFirst();
            assertThat(lease.executionId()).isEqualTo(ExecutionId.of("01991337-0000-7000-8000-00000000001c"));
            assertThat(leaseStore.reclaim(List.of(new LeaseStore.CompletionResult(
                    lease.executionId(), lease.jobKey(),
                    lease.nodeId(), lease.claimToken(), lease.attemptNumber(), NOW, NOW, ExecutionState.FAILED,
                    "NodeShutdown", "node shutdown", null
            ))).get(lease.executionId()).owned()).isTrue();
            assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.FAILED);
        } finally {
            releaseLateResult.countDown();
            if (engine.state() != EngineState.STOPPED) {
                engine.stop(Duration.ofSeconds(5));
            }
        }
    }

    /**
     * End to end: a manual cancel recorded in the database (what {@code POST /executions/{id}/cancel} does
     * from another process — the flag now living on the OWNERSHIP, {@code mohs_lease.cancel_requested}) is
     * observed by the tick within one poll interval — a pure flag, with no interrupt (cancellation is
     * cooperative by contract); the handler observes it through JobContext, exits, and the outcome is
     * CANCELLED with a Cancelled event.
     */
    @Test
    void manualCancelRequestedInTheDatabaseCancelsTheRunningExecution() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        CountDownLatch handlerStarted = new CountDownLatch(1);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    handlerStarted.countDown();
                    while (!ctx.cancellationRequested()) {
                        Thread.onSpinWait();
                    }
                    throw new IllegalStateException("stopping: cancellation observed");
                }, Object.class
        );
        CountDownLatch cancelledPublished = new CountDownLatch(1);
        ExecutionListener listener = event -> {
            if (event instanceof Cancelled) {
                cancelledPublished.countDown();
            }
        };
        Engine engine = newEngine(nodeStore, List.of(listener));

        engine.start();
        try {
            assertThat(handlerStarted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(workQueue.cancel(ExecutionId.of("01991337-0000-7000-8000-00000000001c"), NOW)).isTrue();
            assertThat(cancelledPublished.await(
                    5,
                    TimeUnit.SECONDS
            )).as("tick observes the flag and the handler exits").isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.CANCELLED);
    }

    /**
     * The successor to the per-execution expiry the split retired: a lease belonging to THIS node with no
     * in-memory incarnation (work lost between claim and dispatch — a failed payload query, a rejecting
     * executor) would be invisible to the reaper (the node is alive) and to the watchdog (it never entered
     * the map). The reconciliation pass returns it to the queue in two rounds, with the SAME attempt — and
     * it completes without burning budget.
     */
    @Test
    void aStrayLeaseOnAHealthyNodeIsRequeuedAndCompletes() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        rawJdbcTemplate.update(
                "DELETE FROM mohs_work WHERE work_state = 'READY' AND  execution_id = '01991337-0000-7000-8000-00000000001c'");
        CountDownLatch succeeded = new CountDownLatch(1);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                succeeded.countDown();
            }
        };
        Engine engine = newEngine(nodeStore, List.of(listener));
        // the ownership belongs to THIS engine (real nodeId/epoch), but no dispatch knows about it
        rawJdbcTemplate.update(
                """
                        INSERT INTO mohs_work (work_state, execution_id, job_key, node_id, claim_token, attempt, priority, claimed_at, cancel_requested)
                        VALUES ('LEASED', '01991337-0000-7000-8000-00000000001c', 'welcome-email', ?, '01991337-0001-7000-8000-000000000098', 1, 20, ?, FALSE)
                        """, engine.nodeId(), JdbcTimestamps.toUtcLocalDateTime(NOW.minusSeconds(60))
        );

        engine.start();
        try {
            assertThat(succeeded.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
        // It ran ONCE, attempt 1 — the reconciliation returned it, it did not punish it
        assertThat(rawJdbcTemplate.queryForList(
                "SELECT last_attempt_number FROM mohs_execution WHERE last_attempt_number > 0 AND execution_id = '01991337-0000-7000-8000-00000000001c'",
                Integer.class
        ))
                .containsExactly(1);
    }

    /**
     * The grace: a lease with no incarnation but RECENTLY claimed is not a reconcile candidate — at high
     * throughput it is almost always a completion in transit in the batcher, and requeueing it is the bug
     * measured in the bench (phantom requeues, deadlocks with the flush). Only after
     * {@code max(2s, 4xpoll)} plus two rounds does it become a genuine orphan and return to the queue.
     */
    @Test
    void aFreshStrayLeaseWaitsTheClaimedAtGraceBeforeRequeue() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        rawJdbcTemplate.update(
                "DELETE FROM mohs_work WHERE work_state = 'READY' AND  execution_id = '01991337-0000-7000-8000-00000000001c'");
        CountDownLatch succeeded = new CountDownLatch(1);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                succeeded.countDown();
            }
        };
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(3));
        Engine engine = newEngine(counting, List.of(listener));
        // Ownership held by this engine WITHOUT an incarnation, claimed_at = now — inside the grace
        rawJdbcTemplate.update(
                """
                        INSERT INTO mohs_work (work_state, execution_id, job_key, node_id, claim_token, attempt, priority, claimed_at, cancel_requested)
                        VALUES ('LEASED', '01991337-0000-7000-8000-00000000001c', 'welcome-email', ?, '01991337-0001-7000-8000-000000000098', 1, 20, ?, FALSE)
                        """, engine.nodeId(), JdbcTimestamps.toUtcLocalDateTime(NOW)
        );

        engine.start();
        try {
            // Several ticks with the clock stopped: inside the grace, NOTHING is requeued
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(readyCount()).isZero();
            assertThat(leaseCount()).isEqualTo(1);

            // Beyond the grace (2s at the test's poll): two rounds later, requeue, claim, complete
            clock.advance(Duration.ofSeconds(3));
            assertThat(succeeded.await(
                    5,
                    TimeUnit.SECONDS
            )).as("stray requeued after the grace and completed").isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
        assertThat(rawJdbcTemplate.queryForList(
                "SELECT last_attempt_number FROM mohs_execution WHERE last_attempt_number > 0 AND execution_id = '01991337-0000-7000-8000-00000000001c'",
                Integer.class
        ))
                .containsExactly(1);
    }

    /**
     * A mass death one row wider than a reclaim chunk, with retry budget: the sweep needs two transactions to clear it.
     */
    private void seedOrphanedLeasesSpanningTwoReclaimChunks() {
        jobStore.upsert(JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(1),
                Misfire.IGNORE,
                false
        ));
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );
        for (int i = 1; i <= Engine.RECLAIM_CHUNK + 1; i++) {
            seedOrphanedLease(TestIds.value("exec-" + i), "welcome-email", false);
        }
    }

    /**
     * A lease owned by a node ABSENT from mohs_nodes (dead by definition) — the raw material of the reaper tests.
     */
    private void seedOrphanedLease(String id, String jobKey, boolean cancelRequested) {
        if (handlerRegistry.find(JobKey.of(jobKey)).isEmpty()) {
            handlerRegistry.register(
                    JobKey.of(jobKey), (payload, ctx) -> {
                    }, Object.class
            );
        }
        if (nodeStore.findAll().stream().noneMatch(node -> node.nodeId().equals("01991337-0001-7000-8000-000000000092"))) {
            nodeStore.register(
                    "01991337-0001-7000-8000-000000000092",
                    EngineState.RUNNING,
                    LEASE_TTL,
                    handlerRegistry.freeze()
            );
            nodeStore.stop("01991337-0001-7000-8000-000000000092");
        }
        recordAndOffer(id, jobKey, "hello", NOW.minusSeconds(60));
        rawJdbcTemplate.update("DELETE FROM mohs_work WHERE work_state = 'READY' AND  execution_id = ?", id);
        rawJdbcTemplate.update(
                """
                        INSERT INTO mohs_work (work_state, execution_id, job_key, node_id, claim_token, attempt, priority, claimed_at, cancel_requested)
                        VALUES ('LEASED', ?, ?, '01991337-0001-7000-8000-000000000092', '01991337-0001-7000-8000-000000000098', 1, 20, ?, ?)
                        """, id, jobKey, JdbcTimestamps.toUtcLocalDateTime(NOW.minusSeconds(60)), cancelRequested
        );
    }

    /**
     * The reaper's outcome publishes the same events as a dispatch — the node-death alert (Javadoc de Failed) passa a disparar de verdade.
     */
    @Test
    void reclaimOfADeadNodesExecutionPublishesRetryEvents() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(1),
                Misfire.IGNORE,
                false
        ));
        seedOrphanedLease("01991337-0000-7000-8000-00000000001c", "welcome-email", false);
        CountDownLatch retryScheduled = new CountDownLatch(1);
        CountDownLatch attemptFailed = new CountDownLatch(1);
        ExecutionListener listener = event -> {
            if (event instanceof RetryScheduled) {
                retryScheduled.countDown();
            }
            if (event instanceof AttemptFailed) {
                attemptFailed.countDown();
            }
        };
        Engine engine = newEngine(nodeStore, List.of(listener));

        engine.start();
        try {
            assertThat(attemptFailed.await(5, TimeUnit.SECONDS)).as("AttemptFailed published for the reclaim").isTrue();
            assertThat(retryScheduled.await(
                    5,
                    TimeUnit.SECONDS
            )).as("RetryScheduled published for the reclaim").isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        // The final state is not asserted: after the reclaim, the retry may be re-claimed within the same
        // test (the jitter can be about 0) — the contract under test is the events
    }

    /**
     * A mass death is reclaimed in chunks of {@code RECLAIM_CHUNK}, each its own transaction under the
     * tick's deadline: a chunk that fails loses only itself — the chunks after it still run in the same
     * sweep, and what it lost is found again next tick. The sizes the store sees pin the order: the
     * first chunk (50) throws, the second (1) is attempted anyway, the first comes back on the next tick.
     */
    @Test
    void aFailingReclaimChunkDoesNotStopTheChunksAfterIt() {
        seedOrphanedLeasesSpanningTwoReclaimChunks();
        List<Integer> reclaimSizes = Collections.synchronizedList(new ArrayList<>());
        LeaseStore firstChunkFails = mock(LeaseStore.class, delegatesTo(leaseStore));
        doAnswer(invocation -> {
            List<LeaseStore.CompletionResult> results = invocation.getArgument(0);
            reclaimSizes.add(results.size());
            if (reclaimSizes.size() == 1) {
                throw new RuntimeException("simulated deadline on the first chunk");
            }
            return leaseStore.reclaim(results);
        }).when(firstChunkFails).reclaim(any());
        Engine engine = assembleEngine(
                workQueue, firstChunkFails, historyStore, nodeStore, List.of(), defaultRunnerRegistry(),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(rawJdbcTemplate.queryForObject(
                            "SELECT COUNT(*) FROM mohs_work WHERE work_state = 'LEASED' AND  node_id = '01991337-0001-7000-8000-000000000092'",
                            Integer.class
                    )).isZero());
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }

        assertThat(reclaimSizes.subList(0, 2)).as("the second chunk ran in the same sweep the first one failed in")
                .containsExactly(Engine.RECLAIM_CHUNK, 1);
        assertThat(reclaimSizes.get(2)).as("the failed chunk came back on the next tick").isEqualTo(Engine.RECLAIM_CHUNK);
    }

    /**
     * On the crash-recovery path: reclaiming a dead node's execution with a pending cancel publishes Cancelled — neither a retry nor a Failed; the operator's order survives the node's death.
     */
    @Test
    void reclaimOfACancelRequestedExecutionPublishesCancelled() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(1),
                Misfire.IGNORE,
                false
        ));
        seedOrphanedLease("01991337-0000-7000-8000-00000000001c", "welcome-email", true);
        CountDownLatch cancelledPublished = new CountDownLatch(1);
        ExecutionListener listener = event -> {
            if (event instanceof Cancelled) {
                cancelledPublished.countDown();
            }
        };
        Engine engine = newEngine(nodeStore, List.of(listener));

        engine.start();
        try {
            assertThat(cancelledPublished.await(
                    5,
                    TimeUnit.SECONDS
            )).as("Cancelled published for the reclaim").isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.CANCELLED);
    }

    /**
     * A zombie (ownership lost to an external reclaim) stays in the in-flight map until completion — and so
     * the shutdown's escalation still interrupts it (for a job with no timeout, the only chance of stopping
     * it before the JVM dies). Its late result is discarded by the fence, like every zombie's.
     */
    @Test
    void aZombieAfterAnExternalReclaimStillReceivesTheShutdownInterrupt() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        CountDownLatch handlerStarted = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    handlerStarted.countDown();
                    try {
                        never.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        interrupted.countDown();
                        throw e;
                    }
                }, Object.class
        );
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(2));
        Engine engine = newEngine(counting, List.of());

        engine.start();
        try {
            assertThat(handlerStarted.await(5, TimeUnit.SECONDS)).isTrue();
            // An external reclaim: the ownership dropped, but the entry stays in the map until completion
            rawJdbcTemplate.update(
                    "DELETE FROM mohs_work WHERE work_state = 'LEASED' AND  execution_id = '01991337-0000-7000-8000-00000000001c'");
            counting.resetLatch(new CountDownLatch(2));
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofMillis(50));
        }

        assertThat(interrupted.await(5, TimeUnit.SECONDS)).as("escalation still reaches the dropped zombie").isTrue();
    }

    /**
     * A drain is not a cancel: in-flight work keeps executing in PAUSED — the NODE's liveness promise has to follow the WORK, not the control loop's mode; without this, a pause or drain longer than the node's lease becomes a double execution of what the drain itself is waiting for.
     */
    @Test
    void theNodeLeaseKeepsBeingPromisedWhilePaused() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        CountDownLatch handlerStarted = new CountDownLatch(1);
        CountDownLatch releaseHandler = new CountDownLatch(1);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    handlerStarted.countDown();
                    releaseHandler.await(10, TimeUnit.SECONDS);
                }, Object.class
        );
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(2));
        Engine engine = newEngine(counting, List.of());

        engine.start();
        try {
            assertThat(handlerStarted.await(5, TimeUnit.SECONDS)).isTrue();
            engine.pause();
            Instant initialExpiry = nodeLeaseExpiryOfTheOnlyNode();
            clock.advance(Duration.ofSeconds(5));
            counting.resetLatch(new CountDownLatch(2));
            assertThat(counting.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(nodeLeaseExpiryOfTheOnlyNode()).isAfter(initialExpiry);
            assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.RUNNING);
            engine.resume();
        } finally {
            releaseHandler.countDown();
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
    }

    private Instant nodeLeaseExpiryOfTheOnlyNode() {
        List<StoredNode> nodes = nodeStore.findAll();
        assertThat(nodes).hasSize(1);
        Instant expiresAt = nodes.get(0).expiresAt();
        assertThat(expiresAt).isNotNull();
        return expiresAt;
    }

    /**
     * A backoff ceiling below the floor would invert the ramp — rejected at construction, naming both properties.
     */
    @Test
    void maxPollIntervalMustBeAtLeastThePollInterval() {
        assertThatThrownBy(() -> new EngineSettings(
                Duration.ofSeconds(1),
                Duration.ofMillis(500),
                BATCH_SIZE,
                10,
                1,
                LEASE_TTL,
                null,
                EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                Duration.ZERO,
                Duration.ZERO
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mohs.engine.max-poll-interval")
                .hasMessageContaining("mohs.engine.poll-interval");
    }

    /**
     * A bound at or below the NODE's lease would release ownership before the node could even be considered dead — rejected at construction, naming both properties.
     */
    @Test
    void watchdogTimeoutMustExceedNodeLeaseTtl() {
        assertThatThrownBy(() -> new EngineSettings(
                POLL_INTERVAL,
                POLL_INTERVAL,
                BATCH_SIZE,
                Integer.MAX_VALUE,
                1,
                Duration.ofSeconds(30),
                Duration.ofSeconds(30),
                EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                Duration.ZERO,
                Duration.ZERO
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mohs.engine.watchdog-timeout")
                .hasMessageContaining("mohs.engine.node-lease-ttl");
    }

    /**
     * The Watchdog Bound: once the bound passes (real monotonic time, ~200ms here), the node RELEASES the
     * ownership explicitly — a synthetic attempt consumes the budget (retries = 0, so a terminal FAILED)
     * with neither a reaper nor a clock advance involved; the zombie handler keeps running and its late
     * result is discarded by the fence.
     */
    @Test
    void watchdogBoundReleasesOwnershipAndFailsTheExecution() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        CountDownLatch handlerStarted = new CountDownLatch(1);
        CountDownLatch releaseHandler = new CountDownLatch(1);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    handlerStarted.countDown();
                    releaseHandler.await(10, TimeUnit.SECONDS);
                }, Object.class
        );
        CountDownLatch failedPublished = new CountDownLatch(1);
        ExecutionListener listener = event -> {
            if (event instanceof Failed) {
                failedPublished.countDown();
            }
        };
        CountDownLatch boundWarned = new CountDownLatch(1);
        AppenderBase<ILoggingEvent> watcher = new AppenderBase<>() {
            @Override
            protected void append(ILoggingEvent event) {
                if (event.getFormattedMessage().contains("watchdog-timeout")) {
                    boundWarned.countDown();
                }
            }
        };
        watcher.start();
        engineLogger.addAppender(watcher);
        CountingNodeStore counting = new CountingNodeStore(nodeStore, new CountDownLatch(2));
        Engine engine = newEngine(
                counting, List.of(listener), defaultRunnerRegistry(),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        Duration.ofMillis(50),
                        Duration.ofMillis(200),
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            assertThat(handlerStarted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(boundWarned.await(5, TimeUnit.SECONDS)).as("watchdog bound warned within timeout").isTrue();
            assertThat(failedPublished.await(
                    5,
                    TimeUnit.SECONDS
            )).as("ownership released as a terminal failure").isTrue();

            assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.FAILED);
        } finally {
            releaseHandler.countDown();
            engine.stop(Duration.ofSeconds(5));
            engineLogger.detachAppender(watcher);
        }
        // o zumbi terminou no stop e o resultado tardio perdeu o fence
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.FAILED);
    }

    @Test
    void drainWaitsForInFlightDispatchWithoutCancellingIt() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        CountDownLatch handlerStarted = new CountDownLatch(1);
        CountDownLatch releaseHandler = new CountDownLatch(1);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    handlerStarted.countDown();
                    releaseHandler.await(5, TimeUnit.SECONDS);
                }, Object.class
        );
        Engine engine = newEngine(nodeStore, List.of());

        engine.start();
        try {
            assertThat(handlerStarted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.RUNNING);

            CompletableFuture<Void> drainCall = CompletableFuture.runAsync(() -> engine.drain(Duration.ofSeconds(5)));
            assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.RUNNING); // drain ≠ cancel — still running
            releaseHandler.countDown();
            drainCall.get(5, TimeUnit.SECONDS);
        } finally {
            engine.stop(Duration.ZERO);
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
    }

    /**
     * The window between {@code submitDispatch}'s {@code runAsync} and {@code inFlight.add}: within it the
     * execution has a lease in the database and is absent from the set the drain observes, so finding
     * {@code inFlight} empty proves the dispatch has not been REGISTERED yet, not that it finished.
     *
     * <p>If {@code stop} returned there, the final heartbeat would write the node's lease already expired
     * with the handler running, and a peer's reaper would reclaim live work — the good result is discarded
     * by the fence and, with no retry budget, becomes a terminal FAILED.
     *
     * <p>What makes the window deterministic is {@link #registryTrappingTheTickAfterSubmit} — without it
     * the race is a matter of microseconds and does not reproduce. Without {@code stop}'s second wait, the
     * {@code stopCall} below completes immediately and the timeout assertion fails.
     */
    @Test
    void stopWaitsForADispatchSubmittedButNotYetRegistered() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        CountDownLatch handlerStarted = new CountDownLatch(1);
        CountDownLatch releaseHandler = new CountDownLatch(1);
        CountDownLatch releaseSubmit = new CountDownLatch(1);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    handlerStarted.countDown();
                    releaseHandler.await(10, TimeUnit.SECONDS);
                }, Object.class
        );
        Engine engine = newEngine(nodeStore, List.of(), registryTrappingTheTickAfterSubmit(releaseSubmit));

        engine.start();
        try {
            assertThat(handlerStarted.await(5, TimeUnit.SECONDS)).isTrue();

            CompletableFuture<Void> stopCall = CompletableFuture.runAsync(() -> engine.stop(Duration.ofSeconds(10)));
            // Waiting for STOPPED is what makes the scenario deterministic: the state only changes after the
            // drain's wait, and that only passes through an EMPTY `inFlight` — it is exactly that misleading
            // emptiness the test needs to produce. Releasing the submit before this would let the drain see
            // the future and wait on its own: the test would pass even without the second wait.
            //
            // The ceiling has to stay BELOW nodeLeaseTtl/4 (7.5s with the fixture's 30s LEASE_TTL), which is
            // the loop join's budget: exceeding it would make the post-join wait read `inFlight` still empty
            // and the stop return — red because of the environment, not because of a defect
            Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> engine.state() == EngineState.STOPPED);
            releaseSubmit.countDown(); // only now does the tick register the future and the loop end

            assertThatThrownBy(() -> stopCall.get(1, TimeUnit.SECONDS))
                    .as("stop returned while the handler was still running — the final heartbeat would hand live work to a peer's reaper")
                    .isInstanceOf(TimeoutException.class);

            releaseHandler.countDown();
            stopCall.get(10, TimeUnit.SECONDS);
        } finally {
            // Release both ends: without this, an assertion failing earlier would leave the tick's thread
            // stuck in the submit and the handler hanging
            releaseSubmit.countDown();
            releaseHandler.countDown();
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
    }

    /**
     * A registry whose executor traps the tick's thread INSIDE {@code execute}, after having already
     * submitted the task to the real executor: that is how the tick freezes in the window between
     * {@code submitDispatch}'s {@code runAsync} and {@code inFlight.add}. It enters through the
     * package-private {@code RunnerRegistry(List, Function)} seam — the only way to swap a runner's
     * executor without touching the engine.
     *
     * <p>A no-op shutdown, like {@code assembleEngine}'s event executor: nobody closes the registry in the
     * test (the {@code Engine} does not own it) and the real executor uses virtual threads, with no pool to
     * leak between tests.
     */
    private static RunnerRegistry registryTrappingTheTickAfterSubmit(CountDownLatch releaseSubmit) {
        AsyncTaskExecutor realExecutor = MohsExecutors.ioBoundExecutor("mohs-runner-gated", BATCH_SIZE);
        AsyncTaskExecutor trappingExecutor = task -> {
            realExecutor.execute(task);
            try {
                // The tick's thread stops HERE: already submitted, not yet registered. Expiring is a FAILURE,
                // not an escape hatch: a trap that releases itself would register the future and make the
                // test pass without the second wait — green for the wrong reason. The exception exits through
                // submitDispatch's "runner executor rejected" guard, the future is never registered, and the
                // test goes red.
                if (!releaseSubmit.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("submit trap expired — the test never released it");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        return new RunnerRegistry(
                List.of(MohsRunner.io(RunnerRegistry.DEFAULT_RUNNER).maxConcurrent(BATCH_SIZE).build()),
                runner -> new RunnerRegistry.LiveRunner(
                        runner,
                        new RunnerRegistry.CountingExecutor(trappingExecutor),
                        () -> {
                        }
                )
        );
    }

    @Test
    void unreadablePayloadFailsTheExecutionWithoutHangingTheTick() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        ));
        rawJdbcTemplate.update(
                """
                        INSERT INTO mohs_execution (execution_id, job_key, state, scheduled_at, created_at, actor, payload, input_contract)
                        VALUES ('01991337-0000-7000-8000-00000000001c', 'welcome-email', 'PENDING', ?, ?, 'test', '{}', 'unknown-contract-v2')
                        """,
                JdbcTimestamps.toUtcLocalDateTime(NOW.minusSeconds(1)),
                JdbcTimestamps.toUtcLocalDateTime(NOW)
        );
        TestWork.ready(
                dataSource,
                new H2JdbcDelegate(),
                List.of(new WorkQueue.ReadyEntry(
                        ExecutionId.of("01991337-0000-7000-8000-00000000001c"),
                        JobKey.of("welcome-email"),
                        0,
                        20,
                        1,
                        NOW.minusSeconds(1)
                ))
        );
        AtomicBoolean handlerCalled = new AtomicBoolean();
        handlerRegistry.register(JobKey.of("welcome-email"), (payload, ctx) -> handlerCalled.set(true), Object.class);
        CountDownLatch failed = new CountDownLatch(1);
        AtomicReference<Failed> failedEvent = new AtomicReference<>();
        ExecutionListener listener = event -> {
            if (event instanceof Failed f) {
                failedEvent.set(f);
                failed.countDown();
            }
        };
        Engine engine = newEngine(nodeStore, List.of(listener));

        engine.start();
        try {
            assertThat(failed.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.FAILED);
        assertThat(handlerCalled.get()).isFalse();
        Execution found = historyStore.find(ExecutionId.of("01991337-0000-7000-8000-00000000001c"), NOW).orElseThrow();
        assertThat(found.lastAttempt().orElseThrow().error()).contains("does not match registered contract");
        // An unreadable payload also publishes Failed, the same path as any other terminal failure.
        assertThat(failedEvent.get()).isNotNull();
        assertThat(failedEvent.get().error()).hasMessageContaining("does not match registered contract");
        // Terminal by nature, not by budget: exhausted=false on a pre-dispatch failure
        assertThat(failedEvent.get().attemptsExhausted()).isFalse();
    }

    @Test
    void executionDispatchesOnItsJobsNamedRunner() throws Exception {
        RunnerRegistry runnerRegistry = new RunnerRegistry(List.of(
                MohsRunner.io(RunnerRegistry.DEFAULT_RUNNER).maxConcurrent(BATCH_SIZE).build(),
                MohsRunner.io("s3").maxConcurrent(4).build()
        ));
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "s3-upload", "hello", NOW.minusSeconds(1), "s3");
        AtomicReference<String> dispatchThreadName = new AtomicReference<>();
        handlerRegistry.register(
                JobKey.of("s3-upload"),
                (payload, ctx) -> dispatchThreadName.set(Thread.currentThread().getName()),
                Object.class
        );
        CountDownLatch succeeded = new CountDownLatch(1);
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                succeeded.countDown();
            }
        };
        Engine engine = newEngine(nodeStore, List.of(listener), runnerRegistry);

        engine.start();
        try {
            assertThat(succeeded.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(dispatchThreadName.get()).startsWith("mohs-runner-s3-");
    }

    /**
     * The same pattern as unreadablePayloadFailsTheExecutionWithoutHangingTheTick — it fails only the execution, not the tick nor the node.
     */
    @Test
    void unknownRunnerFailsTheExecutionWithoutHangingTheTick() throws Exception {
        seedEnqueuedExecution(
                "01991337-0000-7000-8000-00000000001c",
                "welcome-email",
                "hello",
                NOW.minusSeconds(1),
                "ghost-runner"
        );
        AtomicBoolean handlerCalled = new AtomicBoolean();
        handlerRegistry.register(JobKey.of("welcome-email"), (payload, ctx) -> handlerCalled.set(true), Object.class);
        CountDownLatch failed = new CountDownLatch(1);
        AtomicReference<Failed> failedEvent = new AtomicReference<>();
        ExecutionListener listener = event -> {
            if (event instanceof Failed f) {
                failedEvent.set(f);
                failed.countDown();
            }
        };
        Engine engine = newEngine(nodeStore, List.of(listener));

        engine.start();
        try {
            assertThat(failed.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.FAILED);
        assertThat(handlerCalled.get()).isFalse();
        assertThat(failedEvent.get()).isNotNull();
        assertThat(failedEvent.get().error()).hasMessageContaining("runner could not be resolved");
    }

    /**
     * Over the new port: a TRANSIENT failure of the batched payload query is infrastructure, never a verdict
     * on the executions — the already claimed batch keeps its ownership standing until a reaper returns it
     * if this node dies; the hiccup never becomes an immediate TERMINAL failure.
     */
    @Test
    void transientPayloadQueryErrorLeavesTheBatchLeasedForTheReaper() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");
        AtomicBoolean handlerCalled = new AtomicBoolean();
        handlerRegistry.register(JobKey.of("welcome-email"), (payload, ctx) -> handlerCalled.set(true), Object.class);
        HistoryStore flakyHistoryStore = mock(HistoryStore.class, delegatesTo(historyStore));
        doThrow(new RuntimeException("simulated transient database error"))
                .when(flakyHistoryStore).findPayloads(any());
        CountDownLatch leftForReaper = new CountDownLatch(1);
        AppenderBase<ILoggingEvent> warnWatcher = new AppenderBase<>() {
            @Override
            protected void append(ILoggingEvent event) {
                if (event.getFormattedMessage().contains("could not load the payloads")) {
                    leftForReaper.countDown();
                }
            }
        };
        warnWatcher.start();
        engineLogger.addAppender(warnWatcher);
        Engine engine = assembleEngine(
                workQueue,
                leaseStore,
                flakyHistoryStore,
                nodeStore,
                List.of(),
                defaultRunnerRegistry(),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            assertThat(leftForReaper.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
            engineLogger.detachAppender(warnWatcher);
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.RUNNING);
        assertThat(handlerCalled.get()).isFalse();
    }

    /**
     * A {@code Mohs.remove} between claim and dispatch: the definition is genuinely gone (outside the tick's
     * definitions snapshot) — a terminal failure with a diagnostic of its own, not "runner could not be
     * resolved" (which would point the operator at the wrong problem).
     */
    @Test
    void retirementAfterClaimAllowsTheAcquiredSnapshotToFinish() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello");

        AtomicBoolean handlerCalled = new AtomicBoolean();
        handlerRegistry.register(JobKey.of("welcome-email"), (payload, ctx) -> handlerCalled.set(true), Object.class);
        CountDownLatch succeeded = new CountDownLatch(1);
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                succeeded.countDown();
            }
        };
        WorkQueue retiring = retireAfterClaim("welcome-email");
        JobStore missing = mock(JobStore.class, delegatesTo(jobStore));
        doAnswer(_ -> Stream.empty()).when(missing).findAll();
        Engine engine = assembleEngine(
                missing,
                retiring,
                leaseStore,
                historyStore,
                nodeStore,
                List.of(listener),
                defaultRunnerRegistry(),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            assertThat(succeeded.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
        assertThat(handlerCalled.get()).isTrue();

    }

    /**
     * The terminal-failure write (failBeforeDispatch) runs inside tick()'s for loop: if it throws itself (the
     * database, a saturated event executor), the rest of the batch still needs dispatching — without the
     * guard, the exception aborted the loop and exec-2, already owned in the database, was orphaned until a
     * reaper.
     */
    @Test
    void tickContinuesWhenRecordingATerminalFailureThrows() throws Exception {
        // exec-1: a job with no registered definition — the failBeforeDispatch path
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "ghost-job", "hello", NOW.minusSeconds(2));
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001e", "welcome-email", "hello", NOW.minusSeconds(1));
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );
        handlerRegistry.register(
                JobKey.of("ghost-job"), (payload, ctx) -> {
                }, Object.class
        );
        LeaseStore failingForExec1 = mock(LeaseStore.class, delegatesTo(leaseStore));
        doAnswer(invocation -> {
            List<LeaseStore.CompletionResult> results = invocation.getArgument(0);
            if (results.stream().anyMatch(result -> result.executionId().equals(ExecutionId.of(
                    "01991337-0000-7000-8000-00000000001c")))) {
                throw new RuntimeException("simulated database error completing exec-1");
            }
            return leaseStore.complete(results);
        }).when(failingForExec1).complete(any());
        CountDownLatch succeeded = new CountDownLatch(1);
        ExecutionListener listener = event -> {
            if (event instanceof Succeeded) {
                succeeded.countDown();
            }
        };
        JobStore missing = mock(JobStore.class, delegatesTo(jobStore));
        doAnswer(_ -> jobStore.findAll().filter(job -> !job.definition().key().value().equals("ghost-job"))).when(
                missing).findAll();
        Engine engine = assembleEngine(
                missing,
                retireAfterClaim("ghost-job"),
                failingForExec1,
                historyStore,
                nodeStore,
                List.of(listener),
                defaultRunnerRegistry(),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                )
        );

        engine.start();
        try {
            assertThat(succeeded.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(stateOf("01991337-0000-7000-8000-00000000001e")).isEqualTo(ExecutionState.SUCCEEDED);
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.RUNNING);
    }

    /**
     * Engine.submitDispatch: a saturated {@code dispatchExecutor} rejects the 2nd and 3rd submission of the
     * same claim batch; before the fix, the synchronous exception from {@code CompletableFuture.runAsync}
     * aborted {@code tick()}'s {@code for} as soon as the 1st rejection happened, leaving the batch's
     * remaining executions without even attempting {@code submitDispatch}.
     *
     * <p>{@code exec-1} holds the executor's only slot (concurrency 1); {@code exec-2} and {@code exec-3} are
     * claimed in the same batch and must be rejected individually — both appear in the log, not just the
     * first, which is only possible if the loop continued after {@code exec-2}'s rejection.
     */
    @Test
    void submitDispatchContinuesAfterDispatchExecutorRejectsOne() throws Exception {
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001c", "welcome-email", "hello", NOW.minusSeconds(3));
        seedEnqueuedExecution("01991337-0000-7000-8000-00000000001e", "welcome-email", "hello", NOW.minusSeconds(2));
        seedEnqueuedExecution("01991337-0000-7000-8000-000000000020", "welcome-email", "hello", NOW.minusSeconds(1));
        CountDownLatch releaseFirstHandler = new CountDownLatch(1);
        handlerRegistry.register(
                JobKey.of("welcome-email"),
                (payload, ctx) -> releaseFirstHandler.await(5, TimeUnit.SECONDS),
                Object.class
        );

        // A CountDownLatch, not ListAppender.list: an Appender's append() runs on the tick scheduler's thread
        // while this assertion runs on the test's — counting a latch gives the safe publication (JCIP) that
        // reading a plain list concurrently does not (ListAppender.list is a raw ArrayList).
        CountDownLatch exec2Rejected = new CountDownLatch(1);
        CountDownLatch exec3Rejected = new CountDownLatch(1);
        AppenderBase<ILoggingEvent> rejectionWatcher = new AppenderBase<>() {
            @Override
            protected void append(ILoggingEvent event) {
                String message = event.getFormattedMessage();
                if (message.contains("01991337-0000-7000-8000-00000000001e")) {
                    exec2Rejected.countDown();
                }
                if (message.contains("01991337-0000-7000-8000-000000000020")) {
                    exec3Rejected.countDown();
                }
            }
        };
        rejectionWatcher.start();
        engineLogger.addAppender(rejectionWatcher);

        // Concurrency 1 on purpose — exec-1 exhausts the only slot, forcing exec-2 and exec-3 to be rejected.
        RunnerRegistry oneSlotRunnerRegistry = new RunnerRegistry(List.of(MohsRunner.io(RunnerRegistry.DEFAULT_RUNNER).maxConcurrent(
                1).build()));
        Engine engine = newEngine(nodeStore, List.of(), oneSlotRunnerRegistry);

        engine.start();
        try {
            // Both have to fire — only possible if tick()'s loop continued after exec-2's rejection and got as
            // far as attempting exec-3 too.
            assertThat(exec2Rejected.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(exec3Rejected.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseFirstHandler.countDown();
            engine.stop(Duration.ofSeconds(5));
            engineLogger.detachAppender(rejectionWatcher);
        }
    }

    @Test
    void executorErrorBeforeAcceptanceReleasesLocalOwnershipAndPreservesTheLease() {
        String id = "01991337-0000-7000-8000-00000000001c";
        seedEnqueuedExecution(id, "welcome-email", "hello", NOW.minusSeconds(1));
        var invoked = new AtomicBoolean();
        handlerRegistry.register(JobKey.of("welcome-email"), (_, _) -> invoked.set(true), Object.class);
        AsyncTaskExecutor unavailable = task -> {
            throw new AssertionError("runner failed before accepting work");
        };
        var spec = MohsRunner.io(RunnerRegistry.DEFAULT_RUNNER).maxConcurrent(1).build();
        var executor = new RunnerRegistry.CountingExecutor(unavailable);
        var liveRunner = new RunnerRegistry.LiveRunner(
                spec, executor, () -> {
        }
        );
        var meters = new SimpleMeterRegistry();
        try (var runners = new RunnerRegistry(List.of(spec), _ -> liveRunner)) {
            Engine engine = assembleEngine(
                    jobStore,
                    workQueue,
                    leaseStore,
                    historyStore,
                    nodeStore,
                    new ExecutionWindowRegistry(List.of()),
                    List.of(),
                    runners,
                    settingsWithNodeLeaseTtl(LEASE_TTL),
                    clock,
                    meters
            );
            engine.start();
            try {
                Awaitility.await()
                        .dontCatchUncaughtExceptions()
                        .atMost(Duration.ofSeconds(5))
                        .until(() -> engine.state() == EngineState.FAILED);
                assertThat(invoked).isFalse();
                assertThat(rawJdbcTemplate.queryForObject(
                        "SELECT work_state FROM mohs_work WHERE execution_id = ?",
                        String.class,
                        id
                )).isEqualTo("LEASED");
                assertSoftly(check -> {
                    check.assertThat(meters.get("mohs.node.inflight").gauge().value()).as("node in-flight").isZero();
                    check.assertThat(runners.snapshots().getFirst().running()).as("runner occupancy").isZero();
                });
            } finally {
                engine.stop(Duration.ofSeconds(5));
            }
        } finally {
            meters.close();
        }
    }

    /**
     * Numbers the ticks by their heartbeat, so a collaborator can record which tick it ran in.
     */
    private static final class TickCountingNodeStore implements NodeStore {
        private final NodeStore delegate;
        private final AtomicInteger ticks = new AtomicInteger();

        TickCountingNodeStore(NodeStore delegate) {
            this.delegate = delegate;
        }

        int ticks() {
            return ticks.get();
        }

        @Override
        public StoredNode register(String nodeId,
                EngineState state,
                Duration ttl,
                ExecutableCatalog catalog) {
            ticks.incrementAndGet();
            var result = delegate.register(nodeId, state, ttl, catalog);
            return result;
        }

        @Override
        public Optional<StoredNode> renew(String nodeId, EngineState state, Duration ttl) {
            ticks.incrementAndGet();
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

    /**
     * One reincarnation per observed death. A heartbeat that keeps failing (a network partition)
     * leaves the last persisted promise in the past on every tick; the epoch must bump — and the
     * WARN must fire — once, when the expiry is first noticed, not once per tick until the database
     * is reachable again.
     */
    @Test
    void aLostSessionIsReplacedAfterDatabaseConfirmation() throws Exception {
        AtomicBoolean partitioned = new AtomicBoolean();
        CountDownLatch firstHeartbeat = new CountDownLatch(1);
        CountDownLatch failedHeartbeats = new CountDownLatch(5);
        CountDownLatch recovered = new CountDownLatch(1);
        List<String> sessionsOffered = new CopyOnWriteArrayList<>();
        NodeStore flaky = new NodeStore() {
            @Override
            public StoredNode register(String nodeId,
                    EngineState state,
                    Duration ttl,
                    ExecutableCatalog catalog) {
                sessionsOffered.add(nodeId);
                if (partitioned.get()) {
                    failedHeartbeats.countDown();
                    throw new IllegalStateException(
                            "simulated network partition: the heartbeat never reaches the database");
                }
                var result = nodeStore.register(nodeId, state, ttl, catalog);
                firstHeartbeat.countDown();
                if (failedHeartbeats.getCount() == 0) {
                    recovered.countDown();
                }
                return result;
            }

            @Override
            public Optional<StoredNode> renew(String nodeId, EngineState state, Duration ttl) {
                sessionsOffered.add(nodeId);
                if (partitioned.get()) {
                    failedHeartbeats.countDown();
                    throw new IllegalStateException(
                            "simulated network partition: the heartbeat never reaches the database");
                }
                var result = nodeStore.renew(nodeId, state, ttl);
                firstHeartbeat.countDown();
                if (failedHeartbeats.getCount() == 0) {
                    recovered.countDown();
                }
                return result;
            }

            @Override
            public boolean revokeExpired(String nodeId) {
                return nodeStore.revokeExpired(nodeId);
            }

            @Override
            public void stop(String nodeId) {
                nodeStore.stop(nodeId);
            }

            @Override
            public List<StoredNode> findAll() {
                return nodeStore.findAll();
            }

            @Override
            public int deleteHeartbeatsBefore(Instant cutoff) {
                return nodeStore.deleteHeartbeatsBefore(cutoff);
            }
        };
        AtomicInteger bumpsLogged = new AtomicInteger();
        AppenderBase<ILoggingEvent> bumpWatcher = new AppenderBase<>() {
            @Override
            protected void append(ILoggingEvent event) {
                if (event.getFormattedMessage().contains("epoch bumped")) {
                    bumpsLogged.incrementAndGet();
                }
            }
        };
        bumpWatcher.start();
        engineLogger.addAppender(bumpWatcher);
        Engine engine = newEngine(flaky, List.of());

        engine.start();
        try {
            assertThat(firstHeartbeat.await(5, TimeUnit.SECONDS)).isTrue();
            // The clock moves first: a tick that slips in between the two lines then observes the
            // expiry with the database still reachable and bumps once all the same — the assertions
            // below hold in either interleaving
            partitioned.set(true);
            new JdbcTemplate(dataSource).update(
                    "UPDATE mohs_nodes SET expires_at = ? WHERE node_id = ?",
                    JdbcTimestamps.toUtcLocalDateTime(NOW),
                    engine.nodeId()
            );
            assertThat(failedHeartbeats.await(10, TimeUnit.SECONDS)).isTrue();
            partitioned.set(false);
            assertThat(recovered.await(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
            engineLogger.detachAppender(bumpWatcher);
        }

        assertThat(sessionsOffered.getFirst()).isNotEqualTo(sessionsOffered.getLast());
        assertThat(sessionsOffered.stream().distinct()).hasSize(2);
    }

    /**
     * A decorator purely to give the test a deterministic way to wait for N real ticks, without Thread.sleep.
     */
    private static final class CountingNodeStore implements NodeStore {
        private final NodeStore delegate;
        private final AtomicReference<CountDownLatch> latch;

        CountingNodeStore(NodeStore delegate, CountDownLatch initial) {
            this.delegate = delegate;
            this.latch = new AtomicReference<>(initial);
        }

        void resetLatch(CountDownLatch newLatch) {
            latch.set(newLatch);
        }

        boolean await(long timeout, TimeUnit unit) throws InterruptedException {
            return latch.get().await(timeout, unit);
        }

        @Override
        public StoredNode register(String nodeId,
                EngineState state,
                Duration ttl,
                ExecutableCatalog catalog) {
            var result = delegate.register(nodeId, state, ttl, catalog);
            latch.get().countDown();
            return result;
        }

        @Override
        public Optional<StoredNode> renew(String nodeId, EngineState state, Duration ttl) {
            var result = delegate.renew(nodeId, state, ttl);
            latch.get().countDown();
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

    /**
     * The gauge is fed by the TICK, never by the scrape: it exists from boot (a series that only
     * appears once there is a backlog cannot be alerted on), and the value it holds is the one the
     * loop sampled — the first tick counts three entries BEFORE claiming them, which is exactly why
     * the number survives the dispatch that follows.
     */
    @Test
    void theBacklogGaugeIsSampledByTheTickAndExistsFromBoot() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withWindow("closed"),
                Misfire.IGNORE,
                false
        ));
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );
        recordAndOffer("01991337-0000-7000-8000-00000000001c", "welcome-email", "a", NOW.minusSeconds(1));
        recordAndOffer("01991337-0000-7000-8000-00000000001e", "welcome-email", "b", NOW.minusSeconds(1));
        recordAndOffer("01991337-0000-7000-8000-000000000020", "welcome-email", "c", NOW.minusSeconds(1));
        MeterRegistry registry = new SimpleMeterRegistry();
        Engine engine = assembleEngine(
                jobStore,
                workQueue,
                leaseStore,
                historyStore,
                nodeStore,
                new ExecutionWindowRegistry(List.of(new ExecutionWindow("closed", List.of(_ -> true)))),
                List.of(),
                defaultRunnerRegistry(),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                ),
                clock,
                registry
        );

        assertThat(registry.get("mohs.queue.depth").gauge().value())
                .as("the series exists before the first tick — an alert cannot tell a missing series from zero")
                .isZero();

        engine.start();
        try {
            Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(registry.get("mohs.queue.depth").gauge().value()).isEqualTo(3.0));
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
    }

    /**
     * The firing sweep has the claim laps' budget ({@code node-lease-ttl/4}, monotonic): each CAS is
     * bounded by the tick's statement ceiling, but up to {@code FIRE_LIMIT} of them in a row would still
     * outlast the node's lease when a host transaction holds a handful of definition rows. What does
     * not fire in one tick fires in the next — and nothing is lost.
     *
     * <p>A real wait inside the firer, like the punctuality test's real clock: the budget IS elapsed
     * time, and freezing it would erase the behaviour being measured. With a 120 ms node lease the
     * budget is 30 ms, and a firer that takes 40 ms fires exactly one trigger per tick.
     */
    @Test
    void theFiringSweepStopsAtTheTicksBudgetAndResumesNextTick() throws Exception {
        for (int i = 1; i <= 4; i++) {
            jobStore.upsert(JobDefinition.of(
                    "poll-" + i,
                    new IntervalSpec(Duration.ofSeconds(10), false),
                    JobOptions.defaults(),
                    Misfire.IGNORE,
                    false
            ));
            handlerRegistry.register(
                    JobKey.of("poll-" + i), (payload, ctx) -> {
                    }, Object.class
            );
        }
        clock.advance(Duration.ofSeconds(15));
        TickCountingNodeStore tickCounting = new TickCountingNodeStore(nodeStore);
        TriggerFirer real = new JdbcSubmissionStore(dataSource, new H2JdbcDelegate(), Duration.ofDays(7));
        Map<Integer, Integer> firesPerTick = new ConcurrentHashMap<>();
        TriggerFirer slow = (key, revision, observed, next, occurrences, now) -> {
            try {
                Thread.sleep(40); // a slow CAS, deliberately — the budget is wall-clock
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while simulating a slow CAS", e);
            }
            firesPerTick.merge(tickCounting.ticks(), 1, Integer::sum);
            return real.fire(key, revision, observed, next, occurrences, now);
        };
        Engine engine = assembleEngine(
                jobStore, workQueue, leaseStore, historyStore, tickCounting, slow,
                new ExecutionWindowRegistry(List.of()), List.of(), defaultRunnerRegistry(),
                settingsWithNodeLeaseTtl(Duration.ofMillis(120)), clock, new SimpleMeterRegistry()
        );

        engine.start();
        try {
            Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(firesPerTick.values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(4));
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }

        assertThat(firesPerTick.values()).as("one trigger per tick: the budget is spent after the first").allMatch(count -> count == 1);
        assertThat(firesPerTick).hasSize(4);
    }

    /**
     * One slow recovery read spends the round; the persistent cursor must still reach firing and claim.
     */
    @Test
    void recoveryAndFiringShareOneBudgetWithoutStarvingDispatch() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "shared-budget", new IntervalSpec(Duration.ofHours(1), false),
                JobOptions.defaults(), Misfire.IGNORE, false
        ));
        CountDownLatch ran = new CountDownLatch(1);
        handlerRegistry.register(JobKey.of("shared-budget"), (payload, ctx) -> ran.countDown(), Object.class);
        clock.advance(Duration.ofHours(1));
        TickCountingNodeStore ticks = new TickCountingNodeStore(nodeStore);
        Set<Integer> recoveryTicks = ConcurrentHashMap.newKeySet();
        Set<Integer> firingTicks = ConcurrentHashMap.newKeySet();
        Set<Integer> claimTicks = ConcurrentHashMap.newKeySet();
        Map<Integer, List<String>> trace = new ConcurrentHashMap<>();
        LeaseStore slow = mock(LeaseStore.class, delegatesTo(leaseStore));
        doAnswer(invocation -> {
            recoveryTicks.add(ticks.ticks());
            trace.computeIfAbsent(
                    ticks.ticks(),
                    _ -> new CopyOnWriteArrayList<>()
            ).add("recovery");
            Thread.sleep(40);
            return leaseStore.findOrphaned(invocation.getArgument(0));
        }).when(slow).findOrphaned(anyInt());
        WorkQueue traced = mock(WorkQueue.class, delegatesTo(workQueue));
        doAnswer(invocation -> {
            claimTicks.add(ticks.ticks());
            trace.computeIfAbsent(ticks.ticks(), _ -> new CopyOnWriteArrayList<>()).add("claim");
            return workQueue.claim(
                    invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2),
                    invocation.getArgument(3), invocation.getArgument(4)
            );
        }).when(traced).claim(anyInt(), any(), anyInt(), any(), any());
        TriggerFirer real = new JdbcSubmissionStore(dataSource, new H2JdbcDelegate(), Duration.ZERO);
        TriggerFirer firing = (key, revision, observed, next, occurrences, now) -> {
            firingTicks.add(ticks.ticks());
            trace.computeIfAbsent(ticks.ticks(), _ -> new CopyOnWriteArrayList<>()).add("fire");
            return real.fire(key, revision, observed, next, occurrences, now);
        };
        Engine engine = assembleEngine(
                jobStore, traced, slow, historyStore, ticks, firing,
                new ExecutionWindowRegistry(List.of()), List.of(), defaultRunnerRegistry(),
                settingsWithNodeLeaseTtl(Duration.ofMillis(120)), clock, new SimpleMeterRegistry()
        );
        engine.start();
        try {
            assertThat(ran.await(10, TimeUnit.SECONDS)).as("firing and dispatch eventually get their turn").isTrue();
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(recoveryTicks).isNotEmpty();
        assertThat(firingTicks).isNotEmpty();
        assertThat(trace.values()).allSatisfy(events -> {
            if (events.contains("recovery")) {
                assertThat(events.getLast()).isEqualTo("recovery");
            }
        });
        assertThat(claimTicks).isNotEmpty();
    }

    /**
     * A claimed row this node cannot even turn into an {@code Execution} — a priority outside the enum,
     * written by an operator or a data migration — is terminally broken, like an unreadable payload,
     * and must fail alone. It used to unwind the whole batch and the tick: every execution claimed
     * alongside it stayed leased with nothing dispatching it, and the same row was re-claimed and
     * re-thrown on every tick.
     */
    @Test
    void aRowThatCannotBecomeAnExecutionFailsAloneAndItsBatchSiblingsStillRun() throws Exception {
        jobStore.upsert(JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(0),
                Misfire.IGNORE,
                false
        ));
        CountDownLatch siblingRan = new CountDownLatch(1);
        handlerRegistry.register(JobKey.of("welcome-email"), (payload, ctx) -> siblingRan.countDown(), Object.class);
        recordAndOffer("01991337-0000-7000-8000-000000000046", "welcome-email", "hello", NOW.minusSeconds(2));
        recordAndOffer("01991337-0000-7000-8000-000000000032", "welcome-email", "hello", NOW.minusSeconds(1));
        rawJdbcTemplate.update(
                "UPDATE mohs_execution SET priority = 99 WHERE execution_id = '01991337-0000-7000-8000-000000000046'");
        Engine engine = newEngine(nodeStore, List.of());

        engine.start();
        try {
            assertThat(siblingRan.await(5, TimeUnit.SECONDS)).as("the healthy sibling dispatched").isTrue();
            // Raw SQL, not the read model: the read model maps the priority too, and would throw on
            // the very row this test poisons
            Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(rawJdbcTemplate.queryForObject(
                            "SELECT state FROM mohs_execution WHERE execution_id = '01991337-0000-7000-8000-000000000046'",
                            String.class
                    ))
                            .isEqualTo("FAILED"));
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
        assertThat(rawJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM mohs_work WHERE work_state = 'LEASED'",
                Integer.class
        ))
                .as("nothing stays leased: the poisoned row was failed, not abandoned").isZero();
    }

    /**
     * The reaper's sweep has the claim laps' budget too: ten reclaim chunks each waiting out a 3 s
     * deadline would outlast the node's lease. With a 120 ms node lease the budget is 30 ms, and a
     * reclaim that takes 40 ms leaves the second chunk for the next tick — a real wait, like the
     * firing-sweep test's, because the budget IS elapsed time.
     */
    @Test
    void theReclaimSweepStopsAtTheTicksBudgetAndResumesNextTick() {
        seedOrphanedLeasesSpanningTwoReclaimChunks();
        TickCountingNodeStore tickCounting = new TickCountingNodeStore(nodeStore);
        Map<Integer, Integer> reclaimsPerTick = new ConcurrentHashMap<>();
        LeaseStore slowReclaim = mock(LeaseStore.class, delegatesTo(leaseStore));
        doAnswer(invocation -> {
            try {
                Thread.sleep(40); // a slow reclaim, deliberately — the budget is wall-clock
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while simulating a slow reclaim", e);
            }
            reclaimsPerTick.merge(tickCounting.ticks(), 1, Integer::sum);
            return leaseStore.reclaim(invocation.getArgument(0));
        }).when(slowReclaim).reclaim(any());
        Engine engine = assembleEngine(
                jobStore, workQueue, slowReclaim, historyStore, tickCounting,
                new ExecutionWindowRegistry(List.of()), List.of(), defaultRunnerRegistry(),
                settingsWithNodeLeaseTtl(Duration.ofMillis(120)), clock, new SimpleMeterRegistry()
        );

        engine.start();
        try {
            Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(rawJdbcTemplate.queryForObject(
                            "SELECT COUNT(*) FROM mohs_work WHERE work_state = 'LEASED' AND  node_id = '01991337-0001-7000-8000-000000000092'",
                            Integer.class
                    )).isZero());
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }

        assertThat(reclaimsPerTick.values()).as("one chunk per tick: the budget is spent after the first")
                .allMatch(count -> count == 1);
        assertThat(reclaimsPerTick).hasSize(2);
    }

    /**
     * A death outside the maintenance steps — the heartbeat here, but equally the definitions read,
     * the firing or the claim — used to reach only the log: the alert on {@code mohs.tick.failed}
     * never saw a node whose every tick died, which is the case that matters most.
     */
    @Test
    void aTickThatDiesOutsideAMaintenanceStepIsCountedUnderItsOwnLabel() {
        NodeStore heartbeatBroken = new NodeStore() {
            @Override
            public StoredNode register(String nodeId,
                    EngineState state,
                    Duration ttl,
                    ExecutableCatalog catalog) {
                throw new RuntimeException("simulated database error on the heartbeat");
            }

            @Override
            public Optional<StoredNode> renew(String nodeId, EngineState state, Duration ttl) {
                throw new RuntimeException("simulated database error on the heartbeat");
            }

            @Override
            public boolean revokeExpired(String nodeId) {
                return nodeStore.revokeExpired(nodeId);
            }

            @Override
            public void stop(String nodeId) {
                nodeStore.stop(nodeId);
            }

            @Override
            public List<StoredNode> findAll() {
                return nodeStore.findAll();
            }

            @Override
            public int deleteHeartbeatsBefore(Instant cutoff) {
                return 0;
            }
        };
        MeterRegistry registry = new SimpleMeterRegistry();
        Engine engine = assembleEngine(
                jobStore, workQueue, leaseStore, historyStore, heartbeatBroken,
                new ExecutionWindowRegistry(List.of()), List.of(), defaultRunnerRegistry(),
                new EngineSettings(
                        POLL_INTERVAL,
                        POLL_INTERVAL,
                        BATCH_SIZE,
                        Integer.MAX_VALUE,
                        1,
                        LEASE_TTL,
                        null,
                        EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                        Duration.ZERO,
                        Duration.ZERO
                ), clock, registry
        );

        engine.start();
        try {
            Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(registry.get("mohs.tick.failed").tag("step", "tick").counter().count())
                            .isGreaterThanOrEqualTo(1.0));
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
    }

    /**
     * The deduplication window is the row's lifetime, so enforcing the window IS pruning: a key older
     * than {@code idempotency-retention} stops deduplicating because its row is gone. Without this the
     * window was the installation's lifetime — the method existed, was indexed, and nothing called it.
     */
    @Test
    void anIdempotencyKeyOlderThanTheRetentionIsPrunedOnTheTick() throws Exception {
        insertIdempotencyKey("stale", Instant.now().minus(Duration.ofDays(2)), Instant.now().minusSeconds(1));
        insertIdempotencyKey("fresh", Instant.now().minus(Duration.ofHours(1)), Instant.now().plus(Duration.ofDays(1)));
        Engine engine = newEngine(
                nodeStore, List.of(), defaultRunnerRegistry(),
                settingsWithIdempotencyRetention(Duration.ofDays(1))
        );

        engine.start();
        try {
            Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(rawJdbcTemplate.queryForList(
                            "SELECT idempotency_key FROM mohs_idempotency",
                            String.class
                    ))
                            .containsExactly("fresh"));
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
    }

    /**
     * Zero is the opt-out, not "prune everything": the operator who sets it keeps every key, and the growth that comes with it.
     */
    @Test
    void aZeroRetentionKeepsEveryIdempotencyKey() throws Exception {
        insertIdempotencyKey("ancient", NOW.minus(Duration.ofDays(3650)), null);
        Engine engine = newEngine(
                nodeStore, List.of(), defaultRunnerRegistry(),
                settingsWithIdempotencyRetention(Duration.ZERO)
        );

        engine.start();
        try {
            // A heartbeat row proves a tick completed — the point at which the prune would have run
            Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(rawJdbcTemplate.queryForObject(
                            "SELECT COUNT(*) FROM mohs_nodes",
                            Integer.class
                    )).isPositive());
            assertThat(rawJdbcTemplate.queryForList("SELECT idempotency_key FROM mohs_idempotency", String.class))
                    .containsExactly("ancient");
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }
    }

    private EngineSettings settingsWithIdempotencyRetention(Duration retention) {
        return new EngineSettings(
                POLL_INTERVAL,
                POLL_INTERVAL,
                BATCH_SIZE,
                BATCH_SIZE,
                1,
                LEASE_TTL,
                null,
                EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                Duration.ZERO,
                Duration.ZERO
        );
    }

    private void insertIdempotencyKey(String key, Instant createdAt, @Nullable Instant expiresAt) {
        rawJdbcTemplate.update(
                """
                        INSERT INTO mohs_idempotency (job_key, idempotency_key, execution_id, created_at, expires_at, scheduled_at, actor)
                        VALUES ('welcome-email', ?, ?, ?, ?, ?, 'test')
                        """,
                key,
                "exec-" + key,
                JdbcTimestamps.toUtcLocalDateTime(createdAt),
                expiresAt == null ? null : JdbcTimestamps.toUtcLocalDateTime(expiresAt),
                JdbcTimestamps.toUtcLocalDateTime(createdAt)
        );
    }

    /**
     * The sweep's loop decision, pinned with a scripted store: passes CHAIN while any table comes
     * back full and STOP on the first pass that came back under the batch everywhere. The budget
     * path stays untested on purpose — forcing it would need an injected monotonic clock for no
     * decision the drained path does not already exercise; and retention left at {@code ZERO} never
     * constructs the cadence, which the constructor makes unrepresentable rather than testable.
     */
    @Test
    void historySweepChainsPassesUntilEveryTableComesBackUnderTheBatch() {
        Queue<HistoryStore.PrunedHistory> script = new ConcurrentLinkedQueue<>(List.of(
                new HistoryStore.PrunedHistory(1000, 1000),
                new HistoryStore.PrunedHistory(1000, 0),
                new HistoryStore.PrunedHistory(3, 1)
        ));
        List<Instant> cutoffs = new CopyOnWriteArrayList<>();
        HistoryStore scripted = mock(HistoryStore.class, delegatesTo(historyStore));
        doAnswer(invocation -> {
            cutoffs.add(invocation.getArgument(0));
            HistoryStore.PrunedHistory next = script.poll();
            return next != null ? next : new HistoryStore.PrunedHistory(0, 0);
        }).when(scripted).pruneHistoryBefore(any(), anyInt());
        Engine engine = assembleEngine(
                workQueue, leaseStore, scripted, nodeStore, List.of(),
                defaultRunnerRegistry(), settingsWithHistoryRetention(Duration.ofDays(30))
        );

        engine.start();
        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> cutoffs.size() >= 3);
        } finally {
            engine.stop(Duration.ofSeconds(5));
        }

        // Exactly three: the third pass ended the slot — a fourth call only comes on the next
        // hourly cadence, which this test never reaches.
        assertThat(cutoffs).hasSize(3);
        assertThat(script).isEmpty();
        assertThat(cutoffs).allSatisfy(cutoff -> assertThat(cutoff).isEqualTo(NOW.minus(Duration.ofDays(30))));
    }

    private EngineSettings settingsWithNodeLeaseTtl(Duration nodeLeaseTtl) {
        return new EngineSettings(
                POLL_INTERVAL,
                POLL_INTERVAL,
                BATCH_SIZE,
                BATCH_SIZE,
                1,
                nodeLeaseTtl,
                null,
                EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                Duration.ZERO,
                Duration.ZERO
        );
    }

    @Test
    void manualCancellationDoesNotDisableTheJobsTimeout() throws Exception {
        JobKey key = JobKey.of("welcome-email");
        ExecutionId id = ExecutionId.of("01991337-0000-7000-8000-00000000001c");
        jobStore.upsert(JobDefinition.of(
                key.value(), new OnDemandSpec(),
                JobOptions.defaults().withTimeout(Duration.ofSeconds(1)).withRetries(0),
                Misfire.IGNORE, false
        ));
        recordAndOffer(id.value(), key.value(), "hello", NOW.minusSeconds(1));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch manualObserved = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        handlerRegistry.register(
                key, (_, context) -> {
                    started.countDown();
                    while (!context.cancellationRequested()) {
                        Thread.sleep(1);
                    }
                    manualObserved.countDown();
                    try {
                        new CountDownLatch(1).await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException failure) {
                        interrupted.countDown();
                        throw failure;
                    }
                }, Object.class
        );
        Engine engine = newEngine(nodeStore, List.of());
        engine.start();
        try {
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(workQueue.cancel(id, NOW)).isTrue();
            assertThat(manualObserved.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(interrupted.await(
                    5,
                    TimeUnit.SECONDS
            )).as("timeout still interrupts after manual cancellation").isTrue();
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(stateOf(id.value())).isEqualTo(ExecutionState.CANCELLED));
        } finally {
            engine.stop(Duration.ofSeconds(1));
        }
    }

    @Test
    void failureOfTheLoopBecomesAnExplicitFailedStateAndCanBeStopped() {
        jobStore.upsert(JobDefinition.of(
                "broken-window",
                new OnDemandSpec(),
                JobOptions.defaults().withWindow("broken"),
                Misfire.IGNORE,
                false
        ));
        recordAndOffer("01991337-0000-7000-8000-00000000001c", "broken-window", "hello", NOW.minusSeconds(1));
        handlerRegistry.register(
                JobKey.of("broken-window"), (_, _) -> {
                }, Object.class
        );
        var windows = new ExecutionWindowRegistry(List.of(ExecutionWindow.named("broken")
                .exclude(_ -> {
                    throw new AssertionError("broken application predicate");
                }).build()));
        Engine engine = assembleEngine(
                jobStore, workQueue, leaseStore, historyStore, nodeStore, windows,
                List.of(), defaultRunnerRegistry(), settingsWithHistoryRetention(Duration.ZERO)
        );
        engine.start();
        try {
            // This test deliberately kills the coordinator; assert its lifecycle outcome instead
            // of letting Awaitility promote that expected uncaught Error to the test thread.
            await().dontCatchUncaughtExceptions().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(engine.state()).isEqualTo(EngineState.FAILED));
            assertThatThrownBy(engine::resume).isInstanceOf(IllegalStateException.class);
        } finally {
            engine.stop(Duration.ofSeconds(1));
        }
        assertThat(engine.state()).isEqualTo(EngineState.STOPPED);
    }

    @Test
    void reaperPublishesTheBatchItClosesAndRecordsTheTerminalAttempt() throws Exception {
        String id = "01991337-0000-7000-8000-00000000001c";
        String batchId = "01991337-0000-7000-8000-000000000080";
        jobStore.upsert(JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(0),
                Misfire.IGNORE,
                false
        ));
        seedOrphanedLease(id, "welcome-email", false);
        rawJdbcTemplate.update(
                "INSERT INTO mohs_batches (id, name, total, succeeded, failed, created_at) VALUES (?, 'recovery', 1, 0, 0, ?)",
                batchId,
                JdbcTimestamps.toUtcLocalDateTime(NOW)
        );
        rawJdbcTemplate.update("UPDATE mohs_execution SET batch_id = ? WHERE execution_id = ?", batchId, id);
        List<BatchCompleted> closed = new CopyOnWriteArrayList<>();
        var registry = new SimpleMeterRegistry();
        Engine engine = assembleEngine(
                jobStore, workQueue, leaseStore, historyStore, nodeStore,
                new ExecutionWindowRegistry(List.of()), List.of(event -> {
                    if (event instanceof BatchCompleted batch) {
                        closed.add(batch);
                    }
                }), defaultRunnerRegistry(), settingsWithHistoryRetention(Duration.ZERO), clock, registry
        );
        engine.start();
        try {
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(closed).hasSize(1));
        } finally {
            engine.stop(Duration.ofSeconds(1));
        }
        assertThat(closed.getFirst().batchId()).isEqualTo(batchId);
        assertThat(closed.getFirst().failed()).isEqualTo(1);
        assertThat(registry.get("mohs.attempt.total").tag("job", "welcome-email").tag(
                "outcome",
                "failed"
        ).counter().count()).isEqualTo(1);
        assertThat(registry.get("mohs.execution.total").tag("job", "welcome-email").tag(
                "outcome",
                "failed"
        ).counter().count()).isEqualTo(1);
    }

    @Test
    void idempotencyCleanupDrainsMoreThanOneBatchWithoutWaitingAnHour() {
        AtomicInteger calls = new AtomicInteger();
        HistoryStore scripted = mock(HistoryStore.class, delegatesTo(historyStore));
        doAnswer(_ -> calls.incrementAndGet() <= 3 ? 1000 : 7).when(scripted).pruneExpiredIdempotency();
        var registry = new SimpleMeterRegistry();
        Engine engine = assembleEngine(
                jobStore, workQueue, leaseStore, scripted, nodeStore,
                new ExecutionWindowRegistry(List.of()), List.of(), defaultRunnerRegistry(),
                settingsWithHistoryRetention(Duration.ZERO), clock, registry
        );
        engine.start();
        try {
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(calls.get()).isEqualTo(4));
        } finally {
            engine.stop(Duration.ofSeconds(1));
        }
        assertThat(registry.get("mohs.idempotency.pruned").counter().count()).isEqualTo(3007);
        assertThat(calls.get()).isEqualTo(4);
    }

    @Test
    void idempotencyCleanupYieldsItsBudgetAndResumesOnAShortCadence() {
        List<Long> calls = new CopyOnWriteArrayList<>();
        HistoryStore scripted = mock(HistoryStore.class, delegatesTo(historyStore));
        doAnswer(_ -> {
            calls.add(System.nanoTime());
            if (calls.size() == 1) {
                Thread.sleep(120); // a single bounded store operation outlasts this tick's 100 ms budget
                return 1000;
            }
            return 0;
        }).when(scripted).pruneExpiredIdempotency();
        Engine engine = assembleEngine(
                workQueue, leaseStore, scripted, nodeStore, List.of(),
                defaultRunnerRegistry(), settingsWithNodeLeaseTtl(Duration.ofMillis(400))
        );
        engine.start();
        try {
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(calls).hasSize(2));
            assertThat(calls.get(1) - calls.getFirst()).isGreaterThanOrEqualTo(Duration.ofSeconds(1).toNanos());
            assertThat(engine.state()).isEqualTo(EngineState.RUNNING);
        } finally {
            engine.stop(Duration.ofSeconds(1));
        }
    }

    private EngineSettings settingsWithHistoryRetention(Duration retention) {
        return new EngineSettings(
                POLL_INTERVAL,
                POLL_INTERVAL,
                BATCH_SIZE,
                BATCH_SIZE,
                1,
                LEASE_TTL,
                null,
                EngineSettings.DEFAULT_MISFIRE_THRESHOLD,
                retention,
                Duration.ZERO
        );
    }

    private WorkQueue retireAfterClaim(String jobKey) {
        WorkQueue retiring = mock(WorkQueue.class, delegatesTo(workQueue));
        doAnswer(invocation -> {
            List<WorkQueue.ClaimedWork> claimed = workQueue.claim(
                    invocation.getArgument(0), invocation.getArgument(1),
                    invocation.getArgument(2), invocation.getArgument(3), invocation.getArgument(4)
            );
            if (claimed.stream().anyMatch(work -> work.jobKey().value().equals(jobKey))) {
                jobStore.remove(JobKey.of(jobKey));
            }
            return claimed;
        }).when(retiring).claim(anyInt(), any(), anyInt(), any(), any());
        return retiring;
    }

}
