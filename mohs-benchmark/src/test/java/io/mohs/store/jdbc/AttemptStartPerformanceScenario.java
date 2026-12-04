/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import com.zaxxer.hikari.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import io.mohs.core.*;
import io.mohs.core.definition.*;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.job.JobKey;
import io.mohs.core.schedule.*;
import io.mohs.engine.*;
import io.mohs.store.jdbc.delegate.*;
import io.mohs.test.TestIds;
import io.mohs.rest.job.JobResponse;
import tools.jackson.databind.json.JsonMapper;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Opt-in new-operation budget and primary-key plans, independently of the comparative dashboard load. */
class AttemptStartPerformanceScenario {
    @Test
    void measureFencedAdmissionOnAHotJobWithRetainedHistory() throws Exception {
        String backend = System.getProperty("mohs.scenario.backend", "h2");
        Files.createDirectories(OUTPUT);
        Files.writeString(OUTPUT.resolve("measurements.csv"),
                "cell,block,samples,callers,payload_bytes,elapsed_ms,ops_s,p50_ms,p95_ms,p99_ms,jdbc_exec_op,borrows_op,borrow_us_op,caller_alloc_bytes_op,process_cpu_ms,gc_count,gc_ms\n");
        DataSource raw;
        JdbcDelegate delegate;
        if (backend.equals("h2")) {
            raw = new DriverManagerDataSource("jdbc:h2:mem:starts;DB_CLOSE_DELAY=-1", "sa", "");
            new ResourceDatabasePopulator(new ClassPathResource("schema-h2.sql")).execute(raw);
            delegate = new H2JdbcDelegate();
        } else {
            raw = ScenarioBackend.current().freshSchema();
            delegate = ScenarioBackend.current().delegate();
        }
        var config = new HikariConfig();
        config.setDataSource(raw);
        config.setMaximumPoolSize(8);
        config.setMinimumIdle(8);
        config.setConnectionTimeout(3_000);
        try (var pool = new HikariDataSource(config)) {
            var measured = new PerformanceDataSource(pool);
            var leases = new JdbcLeaseStore(measured, delegate);
            var job = JobKey.of("start-hot-job");
            Instant now = TimePrecision.observed(Instant.now().minusSeconds(1));
            var jobs = new JdbcJobStore(pool, Clock.systemUTC(), delegate);
            jobs.upsert(JobDefinition.of(job.value(), new OnDemandSpec(), JobOptions.defaults(), Misfire.IGNORE, false));
            var richKeys = IntStream.range(0, 1_000).mapToObj(i -> JobKey.of("started-job-" + i)).toList();
            var richOptions = JobOptions.defaults().withName("Conciliação de contas")
                    .withDescription("Confere pagamentos e atualiza o fechamento financeiro. ".repeat(3)).withOwner("Operações financeiras");
            for (var key : richKeys) jobs.upsert(JobDefinition.of(key.value(), new OnDemandSpec(), richOptions, Misfire.IGNORE, false));
            String node = TestIds.value("start-node");
            TestSessions.seed(pool, delegate, node, EngineState.RUNNING, Duration.ofMinutes(5));
            int count = SAMPLES * (BLOCKS + 1) * 2;
            // History volume does not enter the job read; each mutation and fence is by primary key.
            var ids = IntStream.range(0, 10_000).mapToObj(i -> ExecutionId.of(TestIds.value("start-" + i))).toList();
            TestWork.history(pool, delegate, ids.stream().map(id -> new SubmissionStore.NewExecution(id, job, 0, 20,
                    now, now, "benchmark", null, null, new JobPayload("{}", "java.lang.Object"), SubmissionStore.Origin.MANUAL, null)).toList());
            var seed = new NamedParameterJdbcTemplate(pool);
            seed.update("UPDATE mohs_execution SET state = 'CANCELLED', finished_at = :now",
                    new MapSqlParameterSource("now", delegate.splitTimestamp(now)));
            for (var chunk : JdbcSupport.chunksOf(ids.subList(0, count).stream().map(ExecutionId::value).toList())) {
                seed.update("UPDATE mohs_execution SET state = 'PENDING', finished_at = NULL WHERE execution_id IN (:ids)",
                        new MapSqlParameterSource("ids", chunk));
            }
            TestWork.ready(pool, delegate, ids.subList(0, count).stream()
                    .map(id -> new WorkQueue.ReadyEntry(id, job, 0, 20, 1, now)).toList());
            var requests = new ArrayList<LeaseStore.StartRequest>();
            var queue = new JdbcWorkQueue(pool, delegate);
            while (requests.size() < count) {
                var claims = queue.claim(0, node, 200, List.of(), now);
                assertThat(claims).isNotEmpty();
                for (var claim : claims) requests.add(new LeaseStore.StartRequest(claim.executionId(), job, node,
                        claim.claimToken(), claim.attemptNumber(), now.plusNanos(requests.size() * 1_000L)));
            }
            JobMetadataPerformanceScenario.environment(pool);
            Path environment = OUTPUT.resolve("environment.txt");
            Files.writeString(environment, Files.readString(environment).replace("\njobs=" + JobMetadataPerformanceScenario.JOBS + "\n", "\njobs=1001\n"));
            Files.writeString(OUTPUT.resolve("scenario.txt"), "jobs=1001\nhistoryRowsBeforeStarts=10000\nhistoryRowsAtReadPhase=11000\nleasedRowsBeforeStarts=" + count
                    + "\nleasedRowsAtReadPhase=" + (count + richKeys.size())
                    + "\nfixture=raw history; unused rows are terminal cancellations\n");
            int offset = 0;
            for (int callers : new int[] {1, 4}) for (int block = 0; block <= BLOCKS; block++) {
                int start = offset;
                measure(measured, "attempt-start", block, SAMPLES, callers, 0, i ->
                        assertThat(leases.start(requests.get(start + i)).outcome()).isEqualTo(LeaseStore.StartOutcome.STARTED));
                offset += SAMPLES;
            }
            assertThat(jobs.find(job).orElseThrow().lastExecution()).isNotNull();
            // Absolute read budgets also cover fully populated starts, not just the nullable expansion.
            var richHistory = richKeys.stream().map(key -> new SubmissionStore.NewExecution(
                    ExecutionId.of(TestIds.value(key.value())), key, 0, 20, now, now, "benchmark", null, null,
                    new JobPayload("{}", "java.lang.Object"), SubmissionStore.Origin.MANUAL, null)).toList();
            TestWork.history(pool, delegate, richHistory);
            TestWork.ready(pool, delegate, richHistory.stream().map(e -> new WorkQueue.ReadyEntry(e.executionId(), e.jobKey(), 0, 20, 1, now)).toList());
            int admitted = 0;
            while (admitted < richKeys.size()) {
                var claims = queue.claim(0, node, 200, List.of(), now);
                assertThat(claims).isNotEmpty();
                for (var claim : claims) {
                    assertThat(leases.start(new LeaseStore.StartRequest(claim.executionId(), claim.jobKey(), node,
                            claim.claimToken(), claim.attemptNumber(), now)).outcome()).isEqualTo(LeaseStore.StartOutcome.STARTED);
                    admitted++;
                }
            }
            var reads = new JdbcJobStore(measured, Clock.systemUTC(), delegate);
            var mapper = JsonMapper.builder().build();
            try (var rows = reads.findAll()) {
                assertThat(rows.toList()).hasSize(1_001).allSatisfy(r -> assertThat(r.lastExecution()).isNotNull());
            }
            for (int callers : new int[] {1, 4}) for (int block = 0; block <= BLOCKS; block++) {
                measure(measured, "jobs-list-started-json", block, SAMPLES, callers, 0, _ -> {
                    try (var rows = reads.findAll()) {
                        var response = rows.map(AttemptStartPerformanceScenario::response).toList();
                        assertThat(response).hasSize(1_001);
                        assertThat(mapper.writeValueAsBytes(response).length).isGreaterThan(100);
                    }
                });
                measure(measured, "job-detail-started-json", block, SAMPLES, callers, 0, i ->
                        assertThat(mapper.writeValueAsBytes(response(reads.find(richKeys.get(i % richKeys.size())).orElseThrow())).length).isGreaterThan(100));
            }
            try (var rows = reads.findAll()) {
                Files.writeString(OUTPUT.resolve("json-bytes.txt"), "list=" + mapper.writeValueAsBytes(rows.map(AttemptStartPerformanceScenario::response).toList()).length + "\n");
            }
            Path plans = OUTPUT.resolve("plans");
            Files.createDirectories(plans);
            var first = requests.getFirst();
            var params = new MapSqlParameterSource("executionId", first.executionId().value())
                    .addValue("jobKey", job.value()).addValue("claimToken", first.claimToken())
                    .addValue("attempt", first.attemptNumber()).addValue("startedAt", delegate.splitTimestamp(now.plusSeconds(1)))
                    .addValue("retired", false).addValue("nodeId", node).addValue("runner", null);
            var queries = new LinkedHashMap<String, String>();
            queries.put("start-node-lock", delegate.lockNode());
            queries.put("start-job-lock", delegate.lockBindingOwner());
            queries.put("start-work-lock", delegate.lockAttemptStart());
            queries.put("start-clock", delegate.nowQuery());
            queries.put("start-idempotency", "SELECT started_at FROM mohs_execution WHERE execution_id = :executionId AND started_claim_token = :claimToken");
            queries.put("start-history-write", delegate.recordAttemptStart());
            queries.put("start-job-write", delegate.recordJobStart());
            queries.put("job-detail-with-history", delegate.findJobByKey());
            for (var entry : queries.entrySet()) {
                String sql = entry.getValue();
                if (backend.equals("sqlserver") && sql.equals("SELECT SYSUTCDATETIME()")) {
                    // This table-free scalar returned no STATISTICS XML in the measured driver path.
                    // Consume and retain it explicitly; all table access still requires an actual plan.
                    var value = new NamedParameterJdbcTemplate(pool).queryForObject(sql, params, java.time.LocalDateTime.class);
                    assertThat(value).isNotNull();
                    Files.writeString(plans.resolve(entry.getKey() + ".sql"), sql);
                    Files.writeString(plans.resolve(entry.getKey() + ".txt"), "Table-free scalar; no XML plan returned by this driver path. Value consumed: " + value + "\nIncluded in the seven statements per timed start.\n");
                } else if (backend.equals("h2") || (backend.equals("mysql") && sql.startsWith("UPDATE"))) {
                    String prefix = backend.equals("h2") ? "EXPLAIN ANALYZE " : "EXPLAIN FORMAT=JSON ";
                    var lines = new NamedParameterJdbcTemplate(pool).query(prefix + sql, params, (rs, _) -> rs.getString(1));
                    Files.writeString(plans.resolve(entry.getKey() + ".sql"), sql);
                    Files.writeString(plans.resolve(entry.getKey() + ".txt"), String.join("\n", lines));
                } else BindingQueryPlanScenario.capture(pool, ScenarioBackend.current(), plans, entry.getKey(), sql, params);
            }
        }
    }

    private static JobResponse response(StoredJob stored) {
        return JobResponse.from(new JobSnapshot(stored.definition(), stored.paused(), stored.nextFireAt(), stored.lastExecution()));
    }
}
