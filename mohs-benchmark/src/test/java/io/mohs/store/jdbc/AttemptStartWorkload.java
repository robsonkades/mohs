/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import javax.sql.DataSource;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.mohs.core.EngineState;
import io.mohs.core.JobSnapshot;
import io.mohs.core.TimePrecision;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.job.JobKey;
import io.mohs.core.schedule.Misfire;
import io.mohs.core.schedule.OnDemandSpec;
import io.mohs.engine.JobPayload;
import io.mohs.engine.LeaseStore;
import io.mohs.engine.StoredJob;
import io.mohs.engine.SubmissionStore;
import io.mohs.engine.WorkQueue;
import io.mohs.rest.job.JobResponse;
import io.mohs.store.jdbc.delegate.H2JdbcDelegate;
import io.mohs.store.jdbc.delegate.JdbcDelegate;
import io.mohs.test.TestIds;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.json.JsonMapper;

import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.BLOCKS;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.OUTPUT;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.SAMPLES;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.measure;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Database and workload shared by the attempt-start and execution-context measurements.
 */
record AttemptStartWorkload(String backend, HikariDataSource pool, JdbcDelegate delegate) implements AutoCloseable {
    @FunctionalInterface
    interface RequestFactory {
        LeaseStore.StartRequest create(ExecutionId id, JobKey job, String node, String token, int attempt, Instant at);
    }

    record StartedJobs(
            Instant now,
            List<ExecutionId> historyIds,
            List<LeaseStore.StartRequest> requests,
            PerformanceDataSource measured,
            JdbcLeaseStore leases,
            JsonMapper mapper
    ) {
    }

    static AttemptStartWorkload open() throws Exception {
        String backend = System.getProperty("mohs.scenario.backend", "h2");
        Files.createDirectories(OUTPUT);
        Files.writeString(
                OUTPUT.resolve("measurements.csv"),
                "cell,block,samples,callers,payload_bytes,elapsed_ms,ops_s,p50_ms,p95_ms,p99_ms,"
                        + "jdbc_exec_op,borrows_op,borrow_us_op,caller_alloc_bytes_op,process_cpu_ms,gc_count,gc_ms\n"
        );
        DataSource raw;
        JdbcDelegate delegate;
        if (backend.equals("h2")) {
            raw = new DriverManagerDataSource("jdbc:h2:mem:starts;DB_CLOSE_DELAY=-1", "sa", "");
            new ResourceDatabasePopulator(new ClassPathResource("schema-h2.sql")).execute(raw);
            delegate = new H2JdbcDelegate();
        } else {
            var scenarioBackend = ScenarioBackend.current();
            raw = scenarioBackend.freshSchema();
            delegate = scenarioBackend.delegate();
        }
        var config = new HikariConfig();
        config.setDataSource(raw);
        config.setMaximumPoolSize(8);
        config.setMinimumIdle(8);
        config.setConnectionTimeout(3_000);
        return new AttemptStartWorkload(backend, new HikariDataSource(config), delegate);
    }

    StartedJobs measureStartsAndJobReads(Duration sessionLifetime, RequestFactory factory) throws Exception {
        var measured = new PerformanceDataSource(pool);
        var leases = new JdbcLeaseStore(measured, delegate);
        var hotJob = JobKey.of("start-hot-job");
        Instant now = TimePrecision.observed(Instant.now().minusSeconds(1));
        var jobs = new JdbcJobStore(pool, Clock.systemUTC(), delegate);
        List<JobKey> richKeys = seedJobs(jobs, hotJob);
        int count = SAMPLES * (BLOCKS + 1) * 2;
        List<ExecutionId> ids = seedHotJobHistory(hotJob, now, count);

        // The node's lease covers claims and starts. Loading history can take minutes on MySQL.
        String node = TestIds.value("start-node");
        TestSessions.seed(pool, delegate, node, EngineState.RUNNING, sessionLifetime);
        var queue = new JdbcWorkQueue(pool, delegate);
        var requests = new ArrayList<LeaseStore.StartRequest>();
        while (requests.size() < count) {
            var claims = queue.claim(0, node, 200, List.of(), now);
            assertThat(claims).isNotEmpty();
            for (var claim : claims) {
                Instant at = now.plusNanos(requests.size() * 1_000L);
                requests.add(factory.create(
                        claim.executionId(),
                        hotJob,
                        node,
                        claim.claimToken(),
                        claim.attemptNumber(),
                        at
                ));
            }
        }
        recordPopulation(count, richKeys.size());
        measureStarts(measured, leases, requests);
        assertThat(jobs.find(hotJob).orElseThrow().lastExecution()).isNotNull();

        startRichJobs(queue, leases, richKeys, node, now, factory);
        var reads = new JdbcJobStore(measured, Clock.systemUTC(), delegate);
        var mapper = JsonMapper.builder().build();
        measureJobReads(measured, reads, richKeys, mapper);
        return new StartedJobs(now, ids, requests, measured, leases, mapper);
    }

