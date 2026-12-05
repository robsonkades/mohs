/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import javax.sql.DataSource;

import com.sun.management.OperatingSystemMXBean;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.json.JsonMapper;
import io.mohs.autoconfigure.MohsProperties;
import io.mohs.core.ExecutionBrowseQuery;
import io.mohs.core.Mohs;
import io.mohs.core.TimePrecision;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.definition.JobRegistration;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.job.JobKey;
import io.mohs.core.job.JobRef;
import io.mohs.engine.SubmissionStore;
import io.mohs.engine.JobPayload;
import io.mohs.engine.WorkQueue;
import io.mohs.store.jdbc.delegate.H2JdbcDelegate;
import io.mohs.store.jdbc.delegate.JdbcDelegate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Explicit laboratory scenario: real embedded HTTP server, external Node generator, disposable database.
 */
class DashboardHttpPerformanceScenario {
    private static final String BACKEND = System.getProperty("mohs.scenario.backend", "h2");
    private static final Path OUTPUT = Path.of(System.getProperty("mohs.perf.output")).resolve(System.getProperty(
            "mohs.perf.label"));
    private static final JobRef<Input> JOB = JobRef.of("http-worker", Input.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ConcurrentLinkedQueue<Handled> HANDLED = new ConcurrentLinkedQueue<>();
    private static DataSource measuredSource;
    private static DashboardAttribution attribution;
    private static HttpBoundaryTrace boundaries;

    public record Input(String phase, int sequence) {
    }

    record Handled(String phase, int sequence, String executionId, int attempt, String startedAt, String endedAt) {
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class App {
        @Bean
        static BeanPostProcessor attributionPorts() {
            return attribution.ports();
        }

        @Bean
        Filter attributionFilter() {
            return boundaries == null ? attribution.filter() : boundaries.filter(attribution.filter());
        }

        @Bean
        WebServerFactoryCustomizer<TomcatServletWebServerFactory> boundaryServer() {
            return factory -> {
                if (boundaries != null) {
                    factory.setProtocol(HttpBoundaryTrace.Protocol.class.getName());
                    factory.addEngineValves(boundaries.valve());
                }
            };
        }

        @Bean
        DataSource dataSource() {
            return measuredSource;
        }

        @Bean
        JobRegistration<Input> worker() {
            return JobRegistration.of(
                    JOB, (input, context) -> {
                        Instant start = Instant.now();
                        Thread.sleep(20);
                        HANDLED.add(new Handled(
                                input.phase(),
                                input.sequence(),
                                context.executionId().value(),
                                context.attempt(),
                                start.toString(),
                                Instant.now().toString()
                        ));
                    }
            );
        }
    }

    @Test
    void dashboardAndSchedulerShareRealHttpAndDatabase() throws Exception {
        Files.createDirectories(OUTPUT);
        boolean pilot = Boolean.getBoolean("mohs.http.pilot");
        int warm = pilot ? 4 : Integer.getInteger("mohs.http.warmSeconds", 60);
        int measure = pilot ? 8 : Integer.getInteger("mohs.http.measureSeconds", 90);
        assertThat(measure).as("bounded laboratory measurement").isBetween(1, 900);
        assertThat(warm).as("bounded laboratory warmup").isBetween(1, 600);
        var order = List.of(System.getProperty("mohs.http.order", "scheduler,dashboard").split(","));
        if (Boolean.getBoolean("mohs.http.singlePhase")) {
            assertThat(order).containsExactly("dashboard");
        } else {
            assertThat(order).containsExactlyInAnyOrder("scheduler", "dashboard");
        }
        DataSource raw;
        JdbcDelegate delegate;
        if (BACKEND.equals("h2")) {
            raw = new DriverManagerDataSource("jdbc:h2:mem:http;DB_CLOSE_DELAY=-1", "sa", "");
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
            attribution = new DashboardAttribution(pool, BACKEND, OUTPUT);
            boundaries = Boolean.getBoolean("mohs.http.boundaryTrace") ? new HttpBoundaryTrace() : null;
            var measured = new PerformanceDataSource(attribution);
            measuredSource = measured;
            var app = new SpringApplication(App.class);
            app.setWebApplicationType(WebApplicationType.SERVLET);
            app.addInitializers(application -> {
                for (int i = 0; i < 200; i++) {
                    String key = "http-history-" + i;
                    ((GenericApplicationContext) application).registerBean(
                            key, JobRegistration.class,
                            () -> JobRegistration.of(
                                            JobRef.of(key, Object.class), (_, _) -> {
                                            }
                                    )
                                    .withOptions(JobOptions.defaults().withName("Conciliação %_[ " + key))
                    );
                }
            });
            app.setDefaultProperties(Map.of(
                    "server.address",
                    "127.0.0.1",
                    "server.port",
                    "0",
                    "spring.main.banner-mode",
                    "off",
                    "server.shutdown",
                    "graceful",
                    "spring.lifecycle.timeout-per-shutdown-phase",
                    "10s",
                    "mohs.api.enabled",
                    "true",
                    "mohs.jdbc.dialect",
                    BACKEND.equals("postgres") ? "postgresql" : BACKEND,
                    "mohs.lifecycle.start-mode",
                    "manual"
            ));
            ConfigurableApplicationContext context;
            try (var registration = HttpBoundaryTrace.installForStartup(boundaries)) {
                context = app.run();
            }
            try {
                int port = ((WebServerApplicationContext) context).getWebServer().getPort();
                var mohs = context.getBean(Mohs.class);
                Instant anchor = Instant.now().minusSeconds(1);
                seed(pool, delegate, anchor);
                attribution.startObserver(raw);
                JobMetadataPerformanceScenario.environment(pool);
                var properties = context.getBean(MohsProperties.class);
                write(
                        "http-environment.json", Map.of(
                                "targetPid",
                                ProcessHandle.current().pid(),
                                "port",
                                port,
                                "warmSeconds",
                                warm,
                                "measureSeconds",
                                measure,
                                "pilot",
                                pilot,
                                "order",
                                order,
                                "pollInterval",
                                properties.engine().pollInterval().toString(),
                                "maxPollInterval",
                                properties.engine().maxPollInterval().toString(),
                                "anchor",
                                anchor.toString()
                        )
                );
                if (Boolean.getBoolean("mohs.http.singlePhase")) {
                    for (String command : List.of("VM.version", "VM.command_line", "VM.flags -all")) {
                        var arguments = new ArrayList<String>();
                        arguments.add(Path.of(System.getProperty("java.home"), "bin", "jcmd.exe").toString());
                        arguments.add(Long.toString(ProcessHandle.current().pid()));
                        arguments.addAll(List.of(command.split(" ")));
                        var attach = new ProcessBuilder(arguments).redirectErrorStream(true)
                                .redirectOutput(OUTPUT.resolve(command.replace(' ', '-') + ".txt").toFile()).start();
                        assertThat(attach.waitFor(10, TimeUnit.SECONDS)).isTrue();
                        assertThat(attach.exitValue()).isZero();
                    }
                }
                mohs.lifecycle().start();
                var jdbc = new JdbcTemplate(pool);
                try (var sampler = new Sampler(pool, measured)) {
                    for (String mode : order) {
                        String phase = System.getProperty("mohs.perf.label") + "-" + mode;
                        sampler.phase = phase;
                        var statementsBefore = measured.snapshot().statements();
                        var input = new LinkedHashMap<String, Object>();
                        input.put("directory", OUTPUT.toAbsolutePath().toString());
                        input.put("base", "http://127.0.0.1:" + port);
                        input.put("phase", phase);
                        input.put("dashboard", mode.equals("dashboard"));
                        input.put("warmSeconds", warm);
                        input.put("measureSeconds", measure);
                        input.put("clientTimings", Boolean.getBoolean("mohs.http.clientTimings"));
                        if (boundaries != null) {
                            input.put("boundaryTrace", true);
                        }
                        input.put("anchor", anchor.toString());
                        input.put("detailId", id(0));
                        Path options = OUTPUT.resolve(phase + "-config.json");
                        Files.writeString(options, JSON.writeValueAsString(input));
                        var generator = new ProcessBuilder(
                                System.getProperty("mohs.http.node"),
                                "--max-old-space-size=256",
                                System.getProperty("mohs.http.client"),
                                options.toAbsolutePath().toString()
                        )
                                .redirectErrorStream(true).redirectOutput(OUTPUT.resolve(phase + "-client.log").toFile()).start();
                        write(
                                "pids.json",
                                Map.of(
                                        "targetPid",
                                        ProcessHandle.current().pid(),
                                        "generatorPid",
                                        generator.pid(),
                                        "phase",
                                        phase
                                )
                        );
                        boolean ended = generator.waitFor(warm + measure + 30L, TimeUnit.SECONDS);
                        if (!ended) {
                            generator.destroyForcibly().waitFor();
                        }
                        write(
                                phase + "-generator-exit.json",
                                Map.of("ended", ended, "exitCode", generator.exitValue())
                        );
                        assertThat(ended).as("generator timeout").isTrue();
                        // Drain and preserve authoritative effects even if the client reports an invalid response.
                        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                                "SELECT COUNT(*) FROM mohs_execution WHERE actor = ? AND state NOT IN ('SUCCEEDED','FAILED','CANCELLED')",
                                Long.class,
                                phase
                        )).isZero());
                        var effects = jdbc.query(
                                "SELECT execution_id, state, created_at, started_at, finished_at FROM mohs_execution WHERE actor = ? ORDER BY execution_id",
                                (rs, _) -> {
                                    var created = delegate.readSplitTimestamp(rs, "created_at");
                                    var started = delegate.readSplitTimestamp(rs, "started_at");
                                    var finished = delegate.readSplitTimestamp(rs, "finished_at");
                                    var row = new LinkedHashMap<String, Object>();
                                    row.put("executionId", rs.getString("execution_id"));
                                    row.put("state", rs.getString("state"));
                                    row.put("createdAt", created == null ? null : created.toString());
                                    row.put("startedAt", started == null ? null : started.toString());
                                    row.put("finishedAt", finished == null ? null : finished.toString());
                                    row.put(
                                            "dispatchMs",
                                            created == null || started == null ? null : Duration.between(
                                                    created,
                                                    started
                                            ).toNanos() / 1e6
                                    );
                                    row.put(
                                            "completionMs",
                                            created == null || finished == null ? null : Duration.between(
                                                    created,
                                                    finished
                                            ).toNanos() / 1e6
                                    );
                                    return row;
                                },
                                phase
                        );
                        write(phase + "-effects.json", effects);
                        var handled = HANDLED.stream().filter(h -> h.phase().equals(phase)).toList();
                        write(phase + "-handlers.json", handled);
                        var statements = new TreeMap<String, Long>();
                        measured.snapshot().statements().forEach((sql, count) -> {
                            long delta = count - statementsBefore.getOrDefault(sql, 0L);
                            if (delta > 0) {
                                statements.put(sql, delta);
                            }
                        });
                        write(phase + "-sql.json", statements);
                        assertThat(generator.exitValue()).as("See client log and request outcomes").isZero();
                        int expected = (warm + measure) * 5;
                        assertThat(effects).hasSize(expected).allSatisfy(row -> assertThat(row.get("state")).isEqualTo(
                                "SUCCEEDED"));
                        assertThat(handled).hasSize(expected).allSatisfy(h -> assertThat(h.attempt()).isEqualTo(1));
                        assertThat(handled.stream().map(Handled::sequence).distinct().count()).isEqualTo(expected);
                    }
                    sampler.phase = "drained";
                }
                mohs.lifecycle().pause();
                capturePlans(pool, delegate, anchor);
                if (Boolean.getBoolean("mohs.http.wakePlans")) {
                    captureWakePlans(pool, delegate);
                }
            } finally {
                long start = System.nanoTime();
                context.close();
                attribution.close();
                if (boundaries != null) {
                    boundaries.write(OUTPUT);
                }
                write("shutdown.json", Map.of("contextCloseMs", (System.nanoTime() - start) / 1e6));
            }
        }
    }

    private static String id(int index) {
        return "01991337-0000-7000-8000-%012x".formatted(index);
    }

    private static void seed(HikariDataSource pool, JdbcDelegate delegate, Instant anchor) {
        var keys = IntStream.range(0, 200).mapToObj(i -> JobKey.of("http-history-" + i)).toList();
        TestWork.history(
                pool, delegate, IntStream.range(0, 10000).mapToObj(i -> {
                    Instant at = anchor.minusSeconds(i < 1250 ? 1800 : i < 5000 ? 10800 : 43200);
                    return new SubmissionStore.NewExecution(
                            ExecutionId.of(id(i)),
                            keys.get(i % 200),
                            0,
                            20,
                            at,
                            at,
                            "http-retained",
                            null,
                            null,
                            new JobPayload("{}", "java.lang.Object"),
                            SubmissionStore.Origin.MANUAL,
                            null
                    );
                }).toList()
        );
        var jdbc = new NamedParameterJdbcTemplate(pool);
        jdbc.update(
                "UPDATE mohs_execution SET state = 'SUCCEEDED', finished_at = scheduled_at WHERE actor = 'http-retained'",
                Map.of()
        );
        for (var chunk : JdbcSupport.chunksOf(IntStream.range(0, 10000).filter(i -> i % 5 == 0).mapToObj(
                DashboardHttpPerformanceScenario::id).toList())) {
            jdbc.update(
                    "UPDATE mohs_execution SET state = 'FAILED' WHERE execution_id IN (:ids)",
                    Map.of("ids", chunk)
            );
        }
    }

    private static void capturePlans(HikariDataSource pool, JdbcDelegate delegate, Instant anchor) throws Exception {
        Path output = OUTPUT.resolve("plans");
        Files.createDirectories(output);
        for (int hours : new int[]{1, 6, 24}) {
            String sql = JdbcExecutionBrowser.cohortSql(
                    "WHERE e.scheduled_at >= :from AND e.scheduled_at < :to",
                    ExecutionBrowseQuery.Order.DESC
            );
            var params = new MapSqlParameterSource("now", delegate.splitTimestamp(anchor.plusSeconds(1)))
                    .addValue("from", delegate.splitTimestamp(anchor.minusSeconds(hours * 3600L)))
                    .addValue("to", delegate.splitTimestamp(anchor));
            String name = "history-" + hours + "h";
            if (BACKEND.equals("h2")) {
                Files.writeString(output.resolve(name + ".sql"), sql);
                Files.writeString(
                        output.resolve(name + ".txt"), String.join(
                                "\n", new NamedParameterJdbcTemplate(pool)
                                        .query("EXPLAIN ANALYZE " + sql, params, (rs, _) -> rs.getString(1))
                        )
                );
            } else {
                BindingQueryPlanScenario.capture(pool, ScenarioBackend.current(), output, name, sql, params);
            }
        }
    }

    private static void write(String file, Object value) throws IOException {
        Files.writeString(OUTPUT.resolve(file), JSON.writeValueAsString(value));
    }

    /**
     * Read-only probe plans after measurement and pause; fixture rows never enter measured work.
     */
    private static void captureWakePlans(HikariDataSource pool, JdbcDelegate delegate) throws Exception {
        Path output = OUTPUT.resolve("plans");
        var jdbc = new NamedParameterJdbcTemplate(pool);
        Instant now = TimePrecision.observed(Instant.now());
        Instant eligible = now.plusSeconds(1);
        var outcomes = new ArrayList<Map<String, Object>>();
        for (String fixture : List.of("empty", "future", "due")) {
            if (fixture.equals("future")) {
                TestWork.history(
                        pool, delegate, IntStream.range(0, 64).mapToObj(shard ->
                                new SubmissionStore.NewExecution(
                                        ExecutionId.of(id(20000 + shard)),
                                        JOB.key(),
                                        shard,
                                        20,
                                        eligible,
                                        now,
                                        "wake-plan",
                                        null,
                                        null,
                                        new JobPayload("{}", "java.lang.Object"),
                                        SubmissionStore.Origin.MANUAL,
                                        null
                                )).toList()
                );
                TestWork.ready(
                        pool, delegate, IntStream.range(0, 64).mapToObj(shard ->
                                new WorkQueue.ReadyEntry(
                                        ExecutionId.of(id(20000 + shard)),
                                        JOB.key(),
                                        shard,
                                        20,
                                        1,
                                        eligible
                                )).toList()
                );
            }
            var params = new MapSqlParameterSource(
                    "now",
                    delegate.splitTimestamp(fixture.equals("due") ? eligible : now)
            )
                    .addValue("shards", IntStream.range(0, 64).boxed().toList()).addValue("shard", 0)
                    .addValue("afterKey", "").addValue("limit", 128L, Types.BIGINT);
            int visible = jdbc.queryForObject(delegate.visibleWorkExists(), params, Integer.class);
            int candidates = jdbc.queryForList(delegate.candidateJobKeys(), params, String.class).size();
            assertThat(visible).isEqualTo(fixture.equals("due") ? 1 : 0);
            assertThat(candidates).isEqualTo(visible);
            outcomes.add(Map.of(
                    "fixture", fixture, "rows", fixture.equals("empty") ? 0 : 64,
                    "visible", visible, "candidateRows", candidates, "horizon", params.getValue("now").toString()
            ));
            for (var query : Map.of(
                    "visibility",
                    delegate.visibleWorkExists(),
                    "candidates",
                    delegate.candidateJobKeys()
            ).entrySet()) {
                String name = "wake-" + fixture + "-" + query.getKey();
                if (BACKEND.equals("h2")) {
                    Files.writeString(
                            output.resolve(name + ".sql"),
                            query.getValue() + "\n-- parameters: " + params.getValues()
                    );
                    Files.writeString(
                            output.resolve(name + ".txt"), String.join(
                                    "\n", jdbc.query(
                                            "EXPLAIN ANALYZE " + query.getValue(), params, (rs, _) -> rs.getString(1))
                            )
                    );
                } else {
                    BindingQueryPlanScenario.capture(
                            pool,
                            ScenarioBackend.current(),
                            output,
                            name,
                            query.getValue(),
                            params
                    );
                }
            }
        }
        write("wake-plan-fixtures.json", outcomes);
    }

    private static final class Sampler implements AutoCloseable {
        private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name("http-lab-sampler").daemon().factory());
        private final BufferedWriter output;
        private volatile String phase = "starting";
        private volatile Throwable failure;

        Sampler(HikariDataSource pool, PerformanceDataSource measured) throws Exception {
            output = Files.newBufferedWriter(OUTPUT.resolve("target-resources.csv"));
            output.write(
                    "epoch_ms,phase,cpu_ns,heap_used,nonheap_used,threads,compilation_ms,gc_count,gc_ms,jdbc_exec,borrows,borrow_ns,pool_active,pool_idle,pool_pending,ready,leased,handlers\n");
            var os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
            var memory = ManagementFactory.getMemoryMXBean();
            var jdbc = new JdbcTemplate(pool);
            executor.scheduleAtFixedRate(
                    () -> {
                        try {
                            var work = jdbc.query(
                                    "SELECT work_state, COUNT(*) AS n FROM mohs_work GROUP BY work_state",
                                    (rs, _) -> Map.entry(rs.getString(1), rs.getLong(2))
                            );
                            long ready = work.stream().filter(e -> e.getKey().equals("READY")).mapToLong(Map.Entry::getValue).sum();
                            long leased = work.stream().filter(e -> e.getKey().equals("LEASED")).mapToLong(Map.Entry::getValue).sum();
                            var snapshot = measured.snapshot();
                            var poolState = pool.getHikariPoolMXBean();
                            long gc = ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(g -> Math.max(
                                    0,
                                    g.getCollectionCount()
                            )).sum();
                            long gcMs = ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(g -> Math.max(
                                    0,
                                    g.getCollectionTime()
                            )).sum();
                            output.write(String.format(
                                    Locale.ROOT,
                                    "%d,%s,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d%n",
                                    System.currentTimeMillis(),
                                    phase,
                                    os.getProcessCpuTime(),
                                    memory.getHeapMemoryUsage().getUsed(),
                                    memory.getNonHeapMemoryUsage().getUsed(),
                                    ManagementFactory.getThreadMXBean().getThreadCount(),
                                    ManagementFactory.getCompilationMXBean().getTotalCompilationTime(),
                                    gc,
                                    gcMs,
                                    snapshot.executions(),
                                    snapshot.borrows(),
                                    snapshot.borrowNanos(),
                                    poolState.getActiveConnections(),
                                    poolState.getIdleConnections(),
                                    poolState.getThreadsAwaitingConnection(),
                                    ready,
                                    leased,
                                    HANDLED.size()
                            ));
                            output.flush();
                        } catch (Throwable error) {
                            failure = error;
                        }
                    }, 0, 1, TimeUnit.SECONDS
            );
        }

        @Override
        public void close() throws Exception {
            executor.shutdown();
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
            output.close();
            assertThat(failure).as("resource sampler failure").isNull();
        }
    }
}
