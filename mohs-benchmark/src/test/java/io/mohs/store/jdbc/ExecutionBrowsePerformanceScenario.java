/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.execution.ExecutionState;
import io.mohs.core.job.JobKey;
import io.mohs.core.schedule.Misfire;
import io.mohs.core.schedule.OnDemandSpec;
import io.mohs.engine.JobPayload;
import io.mohs.engine.SubmissionStore;
import io.mohs.rest.execution.ExecutionResponse;
import io.mohs.rest.execution.ExecutionSummaryResponse;
import io.mohs.store.jdbc.delegate.H2JdbcDelegate;
import io.mohs.store.jdbc.delegate.JdbcDelegate;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.BLOCKS;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.OUTPUT;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.SAMPLES;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.measure;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Frozen baseline-compatible harness: reflection is resolved once, outside measured calls.
 */
class ExecutionBrowsePerformanceScenario {
    @Test
    void measureCohortAndBoundedMaterialization() throws Exception {
        String backend = System.getProperty("mohs.scenario.backend", "h2");
        Files.createDirectories(OUTPUT);
        Files.writeString(
                OUTPUT.resolve("measurements.csv"),
                "cell,block,samples,callers,payload_bytes,elapsed_ms,ops_s,p50_ms,p95_ms,p99_ms,jdbc_exec_op,borrows_op,borrow_us_op,caller_alloc_bytes_op,process_cpu_ms,gc_count,gc_ms\n"
        );
        DataSource raw;
        JdbcDelegate delegate;
        if (backend.equals("h2")) {
            raw = new DriverManagerDataSource("jdbc:h2:mem:browse;DB_CLOSE_DELAY=-1", "sa", "");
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
        try (var pool = new HikariDataSource(config); var diagnostics = new ExecutionBrowseDiagnostics(pool, backend)) {
            var measured = new PerformanceDataSource(diagnostics);
            var history = new JdbcHistoryStore(measured, delegate);
            var jobs = new JdbcJobStore(pool, Clock.systemUTC(), delegate);
            Instant now = Instant.parse("2026-11-17T12:00:00Z");
            var keys = IntStream.range(0, 200).mapToObj(i -> JobKey.of("browse-job-" + i)).toList();
            for (var key : keys) {
                jobs.upsert(JobDefinition.of(
                        key.value(),
                        new OnDemandSpec(),
                        JobOptions.defaults().withName("Conciliação de contas " + key.value()),
                        Misfire.IGNORE,
                        false
                ));
            }
            var ids = IntStream.range(0, 10_000).mapToObj(i -> ExecutionId.of("01991337-0000-7000-8000-%012x".formatted(
                    i))).toList();
            TestWork.history(
                    pool, delegate, IntStream.range(0, ids.size()).mapToObj(i -> new SubmissionStore.NewExecution(
                            ids.get(i),
                            keys.get(i % keys.size()),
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
                    )).toList()
            );
            var jdbc = new NamedParameterJdbcTemplate(pool);
            var params = new MapSqlParameterSource("now", delegate.splitTimestamp(now)).addValue(
                    "token",
                    ids.getFirst().value()
            );
            jdbc.update(
                    "UPDATE mohs_execution SET state = 'SUCCEEDED', finished_at = :now, started_at = :now, started_attempt = 1, started_claim_token = :token, started_context_token = :token, started_runner = 'historical-io', started_node_id = :token, last_claim_token = :token, last_attempt_number = 1, last_attempt_node_id = :token, last_attempt_started_at = :now, last_attempt_finished_at = :now, last_attempt_outcome = 'SUCCEEDED'",
                    params
            );
            for (var chunk : JdbcSupport.chunksOf(IntStream.range(
                    0,
                    ids.size()
            ).filter(i -> i % 5 == 0).mapToObj(i -> ids.get(i).value()).toList())) {
                jdbc.update(
                        "UPDATE mohs_execution SET state = 'FAILED', last_attempt_outcome = 'FAILED', last_attempt_error = :error WHERE execution_id IN (:ids)",
                        new MapSqlParameterSource("ids", chunk).addValue("error", "failure detail ".repeat(1_000))
                );
            }
            JobMetadataPerformanceScenario.environment(pool);
            Files.writeString(
                    OUTPUT.resolve("scenario.txt"),
                    "jobs=200\nhistoryRows=10000\nfailed=2000\nactive=0\nfixture=completed with historical runners\n"
            );
            var mapper = JsonMapper.builder().build();
            BrowseAccess browse = BrowseAccess.create(history);
            var queries = new LinkedHashMap<String, Object>();
            if (browse != null) {
                queries.put("browse-desc", browse.query(null, null, null, null, "", "DESC", null));
                queries.put("browse-asc", browse.query(null, null, null, null, "", "ASC", null));
                queries.put("browse-name", browse.query(null, null, null, null, "CONCILIACAO", "DESC", null));
                queries.put("browse-runner", browse.query(null, null, null, null, "historical-io", "DESC", null));
                queries.put("browse-id", browse.query(null, null, null, null, ids.getFirst().value(), "DESC", null));
                queries.put("browse-none", browse.query(null, null, null, null, "not-present", "DESC", null));
                queries.put("browse-job", browse.query(keys.getFirst(), null, null, null, "", "DESC", null));
                queries.put("browse-failed", browse.query(null, ExecutionState.FAILED, null, null, "", "DESC", null));
                queries.put("browse-range", browse.query(null, null, now, now.plusSeconds(1), "", "DESC", null));
                Object first = browse.read(queries.get("browse-desc"), now);
                String cursor = (String) first.getClass().getMethod("nextCursor").invoke(first);
                queries.put("browse-cursor", browse.query(null, null, null, null, "", "DESC", cursor));
            }
            Set<String> selected = new HashSet<>(Arrays.asList(System.getProperty("mohs.perf.cells", "").split(",")));
            selected.remove("");
            var available = new HashSet<>(queries.keySet());
            available.addAll(List.of("legacy-page-json", "legacy-detail-json"));
            if (!available.containsAll(selected)) {
                throw new IllegalArgumentException("Unknown benchmark cells: " + selected);
            }
            if (!selected.isEmpty()) {
                queries.keySet().retainAll(selected);
            }
            diagnostics.startObserver(raw);
            diagnostics.positiveControl(0);
            int[] callerCounts = Boolean.getBoolean("mohs.perf.planOnly") ? new int[0] : new int[]{1, 4};
            for (int callers : callerCounts) {
                for (int block = 0; block <= BLOCKS; block++) {
                    if (selected.isEmpty() || selected.contains("legacy-page-json")) {
                        measure(
                                measured, "legacy-page-json", block, SAMPLES, callers, 0, diagnostics.wrap(
                                        "legacy-page-json", block, callers, _ -> {
                                            var rows = history.findPage(null, null, null, null, null, 8, now);
                                            assertThat(rows).hasSize(8);
                                            assertThat(mapper.writeValueAsBytes(rows.stream().map(
                                                    ExecutionSummaryResponse::from).toList()).length).isLessThan(30_000);
                                        }
                                )
                        );
                    }
                    if (selected.isEmpty() || selected.contains("legacy-detail-json")) {
                        measure(
                                measured, "legacy-detail-json", block, SAMPLES, callers, 0, diagnostics.wrap(
                                        "legacy-detail-json", block, callers, _ ->
                                                assertThat(mapper.writeValueAsBytes(ExecutionResponse.from(history.find(
                                                        ids.getFirst(),
                                                        now
                                                ).orElseThrow())).length).isGreaterThan(10_000)
                                )
                        );
                    }
                    for (var entry : queries.entrySet()) {
                        measure(
                                measured, entry.getKey(), block, SAMPLES, callers, 0, diagnostics.wrap(
                                        entry.getKey(), block, callers, _ -> {
                                            Object result = browse.read(entry.getValue(), now);
                                            byte[] bytes = mapper.writeValueAsBytes(browse.response(result));
                                            long total = browse.count(result);
                                            long expected = switch (entry.getKey()) {
                                                case "browse-id" -> 1;
                                                case "browse-none" -> 0;
                                                case "browse-job" -> 50;
                                                case "browse-failed" -> 2000;
                                                default -> 10000;
                                            };
                                            assertThat(total).isEqualTo(expected);
                                            assertThat(bytes.length).isLessThan(30_000);
                                        }
                                )
                        );
                    }
                }
            }
            diagnostics.positiveControl(1);
            if (!Boolean.parseBoolean(System.getProperty("mohs.perf.capturePlans", "true"))) {
                return;
            }
            Path plans = OUTPUT.resolve("plans");
            Files.createDirectories(plans);
            var sqls = new LinkedHashMap<String, String>();
            sqls.put("legacy-page", delegate.findExecutionPage(""));
            sqls.put("legacy-detail", delegate.findExecutionById());
            params.addValue("limit", 8L).addValue("executionId", ids.getFirst().value()).addValue(
                            "jobKey",
                            keys.getFirst().value()
                    )
                    .addValue("from", delegate.splitTimestamp(now)).addValue(
                            "to",
                            delegate.splitTimestamp(now.plusSeconds(1))
                    )
                    .addValue("upper", ids.getLast().value()).addValue(
                            "ids",
                            ids.subList(0, 8).stream().map(ExecutionId::value).toList()
                    );
            if (browse != null) {
                sqls.put("cohort-desc", browse.sql(false, "", "DESC"));
                sqls.put("cohort-asc", browse.sql(false, "", "ASC"));
                sqls.put("cohort-search", browse.sql(true, "", "DESC"));
                sqls.put("cohort-job", browse.sql(false, "WHERE e.job_key = :jobKey", "DESC"));
                sqls.put(
                        "cohort-range",
                        browse.sql(false, "WHERE e.scheduled_at >= :from AND e.scheduled_at < :to", "DESC")
                );
                sqls.put("cohort-boundary", browse.sql(false, "WHERE e.execution_id <= :upper", "DESC"));
                sqls.put("summaries", delegate.findExecutionPage("WHERE e.execution_id IN (:ids)\n"));
            }
            for (var entry : sqls.entrySet()) {
                if (backend.equals("h2")) {
                    Files.writeString(plans.resolve(entry.getKey() + ".sql"), entry.getValue());
                    Files.writeString(
                            plans.resolve(entry.getKey() + ".txt"),
                            String.join(
                                    "\n",
                                    jdbc.query(
                                            "EXPLAIN ANALYZE " + entry.getValue(),
                                            params,
                                            (rs, _) -> rs.getString(1)
                                    )
                            )
                    );
                } else {
                    BindingQueryPlanScenario.capture(
                            pool,
                            ScenarioBackend.current(),
                            plans,
                            entry.getKey(),
                            entry.getValue(),
                            params
                    );
                }
            }
        }
    }

    private record BrowseAccess(JdbcHistoryStore history, Constructor<?> queryConstructor,
                                Class<? extends Enum> orderClass,
                                Method browse, Method from, Method total, Method sqlMethod) {
        @SuppressWarnings("unchecked")
        static BrowseAccess create(JdbcHistoryStore history) throws Exception {
            Class<?> type;
            try {
                type = Class.forName("io.mohs.core.ExecutionBrowseQuery");
            } catch (ClassNotFoundException baseline) {
                if (!System.getProperty("mohs.perf.label", "").startsWith("baseline")) {
                    throw baseline;
                }
                return null;
            }
            var order = (Class<? extends Enum>) Class.forName("io.mohs.core.ExecutionBrowseQuery$Order");
            var slice = Class.forName("io.mohs.core.ExecutionSlice");
            var sql = Class.forName("io.mohs.store.jdbc.JdbcExecutionBrowser").getDeclaredMethod(
                    "cohortSql",
                    String.class,
                    order
            );
            sql.setAccessible(true);
            return new BrowseAccess(
                    history,
                    type.getConstructor(
                            JobKey.class,
                            ExecutionState.class,
                            Instant.class,
                            Instant.class,
                            String.class,
                            order,
                            String.class,
                            int.class
                    ),
                    order,
                    JdbcHistoryStore.class.getMethod("browse", type, Instant.class),
                    Class.forName("io.mohs.rest.execution.ExecutionSliceResponse").getMethod("from", slice),
                    slice.getMethod("total"),
                    sql
            );
        }

        @SuppressWarnings("unchecked")
        Object query(JobKey job,
                ExecutionState state,
                Instant from,
                Instant to,
                String text,
                String order,
                String cursor) throws Exception {
            return queryConstructor.newInstance(job, state, from, to, text, Enum.valueOf(orderClass, order), cursor, 8);
        }

        Object read(Object query, Instant now) {
            try {
                return browse.invoke(history, query, now);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException(failure);
            }
        }

        Object response(Object slice) {
            try {
                return from.invoke(null, slice);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException(failure);
            }
        }

        long count(Object slice) {
            try {
                return (long) total.invoke(slice);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException(failure);
            }
        }

        @SuppressWarnings("unchecked")
        String sql(boolean text, String where, String order) throws Exception {
            return (String) sqlMethod.invoke(null, where, Enum.valueOf(orderClass, order));
        }
    }
}
