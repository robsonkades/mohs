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
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.h2.jdbcx.JdbcDataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.json.JsonMapper;
import io.mohs.core.EngineState;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.event.AttemptFailed;
import io.mohs.core.event.Cancelled;
import io.mohs.core.event.ExecutionEvent;
import io.mohs.core.event.ExecutionInterceptor;
import io.mohs.core.event.ExecutionListener;
import io.mohs.core.event.Failed;
import io.mohs.core.event.RetryScheduled;
import io.mohs.core.event.Started;
import io.mohs.core.event.Succeeded;
import io.mohs.core.execution.AttemptStart;
import io.mohs.core.execution.Execution;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.execution.ExecutionState;
import io.mohs.core.job.JobKey;
import io.mohs.core.schedule.IntervalSpec;
import io.mohs.core.schedule.Misfire;
import io.mohs.core.schedule.OnDemandSpec;
import io.mohs.store.jdbc.JdbcBatchStore;
import io.mohs.store.jdbc.JdbcHistoryStore;
import io.mohs.store.jdbc.JdbcJobStore;
import io.mohs.store.jdbc.JdbcLeaseStore;
import io.mohs.store.jdbc.JdbcTimestamps;
import io.mohs.store.jdbc.JdbcWorkQueue;
import io.mohs.store.jdbc.TestSessions;
import io.mohs.store.jdbc.TestWork;
import io.mohs.store.jdbc.delegate.H2JdbcDelegate;
import io.mohs.test.InputFixtures;
import io.mohs.test.MutableClock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

/**
 * {@link Dispatcher} against the real JDBC ports (H2): each outcome becomes a
 * {@link LeaseStore.CompletionResult} fenced by the {@link Dispatcher.Grant}'s ownership — the seeds'
 * ownership is born through the real path (history, queue, claim), so the tests' fence is the real one.
 */
class DispatcherTest {

    record Handler() {
    }

    private static final Instant NOW = Instant.parse("2026-08-14T12:00:00Z");
    private static final String NODE = "01991337-0000-7000-8000-000000000065";
    private final Map<String, String> claimTokens = new HashMap<>();
    private static final String FIXED_RETRY_POLICY = "fixed-test-backoff";

    private DataSource dataSource;
    private MutableClock clock;
    private JdbcTemplate rawJdbcTemplate;
    private JdbcJobStore jobStore;
    private JdbcHistoryStore historyStore;
    private JdbcWorkQueue workQueue;
    private JdbcLeaseStore leaseStore;
    private HandlerRegistry handlerRegistry;
    private RecordingListener listener;
    private AsyncTaskExecutor eventExecutor;

    @BeforeEach
    void setUp() {
        dataSource = freshH2DataSource();
        clock = new MutableClock(NOW, ZoneId.of("UTC"));
        rawJdbcTemplate = new JdbcTemplate(dataSource);
        jobStore = new JdbcJobStore(dataSource, clock, new H2JdbcDelegate());
        JdbcBatchStore batchStore = new JdbcBatchStore(dataSource, new H2JdbcDelegate());
        historyStore = new JdbcHistoryStore(dataSource, new H2JdbcDelegate());
        workQueue = new JdbcWorkQueue(dataSource, new H2JdbcDelegate());
        TestSessions.seed(
                dataSource,
                new H2JdbcDelegate(),
                NODE,
                EngineState.RUNNING,
                Duration.ofMinutes(5)
        );
        leaseStore = new JdbcLeaseStore(dataSource, new H2JdbcDelegate());
        handlerRegistry = new HandlerRegistry();
        listener = new RecordingListener();
        eventExecutor = MohsExecutors.ioBoundExecutor("mohs-events-test", 16);
    }

