/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import io.mohs.core.execution.ExecutionId;
import io.mohs.core.execution.ExecutionState;
import io.mohs.core.job.JobKey;
import io.mohs.engine.LeaseStore;
import io.mohs.rest.execution.ExecutionResponse;
import io.mohs.rest.execution.ExecutionSummaryResponse;
import org.junit.jupiter.api.Test;

import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.BLOCKS;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.SAMPLES;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.measure;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Opt-in admission, job-read and completed-execution budgets for the execution-context protocol.
 */
class ExecutionContextPerformanceScenario {
    private static final String HISTORICAL_RUNNER = "historical-io";

    @Test
    void measureFencedAdmissionOnAHotJobWithRetainedHistory() throws Exception {
        try (var workload = AttemptStartWorkload.open()) {
            var started = workload.measureStartsAndJobReads(
                    Duration.ofMinutes(30),
                    ExecutionContextPerformanceScenario::request
            );
            completeFailedAttempts(started);
            var history = new JdbcHistoryStore(started.measured(), workload.delegate());
            var sortedHistory = started.historyIds().stream()
                    .sorted(Comparator.comparing(ExecutionId::value))
                    .toList();
            ExecutionId cursor = sortedHistory.get(5_000);
            measureExecutionReads(started, history, cursor);
            captureExecutionPlans(workload, started, cursor);
        }
    }

    private static void completeFailedAttempts(AttemptStartWorkload.StartedJobs started) {
        var failures = started.requests().subList(0, 100).stream().map(request -> new LeaseStore.CompletionResult(
                request.executionId(),
                request.jobKey(),
                request.nodeId(),
                request.claimToken(),
                request.attemptNumber(),
                request.startedAt(),
                started.now().plusSeconds(2),
                ExecutionState.FAILED,
                "FixtureError",
                "failure detail ".repeat(1_000),
                null
        )).toList();
        var completions = started.leases().complete(failures);
        assertThat(completions.values()).hasSize(100).allSatisfy(result -> assertThat(result.owned()).isTrue());
    }

    private static void measureExecutionReads(
            AttemptStartWorkload.StartedJobs started,
            JdbcHistoryStore history,
            ExecutionId cursor
    ) throws Exception {
        var measured = started.measured();
        var mapper = started.mapper();
        var requests = started.requests();
        var job = requests.getFirst().jobKey();
        Instant now = started.now();
        for (int callers : new int[]{1, 4}) {
            for (int block = 0; block <= BLOCKS; block++) {
                for (String filter : List.of("all-8", "all-20", "job", "running", "failed", "range", "cursor")) {
                    int limit = filter.equals("all-20") ? 20 : 8;
                    measure(
                            measured, "executions-" + filter + "-json", block, SAMPLES, callers, 0, _ -> {
                                var jobFilter = filter.equals("job") ? job : null;
                                var state = filter.equals("running") ? ExecutionState.RUNNING
                                        : filter.equals("failed") ? ExecutionState.FAILED : null;
                                var rows = history.findPage(
                                        jobFilter,
                                        state,
                                        filter.equals("range") ? now.minusSeconds(1) : null,
                                        filter.equals("range") ? now.plusSeconds(1) : null,
                                        filter.equals("cursor") ? cursor : null,
                                        limit,
                                        now.plusSeconds(3)
                                );
                                assertThat(rows).hasSize(limit);
                                var summaries = rows.stream().map(ExecutionSummaryResponse::from).toList();
                                assertThat(mapper.writeValueAsBytes(summaries).length).isBetween(100, 30_000);
                            }
                    );
                }
                measure(
                        measured, "execution-detail-json", block, SAMPLES, callers, 0, i -> {
                            var detail = history.find(
                                    requests.get(i % 100).executionId(),
                                    now.plusSeconds(3)
                            ).orElseThrow();
                            assertThat(mapper.writeValueAsBytes(ExecutionResponse.from(detail)).length).isGreaterThan(
                                    10_000);
                        }
                );
            }
        }
    }

    private static void captureExecutionPlans(
            AttemptStartWorkload workload,
            AttemptStartWorkload.StartedJobs started,
            ExecutionId cursor
    ) throws Exception {
        var delegate = workload.delegate();
        Instant now = started.now();
        var params = workload.planParameters(started, HISTORICAL_RUNNER)
                .addValue("limit", 20L, Types.BIGINT)
                .addValue("now", delegate.splitTimestamp(now))
                .addValue("from", delegate.splitTimestamp(now.minusSeconds(1)))
                .addValue("to", delegate.splitTimestamp(now.plusSeconds(1)))
                .addValue("cursor", cursor.value())
                .addValue("status", "FAILED");
        var queries = workload.startQueries();
        queries.put("execution-detail", delegate.findExecutionById());
        queries.put("execution-page-all", delegate.findExecutionPage(""));
        queries.put("execution-page-job", delegate.findExecutionPage("WHERE e.job_key = :jobKey\n"));
        queries.put("execution-page-running", delegate.findExecutionPage("WHERE w.work_state = 'LEASED'\n"));
        queries.put("execution-page-failed", delegate.findExecutionPage("WHERE e.state = :status\n"));
        String scheduleRange = "WHERE e.scheduled_at >= :from AND e.scheduled_at < :to\n";
        queries.put("execution-page-range", delegate.findExecutionPage(scheduleRange));
        queries.put("execution-page-cursor", delegate.findExecutionPage("WHERE e.execution_id < :cursor\n"));
        workload.capturePlans(queries, params);
    }

    private static LeaseStore.StartRequest request(
            ExecutionId id,
            JobKey job,
            String node,
            String token,
            int attempt,
            Instant at
    ) {
        try {
            var constructor = LeaseStore.StartRequest.class.getConstructor(
                    ExecutionId.class,
                    JobKey.class,
                    String.class,
                    String.class,
                    int.class,
                    Instant.class,
                    String.class
            );
            return constructor.newInstance(id, job, node, token, attempt, at, HISTORICAL_RUNNER);
        } catch (NoSuchMethodException baseline) {
            if (!System.getProperty("mohs.perf.label", "").startsWith("baseline")) {
                throw new IllegalStateException(baseline);
            }
            return new LeaseStore.StartRequest(id, job, node, token, attempt, at);
        } catch (ReflectiveOperationException invalid) {
            throw new IllegalStateException(invalid);
        }
    }
}
