/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.mohs.autoconfigure.MohsAutoConfiguration;
import io.mohs.core.ExecutionQuery;
import io.mohs.core.Mohs;
import io.mohs.core.NoInput;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.definition.JobRegistration;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.execution.ExecutionState;
import io.mohs.core.job.JobKey;
import io.mohs.core.job.JobRef;
import io.mohs.core.schedule.IntervalSpec;
import io.mohs.core.schedule.RecurringOptions;
import io.mohs.engine.JobPayload;
import io.mohs.engine.SubmissionStore;
import io.mohs.rest.job.JobResponse;
import io.mohs.store.jdbc.delegate.H2JdbcDelegate;
import io.mohs.store.jdbc.delegate.JdbcDelegate;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.BLOCKS;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.OUTPUT;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.SAMPLES;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.captureSqlSummary;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.measure;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Opt-in I/O experiment. The unchanged source also runs against the frozen pre-change checkout.
 */
class JobMetadataPerformanceScenario {
    static final JobRef<NoInput> JOB = JobRef.of("metadata-worker", NoInput.class);
    static final int JOBS = Integer.getInteger("mohs.metadata.jobs", 1_000);
    static final AtomicInteger completed = new AtomicInteger();
    static final String BACKEND = System.getProperty("mohs.scenario.backend", "h2");

    @Configuration(proxyBeanMethods = false)
    static class Jobs {
        @Bean
        JobRegistration<NoInput> metadataWorker() {
            return JobRegistration.of(JOB, (input, context) -> completed.incrementAndGet());
        }
    }