    private static DataSource freshH2DataSource() {
        JdbcDataSource h2 = new JdbcDataSource();
        h2.setURL("jdbc:h2:mem:dispatcher-test-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        h2.setUser("sa");
        h2.setPassword("");
        new ResourceDatabasePopulator(new ClassPathResource("schema-h2.sql")).execute(h2);
        return h2;
    }

    private Dispatcher newDispatcher(List<ExecutionInterceptor> interceptors) {
        return new Dispatcher(
                leaseStore, jobStore, handlerRegistry, clock, interceptors, List.of(listener), eventExecutor,
                new EngineMetrics(new SimpleMeterRegistry())
        );
    }

    /**
     * Tests of cancellation/rearming control the delay; the built-in jitter has its own coverage.
     */
    private Dispatcher newDispatcherWithRetryDelay(Duration delay) {
        RetryPolicyRegistry policies = new RetryPolicyRegistry(Map.of(
                FIXED_RETRY_POLICY,
                failure -> failure.failedAttempt() <= failure.retries() ? Optional.of(delay) : Optional.empty()
        ));
        return new Dispatcher(
                leaseStore, jobStore, handlerRegistry, clock, List.of(), List.of(listener), eventExecutor,
                new EngineMetrics(new SimpleMeterRegistry()), null, policies
        );
    }

    /**
     * The ownership the seeds' claim handed over — the same (NODE, EPOCH) fence as the written lease.
     */
    private Dispatcher.Grant grant(int attemptNumber) {
        return new Dispatcher.Grant(NODE, claimTokens.get("01991337-0000-7000-8000-00000000001c"), attemptNumber, NOW);
    }

    /**
     * With the {@link CompletionBatcher}, the completion becomes a group commit and the event goes out
     * AFTER the flush — the "publish only what became durable" guarantee crosses the batcher. The
     * batcher's own mechanics live in {@link CompletionBatcherTest}; here it is only the dispatcher's
     * wiring.
     */
    @Test
    void dispatchThroughTheBatcherCompletesAndPublishesAfterTheFlush() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );
        CompletionBatcher batcher = new CompletionBatcher(leaseStore, 1, Duration.ofMillis(5));
        batcher.start();
        try {
            new Dispatcher(
                    leaseStore, jobStore, handlerRegistry, clock, List.of(), List.of(listener), eventExecutor,
                    new EngineMetrics(new SimpleMeterRegistry()), batcher
            )
                    .dispatch(
                            execution,
                            onDemand("welcome-email"),
                            InputFixtures.encode(execution.jobKey(), "hello"),
                            grant(1)
                    );

            assertThat(listener.awaitEvent(Succeeded.class)).isNotNull();
            assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
        } finally {
            batcher.close();
        }
    }

    /**
     * History, queue and claim — the ownership is born through the real path, with the (NODE, EPOCH) fence.
     */
    private Execution seedRunningExecution(String id, String jobKey) {
        return seedRunningExecution(id, jobKey, 1, "test");
    }

    private Execution seedRunningExecution(String id, String jobKey, int attempt, String actor) {
        if (jobStore.find(JobKey.of(jobKey)).isEmpty()) {
            jobStore.upsert(JobDefinition.of(
                    jobKey,
                    new OnDemandSpec(),
                    JobOptions.defaults(),
                    Misfire.IGNORE,
                    false
            ));
        }
        rawJdbcTemplate.update(
                """
                        INSERT INTO mohs_execution (execution_id, job_key, state, scheduled_at, created_at, actor, payload, input_contract)
                        VALUES (?, ?, 'PENDING', ?, ?, ?, '{}', 'java.lang.Object')
                        """,
                id,
                jobKey,
                JdbcTimestamps.toUtcLocalDateTime(NOW),
                JdbcTimestamps.toUtcLocalDateTime(NOW),
                actor
        );
        TestWork.ready(
                dataSource,
                new H2JdbcDelegate(),
                List.of(new WorkQueue.ReadyEntry(
                        ExecutionId.of(id),
                        JobKey.of(jobKey),
                        0,
                        20,
                        attempt,
                        NOW.minusSeconds(1)
                ))
        );
        workQueue.claim(0, NODE, 10, List.of(), NOW).forEach(work -> claimTokens.put(
                work.executionId().value(),
                work.claimToken()
        ));
        return historyStore.find(ExecutionId.of(id), NOW).orElseThrow();
    }

    /**
     * The derived read model's state: advisory plus lease plus queue, exactly what the public API sees.
     */
    private ExecutionState stateOf(String id) {
        return historyStore.find(ExecutionId.of(id), clock.instant()).orElseThrow().state();
    }

    /**
     * A job with no retry budget, declared: the tests using this helper measure the TERMINAL path — the
     * first failure is already the outcome. The counterpart with a budget builds its own definition
     * ({@code retries(2)} in {@link #failureWithRemainingBudgetSchedulesARetryWithBackoff}). Inheriting the
     * budget from the product's default would make these tests change path with every policy revision.
     */
    private static JobDefinition onDemand(String jobKey) {
        return JobDefinition.of(
                jobKey,
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(0),
                Misfire.IGNORE,
                false
        );
    }

    /**
     * Full jitter includes zero: a retry is waiting only while its visibility is in the future.
     */
    @Test
    void failureWithRemainingBudgetSchedulesARetryWithBackoff() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        JobDefinition definition = JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(2),
                Misfire.IGNORE,
                false
        );
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    throw new IllegalStateException("boom");
                }, Object.class
        );

        newDispatcher(List.of()).dispatch(
                execution,
                definition,
                InputFixtures.encode(execution.jobKey(), "hello"),
                grant(1)
        );

        Execution found = historyStore.find(ExecutionId.of("01991337-0000-7000-8000-00000000001c"), NOW).orElseThrow();
        assertThat(found.lastAttempt()).isPresent();
        assertThat(found.lastAttempt().orElseThrow().outcome()).isEqualTo(ExecutionState.FAILED);
        // The rebirth landed in the queue: attempt 2, visible after the backoff
        Instant retryVisibleAt = JdbcTimestamps.fromUtcLocalDateTime(rawJdbcTemplate.queryForObject(
                "SELECT visible_at FROM mohs_work WHERE work_state = 'READY' AND  execution_id = '01991337-0000-7000-8000-00000000001c'",
                LocalDateTime.class
        ));
        assertThat(rawJdbcTemplate.queryForObject(
                "SELECT attempt FROM mohs_work WHERE work_state = 'READY' AND  execution_id = '01991337-0000-7000-8000-00000000001c'",
                Integer.class
        )).isEqualTo(2);
        assertThat(retryVisibleAt).isBetween(NOW, NOW.plusSeconds(1));
        assertThat(found.state()).isEqualTo(
                retryVisibleAt.isAfter(NOW) ? ExecutionState.RETRY_WAITING : ExecutionState.ENQUEUED);

        RetryScheduled retryScheduled = listener.awaitEvent(RetryScheduled.class);
        assertThat(retryScheduled.nextAttempt()).isEqualTo(2);
        assertThat(retryScheduled.retryAt()).isEqualTo(retryVisibleAt);
        listener.awaitEvent(AttemptFailed.class);
        assertThat(listener.events().stream().filter(AttemptFailed.class::isInstance)).hasSize(1);
        assertThat(listener.events().stream().filter(Failed.class::isInstance)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"0, ENQUEUED", "1, RETRY_WAITING"})
    void retryVisibilityAtNowAndOneMillisecondLaterHasTheExpectedState(long delayMillis, ExecutionState expected)
            throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        JobDefinition definition = JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(1).withRetryPolicy(FIXED_RETRY_POLICY),
                Misfire.IGNORE,
                false
        );
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    throw new IllegalStateException("boom");
                }, Object.class
        );

        newDispatcherWithRetryDelay(Duration.ofMillis(delayMillis)).dispatch(
                execution,
                definition,
                InputFixtures.encode(execution.jobKey(), "hello"),
                grant(1)
        );

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(expected);
        RetryScheduled scheduled = listener.awaitEvent(RetryScheduled.class);
        assertThat(scheduled.retryAt()).isEqualTo(NOW.plusMillis(delayMillis));
        assertThat(scheduled.nextAttempt()).isEqualTo(2);
    }

    /**
     * The budget's last attempt failing is a terminal FAILED with Failed(exhausted=true) — the attemptNumber came from the lease, not from counting.
     */
    @Test
    void failureOnTheLastBudgetedAttemptFailsTerminally() throws Exception {
        Execution execution = seedRunningExecutionWithPriorFailedAttempt(
                "01991337-0000-7000-8000-00000000001c",
                "welcome-email"
        );
        JobDefinition definition = JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(1),
                Misfire.IGNORE,
                false
        );
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    throw new IllegalStateException("boom again");
                }, Object.class
        );

        newDispatcher(List.of()).dispatch(
                execution,
                definition,
                InputFixtures.encode(execution.jobKey(), "hello"),
                grant(2)
        );

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.FAILED);
        Failed event = listener.awaitEvent(Failed.class);
        assertThat(event.attempt()).isEqualTo(2);
        assertThat(event.attemptsExhausted()).isTrue();
    }

    /**
     * Terminal by nature, not by budget: a pre-dispatch failure publishes Failed(exhausted=false) — the field answers Failed's Javadoc question, it does not inherit the neighbouring path's value.
     */
    @Test
    void failBeforeDispatchPublishesFailedWithoutTheExhaustedFlag() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");

        newDispatcher(List.of()).failBeforeDispatch(
                execution,
                null,
                new IllegalStateException("payload could not be read"),
                grant(1)
        );

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.FAILED);
        Failed event = listener.awaitEvent(Failed.class);
        assertThat(event.attemptsExhausted()).isFalse();
    }

    /**
     * A terminal completion of a scheduler occurrence on a fixed-delay job rearms the chain — the execution's end plus the interval.
     */
    @Test
    void terminalCompletionOfASchedulerOccurrenceRearmsTheAfterFinishChain() {
        JobDefinition definition = JobDefinition.of(
                "poll",
                new IntervalSpec(Duration.ofMinutes(5), true),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        );
        jobStore.upsert(definition);
        Execution execution = seedRunningExecution(
                "01991337-0000-7000-8000-00000000001c",
                "poll",
                1,
                Execution.SCHEDULER_ACTOR
        );
        rawJdbcTemplate.update(
                "UPDATE mohs_execution SET origin = 'SCHEDULED', schedule_revision = ? WHERE execution_id = ?",
                jobStore.find(JobKey.of("poll")).orElseThrow().scheduleRevision(), execution.id().value()
        );
        disarmTrigger("poll"); // NULL-until-finish: the firing disarmed the trigger
        handlerRegistry.register(
                JobKey.of("poll"), (payload, ctx) -> {
                }, Object.class
        );

        newDispatcher(List.of()).dispatch(
                execution,
                definition,
                InputFixtures.encode(execution.jobKey(), "hello"),
                grant(1)
        );

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
        assertThat(nextFireAtOf("poll")).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
    }

    /**
     * A manual execution of a fixed-delay job is not the chain — completing does not rearm.
     */
    @Test
    void terminalCompletionOfAManualExecutionDoesNotRearmTheChain() {
        JobDefinition definition = JobDefinition.of(
                "poll",
                new IntervalSpec(Duration.ofMinutes(5), true),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        );
        jobStore.upsert(definition);
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "poll", 1, "api:user");
        disarmTrigger("poll");
        handlerRegistry.register(
                JobKey.of("poll"), (payload, ctx) -> {
                }, Object.class
        );

        newDispatcher(List.of()).dispatch(
                execution,
                definition,
                InputFixtures.encode(execution.jobKey(), "hello"),
                grant(1)
        );

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
        assertThat(nextFireAtOf("poll")).isNull();
    }

    /**
     * A failure with budget does not rearm — the chain stays alive through the retry; the rearm comes from the retry's terminal completion.
     */
    @Test
    void aBudgetedFailureOfASchedulerOccurrenceDoesNotRearm() throws Exception {
        JobDefinition definition = JobDefinition.of(
                "poll",
                new IntervalSpec(Duration.ofMinutes(5), true),
                JobOptions.defaults().withRetries(2).withRetryPolicy(FIXED_RETRY_POLICY),
                Misfire.IGNORE,
                false
        );
        jobStore.upsert(definition);
        Execution execution = seedRunningExecution(
                "01991337-0000-7000-8000-00000000001c",
                "poll",
                1,
                Execution.SCHEDULER_ACTOR
        );
        rawJdbcTemplate.update(
                "UPDATE mohs_execution SET origin = 'SCHEDULED', schedule_revision = ? WHERE execution_id = ?",
                jobStore.find(JobKey.of("poll")).orElseThrow().scheduleRevision(), execution.id().value()
        );
        disarmTrigger("poll");
        handlerRegistry.register(
                JobKey.of("poll"), (payload, ctx) -> {
                    throw new IllegalStateException("boom");
                }, Object.class
        );

        newDispatcherWithRetryDelay(Duration.ofSeconds(1)).dispatch(
                execution,
                definition,
                InputFixtures.encode(execution.jobKey(), "hello"),
                grant(1)
        );

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.RETRY_WAITING);
        assertThat(listener.awaitEvent(RetryScheduled.class).retryAt()).isEqualTo(NOW.plusSeconds(1));
        assertThat(nextFireAtOf("poll")).isNull();
    }

    private void disarmTrigger(String jobKey) {
        rawJdbcTemplate.update("UPDATE mohs_job_definitions SET next_fire_at = NULL WHERE job_key = ?", jobKey);
    }

    private @Nullable Instant nextFireAtOf(String jobKey) {
        LocalDateTime stored = rawJdbcTemplate.queryForObject(
                "SELECT next_fire_at FROM mohs_job_definitions WHERE job_key = ?", LocalDateTime.class, jobKey);
        return stored == null ? null : JdbcTimestamps.fromUtcLocalDateTime(stored);
    }

    /**
     * A second attempt: one FAILED attempt already recorded plus the attempt-2 queue entry — the claim hands over the lease with attempt_number 2.
     */
    private Execution seedRunningExecutionWithPriorFailedAttempt(String id, String jobKey) {
        jobStore.upsert(JobDefinition.of(
                jobKey,
                new OnDemandSpec(),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        ));
        rawJdbcTemplate.update(
                """
                        INSERT INTO mohs_execution (execution_id, job_key, state, scheduled_at, created_at, actor, payload, input_contract)
                        VALUES (?, ?, 'PENDING', ?, ?, 'test', '{}', 'java.lang.Object')
                        """, id, jobKey, JdbcTimestamps.toUtcLocalDateTime(NOW), JdbcTimestamps.toUtcLocalDateTime(NOW)
        );
        rawJdbcTemplate.update(
                """
                        UPDATE mohs_execution SET last_attempt_number = 1, last_attempt_node_id = '01991337-0000-7000-8000-000000000065',
                            last_attempt_started_at = ?, last_attempt_finished_at = ?, last_attempt_outcome = 'FAILED',
                            last_attempt_error_type = 'java.lang.IllegalStateException', last_attempt_error = 'boom'
                        WHERE execution_id = ?
                        """,
                JdbcTimestamps.toUtcLocalDateTime(NOW.minusSeconds(10)),
                JdbcTimestamps.toUtcLocalDateTime(NOW.minusSeconds(9)),
                id
        );
        TestWork.ready(
                dataSource,
                new H2JdbcDelegate(),
                List.of(new WorkQueue.ReadyEntry(ExecutionId.of(id), JobKey.of(jobKey), 0, 20, 2, NOW.minusSeconds(1)))
        );
        workQueue.claim(0, NODE, 10, List.of(), NOW).forEach(work -> claimTokens.put(
                work.executionId().value(),
                work.claimToken()
        ));
        return historyStore.find(ExecutionId.of(id), NOW).orElseThrow();
    }

    @Test
    void dispatchInvokesTheHandlerAndRecordsSuccess() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        List<Object> received = new CopyOnWriteArrayList<>();
        handlerRegistry.register(JobKey.of("welcome-email"), (payload, ctx) -> received.add(payload), Object.class);

        newDispatcher(List.of()).dispatch(
                execution,
                onDemand("welcome-email"),
                InputFixtures.encode(execution.jobKey(), "hello"),
                grant(1)
        );

        assertThat(received).containsExactly("hello");
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
        Execution found = historyStore.find(ExecutionId.of("01991337-0000-7000-8000-00000000001c"), NOW).orElseThrow();
        assertThat(found.lastAttempt()).isPresent();
        assertThat(found.lastAttempt().orElseThrow().outcome()).isEqualTo(ExecutionState.SUCCEEDED);
        assertThat(listener.awaitEvent(Succeeded.class)).isNotNull();
    }

    /**
     * Past the ceiling the message is data, not an error: the row keeps the head and says how much was cut.
     */
    @Test
    void anOversizedErrorMessageIsCutAtTheCeilingWithTheTailAccounted() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        String oversized = "x".repeat(Dispatcher.MAX_ERROR_LENGTH + 1_000);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    throw new IllegalStateException(oversized);
                }, Object.class
        );

        newDispatcher(List.of()).dispatch(
                execution,
                onDemand("welcome-email"),
                InputFixtures.encode(execution.jobKey(), "hello"),
                grant(1)
        );

        String stored = historyStore.find(
                ExecutionId.of("01991337-0000-7000-8000-00000000001c"),
                NOW
        ).orElseThrow().lastAttempt().orElseThrow().error();
        assertThat(stored).startsWith("x".repeat(Dispatcher.MAX_ERROR_LENGTH)).endsWith("… [truncated 1000 chars]");
        assertThat(stored.length()).isLessThan(oversized.length());
    }

    /**
     * The cut never lands inside a surrogate pair: the head loses one char rather than end in half an emoji.
     */
    @Test
    void anOversizedErrorMessageNeverEndsInHalfASurrogatePair() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        String pairStraddlingTheCeiling = "x".repeat(Dispatcher.MAX_ERROR_LENGTH - 1) + "😀" + "y".repeat(10);
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    throw new IllegalStateException(pairStraddlingTheCeiling);
                }, Object.class
        );

        newDispatcher(List.of()).dispatch(
                execution,
                onDemand("welcome-email"),
                InputFixtures.encode(execution.jobKey(), "hello"),
                grant(1)
        );

        String stored = historyStore.find(
                ExecutionId.of("01991337-0000-7000-8000-00000000001c"),
                NOW
        ).orElseThrow().lastAttempt().orElseThrow().error();
        assertThat(stored).isEqualTo("x".repeat(Dispatcher.MAX_ERROR_LENGTH - 1) + "… [truncated 12 chars]");
        assertThat(stored.chars().noneMatch(c -> Character.isSurrogate((char) c))).isTrue();
    }

    @Test
    void dispatchRecordsTerminalFailureWhenHandlerThrows() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    throw new IllegalStateException("boom");
                }, Object.class
        );

        newDispatcher(List.of()).dispatch(
                execution,
                onDemand("welcome-email"),
                InputFixtures.encode(execution.jobKey(), "hello"),
                grant(1)
        );

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.FAILED);
        Execution found = historyStore.find(ExecutionId.of("01991337-0000-7000-8000-00000000001c"), NOW).orElseThrow();
        assertThat(found.lastAttempt().orElseThrow().outcome()).isEqualTo(ExecutionState.FAILED);
        assertThat(found.lastAttempt().orElseThrow().error()).isEqualTo("boom");
        Failed event = listener.awaitEvent(Failed.class);
        assertThat(event.attemptsExhausted()).isTrue();
        assertThat(event.error()).hasMessage("boom");
    }

    @Test
    void dispatchFailsTerminallyWhenNoHandlerIsRegistered() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");

        newDispatcher(List.of()).dispatch(
                execution,
                onDemand("welcome-email"),
                InputFixtures.encode(execution.jobKey(), "hello"),
                grant(1)
        );

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.FAILED);
        Execution found = historyStore.find(ExecutionId.of("01991337-0000-7000-8000-00000000001c"), NOW).orElseThrow();
        assertThat(found.lastAttempt().orElseThrow().error()).contains("no handler registered").contains("welcome-email");
        // Nothing ran, so nothing started: Started means "the handler is about to run"
        listener.awaitEvent(Failed.class);
        assertThat(listener.events()).noneMatch(Started.class::isInstance);
    }

    /**
     * ExecutionInterceptor's own Javadoc: its exception IS an attempt failure, treated exactly like a handler's.
     */
    @Test
    void interceptorExceptionCountsAsAttemptFailure() {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );
        ExecutionInterceptor failingInterceptor = (ctx, chain) -> {
            throw new RuntimeException("interceptor blew up");
        };

        newDispatcher(List.of(failingInterceptor)).dispatch(
                execution,
                onDemand("welcome-email"),
                InputFixtures.encode(execution.jobKey(), "hello"),
                grant(1)
        );

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.FAILED);
        Execution found = historyStore.find(ExecutionId.of("01991337-0000-7000-8000-00000000001c"), NOW).orElseThrow();
        assertThat(found.lastAttempt().orElseThrow().error()).isEqualTo("interceptor blew up");
    }

    @Test
    void interceptorsRunInOrderAroundTheHandler() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        List<String> order = new ArrayList<>();
        handlerRegistry.register(JobKey.of("welcome-email"), (payload, ctx) -> order.add("handler"), Object.class);
        ExecutionInterceptor first = (ctx, chain) -> {
            order.add("first-before");
            chain.proceed();
            order.add("first-after");
        };
        ExecutionInterceptor second = (ctx, chain) -> {
            order.add("second-before");
            chain.proceed();
            order.add("second-after");
        };

        newDispatcher(List.of(first, second)).dispatch(
                execution,
                onDemand("welcome-email"),
                InputFixtures.encode(execution.jobKey(), "hello"),
                grant(1)
        );

        assertThat(order).containsExactly("first-before", "second-before", "handler", "second-after", "first-after");
    }

    @Test
    void listenerExceptionNeverAffectsTheOutcome() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, Object.class
        );
        ExecutionListener throwingListener = event -> {
            throw new RuntimeException("listener blew up");
        };
        Dispatcher dispatcher = new Dispatcher(
                leaseStore, jobStore, handlerRegistry, clock, List.of(),
                List.of(throwingListener, listener), eventExecutor, new EngineMetrics(new SimpleMeterRegistry())
        );

        dispatcher.dispatch(
                execution,
                onDemand("welcome-email"),
                InputFixtures.encode(execution.jobKey(), "hello"),
                grant(1)
        );

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
        assertThat(listener.awaitEvent(Succeeded.class)).isNotNull();
    }

    /**
     * A MANUAL signal plus an abnormal exit is a terminal CANCELLED with a Cancelled event — a cancel beats the budget (rescheduling what the operator ordered stopped would contradict the order).
     */
    @Test
    void manualCancellationMapsAnAbnormalExitToCancelledWithoutRetry() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        JobDefinition definition = JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(5),
                Misfire.IGNORE,
                false
        );
        CancellationSignal signal = new CancellationSignal();
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    signal.requestCancellation(CancellationSignal.Reason.MANUAL, false);
                    assertThat(ctx.cancellationRequested()).isTrue();
                    throw new IllegalStateException("stopping at the operator's request");
                }, Object.class
        );

        newDispatcher(List.of()).dispatch(
                execution,
                definition,
                InputFixtures.encode(execution.jobKey(), "hello"),
                signal,
                grant(1)
        );

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.CANCELLED);
        Cancelled cancelled = listener.awaitEvent(Cancelled.class);
        assertThat(cancelled.attempt()).isEqualTo(1);
    }

    /**
     * A TIMEOUT signal reclassifies the failure with a timeout cause and keeps the budget — and the thread exits clean (a pending interrupt never survives the dispatch).
     */
    @Test
    void timeoutSignalMapsTheFailureToTimeoutCauseAndKeepsTheRetryBudget() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        JobDefinition definition = JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(1).withTimeout(Duration.ofMinutes(5)).withRetryPolicy(
                        FIXED_RETRY_POLICY),
                Misfire.IGNORE,
                false
        );
        CancellationSignal signal = new CancellationSignal();
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    signal.requestCancellation(CancellationSignal.Reason.TIMEOUT, true);
                    throw new InterruptedException("interrupted mid-await");
                }, Object.class
        );

        newDispatcherWithRetryDelay(Duration.ofSeconds(1)).dispatch(
                execution,
                definition,
                InputFixtures.encode(execution.jobKey(), "hello"),
                signal,
                grant(1)
        );

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.RETRY_WAITING);
        assertThat(listener.awaitEvent(RetryScheduled.class).retryAt()).isEqualTo(NOW.plusSeconds(1));
        AttemptFailed failed = listener.awaitEvent(AttemptFailed.class);
        assertThat(failed.error().getMessage()).contains("exceeded job timeout PT5M");
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }

    /**
     * A SHUTDOWN signal reclassifies with a NodeShutdown cause and follows the normal retry — honest at-least-once even during shutdown.
     */
    @Test
    void shutdownSignalMapsTheFailureToNodeShutdownCause() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        CancellationSignal signal = new CancellationSignal();
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                    signal.requestCancellation(CancellationSignal.Reason.SHUTDOWN, true);
                    throw new InterruptedException("interrupted by drain escalation");
                }, Object.class
        );

        newDispatcher(List.of()).dispatch(
                execution,
                onDemand("welcome-email"),
                InputFixtures.encode(execution.jobKey(), "hello"),
                signal,
                grant(1)
        );

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.FAILED);
        Failed failed = listener.awaitEvent(Failed.class);
        assertThat(failed.error().getMessage()).contains("node shutdown");
    }

    /**
     * A normal return with the signal raised is SUCCEEDED — the work finished; recording anything else would lie and would schedule a duplicate.
     */
    @Test
    void aHandlerThatFinishesDespiteTheSignalSucceeds() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        CancellationSignal signal = new CancellationSignal();
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) ->
                        signal.requestCancellation(CancellationSignal.Reason.MANUAL, false), Object.class
        );

        newDispatcher(List.of()).dispatch(
                execution,
                onDemand("welcome-email"),
                InputFixtures.encode(execution.jobKey(), "hello"),
                signal,
                grant(1)
        );

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.SUCCEEDED);
        listener.awaitEvent(Succeeded.class);
    }

    /**
     * A failure of the success WRITE is not a handler failure — it propagates (the Engine logs it and the
     * lease stays up for the reaper, indistinguishable from a crash before completion) rather than being
     * reclassified by the signal (a CANCELLED for finished work) or by the budget (a FAILED and retry
     * fabricating a duplicate).
     */
    @Test
    void aFailingSuccessWriteIsNeverReclassifiedBySignalOrBudget() {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        CancellationSignal signal = new CancellationSignal();
        handlerRegistry.register(
                JobKey.of("welcome-email"), (payload, ctx) ->
                        signal.requestCancellation(CancellationSignal.Reason.MANUAL, false), Object.class
        );
        LeaseStore blinkingStore = mock(LeaseStore.class, delegatesTo(leaseStore));
        doThrow(new RuntimeException("simulated database error on the success write")).when(blinkingStore).complete(any());
        Dispatcher dispatcher = new Dispatcher(
                blinkingStore, jobStore, handlerRegistry, clock, List.of(), List.of(listener),
                eventExecutor, new EngineMetrics(new SimpleMeterRegistry())
        );

        assertThatThrownBy(() -> dispatcher.dispatch(
                execution,
                onDemand("welcome-email"),
                InputFixtures.encode(execution.jobKey(), "hello"),
                signal,
                grant(1)
        ))
                .hasMessageContaining("simulated database error");

        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.RUNNING);
    }

    /**
     * The pre-start check: MANUAL already raised when the task leaves the queue — the handler does not even run, and the operator's order is honoured without spending CPU.
     */
    @Test
    void aManualSignalRaisedBeforeTheHandlerStartsSkipsTheHandlerAndCancels() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        CancellationSignal signal = new CancellationSignal();
        signal.requestCancellation(CancellationSignal.Reason.MANUAL, false);
        AtomicBoolean handlerRan = new AtomicBoolean();
        handlerRegistry.register(JobKey.of("welcome-email"), (payload, ctx) -> handlerRan.set(true), Object.class);

        newDispatcher(List.of()).dispatch(
                execution,
                onDemand("welcome-email"),
                InputFixtures.encode(execution.jobKey(), "hello"),
                signal,
                grant(1)
        );

        assertThat(handlerRan).isFalse();
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.CANCELLED);
        listener.awaitEvent(Cancelled.class);
        assertThat(listener.events()).as("a cancellation before the start publishes no Started").noneMatch(Started.class::isInstance);
        assertThat(historyStore.find(execution.id(), NOW).orElseThrow().lastStartedAttempt()).isNull();
        assertThat(jobStore.find(execution.jobKey()).orElseThrow().lastExecution()).isNull();
    }

    @Test
    void anAcquiredTaskWaitingInTheRunnerHasNoStartUntilItActuallyLeavesTheQueue() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        var occupied = new CountDownLatch(1);
        var releaseQueue = new CountDownLatch(1);
        var entered = new CountDownLatch(1);
        var releaseHandler = new CountDownLatch(1);
        handlerRegistry.register(
                execution.jobKey(), (_, _) -> {
                    entered.countDown();
                    if (!releaseHandler.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("handler not released");
                    }
                }, Object.class
        );
        var worker = Executors.newSingleThreadExecutor();
        try {
            var blocker = worker.submit(() -> {
                occupied.countDown();
                if (!releaseQueue.await(5, TimeUnit.SECONDS)) {
                    throw new AssertionError("queue not released");
                }
                return null;
            });
            assertThat(occupied.await(5, TimeUnit.SECONDS)).isTrue();
            var invocation = worker.submit(() -> newDispatcher(List.of()).dispatch(
                    execution, onDemand("welcome-email"),
                    InputFixtures.encode(execution.jobKey(), "hello"), grant(1)
            ));
            assertThat(historyStore.find(execution.id(), NOW).orElseThrow().lastStartedAttempt()).isNull();
            assertThat(jobStore.find(execution.jobKey()).orElseThrow().lastExecution()).isNull();
            releaseQueue.countDown();
            blocker.get(5, TimeUnit.SECONDS);
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            var running = historyStore.find(execution.id(), NOW).orElseThrow();
            assertThat(running.lastStartedAttempt()).isEqualTo(new AttemptStart(1, NOW));
            assertThat(running.lastAttempt()).isEmpty();
            assertThat(jobStore.find(execution.jobKey()).orElseThrow().lastExecution().executionId()).isEqualTo(
                    execution.id());
            releaseHandler.countDown();
            invocation.get(5, TimeUnit.SECONDS);
        } finally {
            releaseQueue.countDown();
            releaseHandler.countDown();
            worker.shutdownNow();
            assertThat(worker.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    /**
     * The pre-start check: SHUTDOWN on a queued task — work not done fails NodeShutdown without running and becomes a clean retry on another node (not starting new work is the first step of a graceful shutdown).
     */
    @Test
    void aShutdownSignalRaisedBeforeTheHandlerStartsSkipsTheHandlerAndFollowsTheBudget() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        JobDefinition definition = JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(1).withRetryPolicy(FIXED_RETRY_POLICY),
                Misfire.IGNORE,
                false
        );
        CancellationSignal signal = new CancellationSignal();
        signal.requestCancellation(CancellationSignal.Reason.SHUTDOWN, true);
        AtomicBoolean handlerRan = new AtomicBoolean();
        handlerRegistry.register(JobKey.of("welcome-email"), (payload, ctx) -> handlerRan.set(true), Object.class);

        newDispatcherWithRetryDelay(Duration.ofSeconds(1)).dispatch(
                execution,
                definition,
                InputFixtures.encode(execution.jobKey(), "hello"),
                signal,
                grant(1)
        );

        assertThat(handlerRan).isFalse();
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.RETRY_WAITING);
        assertThat(listener.awaitEvent(RetryScheduled.class).retryAt()).isEqualTo(NOW.plusSeconds(1));
        AttemptFailed failed = listener.awaitEvent(AttemptFailed.class);
        assertThat(failed.error().getMessage()).contains("before attempt 1 started");
    }

    @Test
    void aCancellationAcceptedWhileTheFailureIsBufferedPublishesTheDurableOutcome() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        var definition = JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(1),
                Misfire.IGNORE,
                false
        );
        handlerRegistry.register(
                execution.jobKey(), (payload, ctx) -> {
                    throw new IllegalStateException("buffered failure");
                }, Object.class
        );
        var registry = new SimpleMeterRegistry();
        try (var batcher = new CompletionBatcher(leaseStore, 100, Duration.ofMinutes(5))) {
            // Deliberately start no flusher: close is the controlled flush boundary.
            new Dispatcher(
                    leaseStore, jobStore, handlerRegistry, clock, List.of(), List.of(listener), eventExecutor,
                    new EngineMetrics(registry), batcher
            ).dispatch(execution, definition, InputFixtures.encode(execution.jobKey(), "hello"), grant(1));
            assertThat(workQueue.cancel(execution.id(), NOW)).isTrue();
        }
        listener.awaitEvent(Cancelled.class);
        assertThat(listener.events()).noneMatch(RetryScheduled.class::isInstance).noneMatch(AttemptFailed.class::isInstance);
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.CANCELLED);
        assertThat(registry.get("mohs.execution.total").tag("outcome", "cancelled").counter().count()).isEqualTo(1);
        assertThat(registry.find("mohs.attempt.total").tag("outcome", "failed").counter()).isNull();
    }

    @Test
    void retirementDuringBufferedCompletionPublishesTerminalFailureWithoutRetry() throws Exception {
        Execution execution = seedRunningExecution("01991337-0000-7000-8000-00000000001c", "welcome-email");
        var definition = JobDefinition.of(
                "welcome-email",
                new OnDemandSpec(),
                JobOptions.defaults().withRetries(1),
                Misfire.IGNORE,
                false
        );
        handlerRegistry.register(
                execution.jobKey(), (payload, ctx) -> {
                    throw new IllegalStateException("buffered failure");
                }, Object.class
        );
        var registry = new SimpleMeterRegistry();
        try (var batcher = new CompletionBatcher(leaseStore, 100, Duration.ofMinutes(5))) {
            new Dispatcher(
                    leaseStore, jobStore, handlerRegistry, clock, List.of(), List.of(listener), eventExecutor,
                    new EngineMetrics(registry), batcher
            ).dispatch(execution, definition, InputFixtures.encode(execution.jobKey(), "hello"), grant(1));
            jobStore.remove(execution.jobKey());
        }
        assertThat(listener.awaitEvent(Failed.class).attemptsExhausted()).isFalse();
        assertThat(listener.events()).noneMatch(RetryScheduled.class::isInstance).noneMatch(AttemptFailed.class::isInstance);
        assertThat(stateOf("01991337-0000-7000-8000-00000000001c")).isEqualTo(ExecutionState.FAILED);
        assertThat(registry.get("mohs.execution.total").tag("outcome", "failed").counter().count()).isEqualTo(1);
    }

    private static final class RecordingListener implements ExecutionListener {
        private final List<ExecutionEvent> events = new CopyOnWriteArrayList<>();

        @Override
        public void on(ExecutionEvent event) {
            events.add(event);
        }

        <T extends ExecutionEvent> T awaitEvent(Class<T> type) throws InterruptedException {
            await().atMost(5, TimeUnit.SECONDS).untilAsserted(() ->
                    assertThat(events).as(
                            "event of type %s within timeout",
                            type.getSimpleName()
                    ).anyMatch(type::isInstance));
            return events.stream().filter(type::isInstance).map(type::cast).findFirst()
                    .orElseThrow(() -> new AssertionError("no event of type " + type + " among " + events));
        }

        List<ExecutionEvent> events() {
            return events;
        }
    }
}