    private static List<JobKey> seedJobs(JdbcJobStore jobs, JobKey hotJob) {
        jobs.upsert(JobDefinition.of(hotJob.value(), new OnDemandSpec(), JobOptions.defaults(), Misfire.IGNORE, false));
        var richKeys = IntStream.range(0, 1_000).mapToObj(i -> JobKey.of("started-job-" + i)).toList();
        var options = JobOptions.defaults()
                .withName("Conciliação de contas")
                .withDescription("Confere pagamentos e atualiza o fechamento financeiro. ".repeat(3))
                .withOwner("Operações financeiras");
        for (var key : richKeys) {
            jobs.upsert(JobDefinition.of(key.value(), new OnDemandSpec(), options, Misfire.IGNORE, false));
        }
        return richKeys;
    }

    private List<ExecutionId> seedHotJobHistory(JobKey job, Instant now, int count) {
        var ids = IntStream.range(0, 10_000).mapToObj(i -> ExecutionId.of(TestIds.value("start-" + i))).toList();
        TestWork.history(pool, delegate, ids.stream().map(id -> execution(id, job, now)).toList());
        var seed = new NamedParameterJdbcTemplate(pool);
        seed.update(
                "UPDATE mohs_execution SET state = 'CANCELLED', finished_at = :now",
                new MapSqlParameterSource("now", delegate.splitTimestamp(now))
        );
        var pending = ids.subList(0, count);
        for (var chunk : JdbcSupport.chunksOf(pending.stream().map(ExecutionId::value).toList())) {
            seed.update(
                    "UPDATE mohs_execution SET state = 'PENDING', finished_at = NULL WHERE execution_id IN (:ids)",
                    new MapSqlParameterSource("ids", chunk)
            );
        }
        TestWork.ready(
                pool,
                delegate,
                pending.stream().map(id -> new WorkQueue.ReadyEntry(id, job, 0, 20, 1, now)).toList()
        );
        return ids;
    }

    private static SubmissionStore.NewExecution execution(ExecutionId id, JobKey job, Instant now) {
        return new SubmissionStore.NewExecution(
                id,
                job,
                0,
                20,
                now,
                now,
                "benchmark",
                null,
                null,
                new JobPayload("{}", "java.lang.Object"),
                SubmissionStore.Origin.MANUAL,
                null
        );
    }

    private void recordPopulation(int count, int richJobs) throws Exception {
        JobMetadataPerformanceScenario.environment(pool);
        Path environment = OUTPUT.resolve("environment.txt");
        String original = Files.readString(environment);
        Files.writeString(
                environment,
                original.replace("\njobs=" + JobMetadataPerformanceScenario.JOBS + "\n", "\njobs=1001\n")
        );
        Files.writeString(
                OUTPUT.resolve("scenario.txt"),
                "jobs=1001\nhistoryRowsBeforeStarts=10000\nhistoryRowsAtReadPhase=11000\nleasedRowsBeforeStarts=" + count
                        + "\nleasedRowsAtReadPhase=" + (count + richJobs)
                        + "\nfixture=raw history; unused rows are terminal cancellations\n"
        );
    }

    private static void measureStarts(PerformanceDataSource measured, JdbcLeaseStore leases,
            List<LeaseStore.StartRequest> requests) throws Exception {
        int offset = 0;
        for (int callers : new int[]{1, 4}) {
            for (int block = 0; block <= BLOCKS; block++) {
                int start = offset;
                measure(
                        measured, "attempt-start", block, SAMPLES, callers, 0, i -> {
                            var outcome = leases.start(requests.get(start + i)).outcome();
                            assertThat(outcome).isEqualTo(LeaseStore.StartOutcome.STARTED);
                        }
                );
                offset += SAMPLES;
            }
        }
    }

    private void startRichJobs(JdbcWorkQueue queue, JdbcLeaseStore leases, List<JobKey> richKeys,
            String node, Instant now, RequestFactory factory) {
        var history = richKeys.stream().map(key -> execution(
                ExecutionId.of(TestIds.value(key.value())),
                key,
                now
        )).toList();
        TestWork.history(pool, delegate, history);
        var entries = history.stream().map(e -> new WorkQueue.ReadyEntry(
                e.executionId(),
                e.jobKey(),
                0,
                20,
                1,
                now
        )).toList();
        TestWork.ready(pool, delegate, entries);
        int admitted = 0;
        while (admitted < richKeys.size()) {
            var claims = queue.claim(0, node, 200, List.of(), now);
            assertThat(claims).isNotEmpty();
            for (var claim : claims) {
                var request = factory.create(
                        claim.executionId(),
                        claim.jobKey(),
                        node,
                        claim.claimToken(),
                        claim.attemptNumber(),
                        now
                );
                assertThat(leases.start(request).outcome()).isEqualTo(LeaseStore.StartOutcome.STARTED);
                admitted++;
            }
        }
    }