    @Test
    void measureJobsReadsRegistrationAndConcurrentDispatch() throws Exception {
        Files.createDirectories(OUTPUT);
        Files.writeString(
                OUTPUT.resolve("measurements.csv"),
                "cell,block,samples,callers,payload_bytes,elapsed_ms,ops_s,p50_ms,p95_ms,p99_ms,jdbc_exec_op,borrows_op,borrow_us_op,caller_alloc_bytes_op,process_cpu_ms,gc_count,gc_ms\n"
        );
        DataSource raw;
        JdbcDelegate delegate;
        if (BACKEND.equals("h2")) {
            raw = new DriverManagerDataSource("jdbc:h2:mem:metadata;DB_CLOSE_DELAY=-1", "sa", "");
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
            String dialect = BACKEND.equals("postgres") ? "postgresql" : BACKEND;
            var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MohsAutoConfiguration.class))
                    .withUserConfiguration(Jobs.class).withBean(DataSource.class, () -> measured)
                    .withPropertyValues(
                            "mohs.jdbc.dialect=" + dialect, "mohs.lifecycle.start-mode=manual",
                            "mohs.engine.poll-interval=10ms", "mohs.engine.max-poll-interval=10ms"
                    );
            var jdbc = new JdbcTemplate(pool);
            runner.run(context -> {
                assertThat(context).hasNotFailed();
                var mohs = context.getBean(Mohs.class);
                var options = metadata(JobOptions.defaults().withName("Conciliação de contas"));
                for (int i = 0; i < JOBS; i++) {
                    mohs.scheduleRecurring(
                            "metadata-" + i, JOB, NoInput.INSTANCE, new IntervalSpec(Duration.ofDays(1), false),
                            RecurringOptions.defaults().withJobOptions(i % 2 == 0 ? options : JobOptions.defaults())
                    );
                }
            });
            environment(pool);
            plans(pool, delegate);
            for (int block = 0; block <= BLOCKS; block++) {
                measure(
                        measured,
                        "startup",
                        block,
                        1,
                        1,
                        0,
                        _ -> runner.run(context -> assertThat(context).hasNotFailed())
                );
            }
            runner.run(context -> {
                assertThat(context).hasNotFailed();
                var mohs = context.getBean(Mohs.class);
                var mapper = JsonMapper.builder().build();
                Files.writeString(
                        OUTPUT.resolve("json-bytes.txt"),
                        "seed-list=" + mapper.writeValueAsBytes(mohs.jobs().stream().map(JobResponse::from).toList()).length
                                + "\nseed-detail-even=" + mapper.writeValueAsBytes(JobResponse.from(mohs.findJob(JobKey.of(
                                "metadata-0")).orElseThrow())).length
                                + "\nseed-detail-odd=" + mapper.writeValueAsBytes(JobResponse.from(mohs.findJob(JobKey.of(
                                "metadata-1")).orElseThrow())).length + "\n"
                );
                for (int callers : new int[]{1, 4}) {
                    for (int block = 0; block <= BLOCKS; block++) {
                        measure(
                                measured, "jobs-list-json", block, SAMPLES, callers, 0, _ -> {
                                    var rows = mohs.jobs().stream().map(JobResponse::from).toList();
                                    assertThat(rows).hasSize(JOBS + 1);
                                    assertThat(mapper.writeValueAsBytes(rows).length).isGreaterThan(100);
                                }
                        );
                        measure(
                                measured, "job-detail-json", block, SAMPLES, callers, 0, i -> {
                                    var job = mohs.findJob(JobKey.of("metadata-" + i % JOBS)).orElseThrow();
                                    assertThat(mapper.writeValueAsBytes(JobResponse.from(job)).length).isGreaterThan(100);
                                }
                        );
                        var options = metadata(JobOptions.defaults().withName("Contas atualizadas"));
                        measure(
                                measured, "recurring-update", block, SAMPLES, callers, 0, i ->
                                        mohs.scheduleRecurring(
                                                "metadata-" + i % JOBS,
                                                JOB,
                                                NoInput.INSTANCE,
                                                new IntervalSpec(Duration.ofDays(1), false),
                                                RecurringOptions.defaults().withJobOptions(options)
                                        )
                        );
                    }
                }
                // Dashboard list/detail/overview and real dispatch share the same bounded pool.
                int retained = Integer.getInteger("mohs.perf.retainedExecutions", 0);
                if (retained > 0) {
                    var at = Instant.parse("2026-11-17T12:00:00Z");
                    TestWork.history(
                            pool, delegate, IntStream.range(0, retained).mapToObj(i ->
                                    new SubmissionStore.NewExecution(
                                            ExecutionId.of("01991337-0000-7000-8000-%012x".formatted(
                                                    i)),
                                            JOB.key(),
                                            0,
                                            20,
                                            at,
                                            at,
                                            "retained-fixture",
                                            null,
                                            null,
                                            new JobPayload("{}", "java.lang.Object"),
                                            SubmissionStore.Origin.MANUAL,
                                            null
                                    )).toList()
                    );
                    new NamedParameterJdbcTemplate(pool).update(
                            "UPDATE mohs_execution SET state = 'SUCCEEDED', finished_at = :at WHERE actor = 'retained-fixture'",
                            new MapSqlParameterSource("at", delegate.splitTimestamp(at))
                    );
                    Files.writeString(
                            OUTPUT.resolve("scenario.txt"),
                            "retainedExecutions=" + retained + "\nbrowseReads=" + Boolean.getBoolean(
                                    "mohs.perf.browseReads") + "\n"
                    );
                }
                Runnable browseRead = Boolean.getBoolean("mohs.perf.browseReads") ? browseRead(mohs) : () -> {
                };
                mohs.lifecycle().start();
                for (int block = 0; block <= BLOCKS; block++) {
                    int before = completed.get();
                    measure(
                            measured, "dashboard-with-dispatch", block, SAMPLES, 4, 0, i -> {
                                mohs.enqueue(JOB, NoInput.INSTANCE);
                                if (i % 4 == 0) {
                                    assertThat(mohs.jobs()).hasSize(JOBS + 1);
                                } else {
                                    assertThat(mohs.findJob(JobKey.of("metadata-" + i % JOBS))).isPresent();
                                }
                                mohs.overview(Duration.ofMinutes(1));
                                if (Boolean.getBoolean("mohs.perf.browseReads")) {
                                    browseRead.run();
                                } else if (Boolean.getBoolean("mohs.perf.executionReads")) {
                                    mohs.executions(new ExecutionQuery(null, null, null, null, null, 8));
                                }
                            }
                    );
                    await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(completed.get() - before).isEqualTo(
                            SAMPLES));
                }
                await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                        assertThat(jdbc.queryForObject(
                                "SELECT COUNT(*) FROM mohs_execution WHERE state = 'SUCCEEDED'",
                                Integer.class
                        ))
                                .isEqualTo(retained + SAMPLES * (BLOCKS + 1)));
                Files.writeString(
                        OUTPUT.resolve("mixed-outcome.txt"),
                        "completed=" + completed.get() + "\nsucceeded="
                                + jdbc.queryForObject(
                                "SELECT COUNT(*) FROM mohs_execution WHERE state = 'SUCCEEDED'",
                                Integer.class
                        )
                                + "\nfailed=" + jdbc.queryForObject(
                                "SELECT COUNT(*) FROM mohs_execution WHERE state = 'FAILED'",
                                Integer.class
                        )
                                + "\nbrowseText=" + System.getProperty("mohs.perf.browseText", "") + "\n"
                );
                mohs.lifecycle().pause();
                assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM mohs_execution WHERE state = 'FAILED'",
                        Integer.class
                )).isZero();
                captureSqlSummary(measured);
            });
            writePlan(pool, delegate);
        }
    }

    // One setup-time feature probe lets exactly the same workload compile against the old public API.
    @SuppressWarnings("unchecked")
    private static Runnable browseRead(Mohs mohs) throws Exception {
        Class<?> type = Class.forName("io.mohs.core.ExecutionBrowseQuery");
        Class<? extends Enum> order = (Class<? extends Enum>) Class.forName("io.mohs.core.ExecutionBrowseQuery$Order");
        Object query = type.getConstructor(
                        JobKey.class, ExecutionState.class, Instant.class,
                        Instant.class, String.class, order, String.class, int.class
                )
                .newInstance(
                        null, null, null, null, System.getProperty("mohs.perf.browseText", ""),
                        Enum.valueOf(order, "DESC"), null, 8
                );
        var method = Mohs.class.getMethod("browseExecutions", type);
        return () -> {
            try {
                assertThat(method.invoke(mohs, query)).isNotNull();
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException(failure);
            }
        };
    }

    static JobOptions metadata(JobOptions options) throws Exception {
        try {
            var description = JobOptions.class.getMethod("withDescription", String.class);
            var owner = JobOptions.class.getMethod("withOwner", String.class);
            return (JobOptions) owner.invoke(
                    description.invoke(
                            options,
                            "Confere pagamentos e atualiza o fechamento financeiro. ".repeat(3)
                    ), "Operações financeiras"
            );
        } catch (NoSuchMethodException baseline) {
            if (!System.getProperty("mohs.perf.label", "").startsWith("baseline")) {
                throw baseline;
            }
            return options;
        }
    }

    static void environment(HikariDataSource pool) throws Exception {
        try (var connection = pool.getConnection()) {
            var db = connection.getMetaData();
            Files.writeString(
                    OUTPUT.resolve("environment.txt"),
                    "backend=" + BACKEND + "\nserver=" + db.getDatabaseProductVersion()
                            + "\ndriver=" + db.getDriverName() + " " + db.getDriverVersion() + "\nisolation=" + connection.getTransactionIsolation()
                            + "\njava=" + Runtime.version() + "\nprocessors=" + Runtime.getRuntime().availableProcessors()
                            + "\nmaxHeap=" + Runtime.getRuntime().maxMemory() + "\npool=8\njobs=" + JOBS + "\nsamples=" + SAMPLES + "\nblocks=" + BLOCKS
                            + "\nflags=" + ManagementFactory.getRuntimeMXBean().getInputArguments() + "\n"
            );
        }
        for (String command : List.of(
                "VM.version",
                "VM.command_line",
                "VM.flags -all",
                "GC.heap_info",
                "Thread.print"
        )) {
            var args = new ArrayList<String>(List.of(
                    Path.of(
                            System.getProperty("java.home"),
                            "bin",
                            "jcmd"
                    ).toString(), Long.toString(ProcessHandle.current().pid())
            ));
            args.addAll(List.of(command.split(" ")));
            Process probe = new ProcessBuilder(args).redirectErrorStream(true).redirectOutput(OUTPUT.resolve(command.replace(
                    ' ',
                    '-'
            ) + ".txt").toFile()).start();
            assertThat(probe.waitFor()).isZero();
        }
    }

    // Outside timed cells. The full update keeps all stored values, including the recurrence binding.
    static void writePlan(HikariDataSource pool, JdbcDelegate delegate) throws Exception {
        Path output = OUTPUT.resolve("plans");
        var row = new JdbcTemplate(pool).queryForMap("SELECT * FROM mohs_job_definitions WHERE job_key = 'metadata-0'");
        var params = new MapSqlParameterSource();
        String[][] aliases = {
                {"jobKey", "job_key"}, {"name", "name"}, {"description", "description"}, {"owner", "owner"},
                {"scheduleType", "schedule_type"}, {"cronExpression", "cron_expression"}, {"cronZone", "cron_zone"},
                {"intervalMicros", "interval_micros"}, {"intervalAfterFinish", "interval_after_finish"},
                {"runner", "runner"}, {"windowName", "window_name"}, {"rateLimit", "rate_limit"},
                {"misfire", "misfire"}, {"startPaused", "start_paused"}, {"maxConcurrentExecutions", "max_concurrent_executions"},
                {"retries", "retries"}, {"timeout_micros", "timeout_micros"}, {"retryPolicy", "retry_policy"},
                {"source", "source"}, {"retired", "retired"}, {"updatedAt", "updated_at"},
                {"executableKey", "executable_key"}, {"inputContract", "input_contract"}
        };
        for (var alias : aliases) {
            params.addValue(alias[0], row.get(alias[1]));
        }
        params.addValue(
                "recurringPayload", new JdbcTemplate(pool).queryForObject(
                        "SELECT recurring_payload FROM mohs_job_definitions WHERE job_key = 'metadata-0'", String.class)
        );
        String sql = delegate.upsertBoundJobUpdate(false);
        if (BACKEND.equals("h2") || BACKEND.equals("mysql")) {
            String prefix = BACKEND.equals("h2") ? "EXPLAIN ANALYZE " : "EXPLAIN FORMAT=JSON ";
            var lines = new NamedParameterJdbcTemplate(pool)
                    .query(prefix + sql, params, (rs, _) -> rs.getString(1));
            Files.writeString(output.resolve("recurring-update.sql"), sql);
            Files.writeString(output.resolve("recurring-update.txt"), String.join("\n", lines));
        } else {
            BindingQueryPlanScenario.capture(pool, ScenarioBackend.current(), output, "recurring-update", sql, params);
        }
    }

    static void plans(HikariDataSource pool, JdbcDelegate delegate) throws Exception {
        Path output = OUTPUT.resolve("plans");
        Files.createDirectories(output);
        var params = new MapSqlParameterSource("retired", false).addValue("jobKey", "metadata-0");
        var queries = Map.of("jobs-list", delegate.findAllJobs(), "job-detail", delegate.findJobByKey());
        for (var entry : queries.entrySet()) {
            if (BACKEND.equals("h2")) {
                var lines = new NamedParameterJdbcTemplate(pool)
                        .query("EXPLAIN ANALYZE " + entry.getValue(), params, (rs, _) -> rs.getString(1));
                Files.writeString(output.resolve(entry.getKey() + ".txt"), String.join("\n", lines));
            } else {
                BindingQueryPlanScenario.capture(
                        pool,
                        ScenarioBackend.current(),
                        output,
                        entry.getKey(),
                        entry.getValue(),
                        params
                );
            }
        }
    }
}