    private static void measureJobReads(PerformanceDataSource measured, JdbcJobStore reads,
            List<JobKey> richKeys, JsonMapper mapper) throws Exception {
        try (var rows = reads.findAll()) {
            assertThat(rows.toList()).hasSize(1_001).allSatisfy(r -> assertThat(r.lastExecution()).isNotNull());
        }
        for (int callers : new int[]{1, 4}) {
            for (int block = 0; block <= BLOCKS; block++) {
                measure(
                        measured, "jobs-list-started-json", block, SAMPLES, callers, 0, _ -> {
                            try (var rows = reads.findAll()) {
                                var response = rows.map(AttemptStartWorkload::response).toList();
                                assertThat(response).hasSize(1_001);
                                assertThat(mapper.writeValueAsBytes(response).length).isGreaterThan(100);
                            }
                        }
                );
                measure(
                        measured, "job-detail-started-json", block, SAMPLES, callers, 0, i -> {
                            var row = reads.find(richKeys.get(i % richKeys.size())).orElseThrow();
                            assertThat(mapper.writeValueAsBytes(response(row)).length).isGreaterThan(100);
                        }
                );
            }
        }
        try (var rows = reads.findAll()) {
            int size = mapper.writeValueAsBytes(rows.map(AttemptStartWorkload::response).toList()).length;
            Files.writeString(OUTPUT.resolve("json-bytes.txt"), "list=" + size + "\n");
        }
    }

    private static JobResponse response(StoredJob stored) {
        return JobResponse.from(new JobSnapshot(
                stored.definition(), stored.paused(), stored.nextFireAt(), stored.lastExecution()
        ));
    }

    MapSqlParameterSource planParameters(StartedJobs started, @Nullable String runner) {
        var first = started.requests().getFirst();
        return new MapSqlParameterSource("executionId", first.executionId().value())
                .addValue("jobKey", first.jobKey().value())
                .addValue("claimToken", first.claimToken())
                .addValue("attempt", first.attemptNumber())
                .addValue("startedAt", delegate.splitTimestamp(started.now().plusSeconds(1)))
                .addValue("retired", false)
                .addValue("nodeId", first.nodeId())
                .addValue("runner", runner);
    }

    Map<String, String> startQueries() {
        var queries = new LinkedHashMap<String, String>();
        queries.put("start-node-lock", delegate.lockNode());
        queries.put("start-job-lock", delegate.lockBindingOwner());
        queries.put("start-work-lock", delegate.lockAttemptStart());
        queries.put("start-clock", delegate.nowQuery());
        queries.put(
                "start-idempotency",
                "SELECT started_at FROM mohs_execution WHERE execution_id = :executionId AND started_claim_token = :claimToken"
        );
        queries.put("start-history-write", delegate.recordAttemptStart());
        queries.put("start-job-write", delegate.recordJobStart());
        queries.put("job-detail-with-history", delegate.findJobByKey());
        return queries;
    }

    void capturePlans(Map<String, String> queries, MapSqlParameterSource params) throws Exception {
        Path plans = Files.createDirectories(OUTPUT.resolve("plans"));
        for (var entry : queries.entrySet()) {
            String name = entry.getKey();
            String sql = entry.getValue();
            if (backend.equals("sqlserver") && sql.equals("SELECT SYSUTCDATETIME()")) {
                var value = new NamedParameterJdbcTemplate(pool).queryForObject(sql, params, LocalDateTime.class);
                assertThat(value).isNotNull();
                Files.writeString(plans.resolve(name + ".sql"), sql);
                Files.writeString(
                        plans.resolve(name + ".txt"),
                        "Table-free scalar; no XML plan returned by this driver path. Value consumed: " + value
                                + "\nIncluded in the seven statements per timed start.\n"
                );
            } else if (backend.equals("h2") || (backend.equals("mysql") && sql.startsWith("UPDATE"))) {
                String prefix = backend.equals("h2") ? "EXPLAIN ANALYZE " : "EXPLAIN FORMAT=JSON ";
                var lines = new NamedParameterJdbcTemplate(pool).query(
                        prefix + sql,
                        params,
                        (rs, _) -> rs.getString(1)
                );
                Files.writeString(plans.resolve(name + ".sql"), sql);
                Files.writeString(plans.resolve(name + ".txt"), String.join("\n", lines));
            } else {
                BindingQueryPlanScenario.capture(pool, ScenarioBackend.current(), plans, name, sql, params);
            }
        }
    }

    @Override
    public void close() {
        pool.close();
    }
}
