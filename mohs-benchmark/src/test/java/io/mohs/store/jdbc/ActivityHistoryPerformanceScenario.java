package io.mohs.store.jdbc;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.mohs.store.jdbc.delegate.H2JdbcDelegate;
import io.mohs.store.jdbc.delegate.JdbcDelegate;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.time.Instant;
import java.util.stream.IntStream;

import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.BLOCKS;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.OUTPUT;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.SAMPLES;
import static io.mohs.store.jdbc.ProgrammaticApiPerformanceScenario.measure;
import static org.assertj.core.api.Assertions.assertThat;

class ActivityHistoryPerformanceScenario {
    @Test
    void measurePopulatedWindows() throws Exception {
        Files.createDirectories(OUTPUT);
        Files.writeString(
                OUTPUT.resolve("measurements.csv"),
                "cell,block,samples,callers,payload_bytes,elapsed_ms,ops_s,p50_ms,p95_ms,p99_ms,jdbc_exec_op,borrows_op,borrow_us_op,caller_alloc_bytes_op,process_cpu_ms,gc_count,gc_ms\n"
        );
        boolean h2 = "h2".equals(System.getProperty("mohs.scenario.backend"));
        DataSource source;
        JdbcDelegate delegate;
        if (h2) {
            source = new DriverManagerDataSource("jdbc:h2:mem:activity;DB_CLOSE_DELAY=-1", "sa", "");
            new ResourceDatabasePopulator(new ClassPathResource("schema-h2.sql")).execute(source);
            delegate = new H2JdbcDelegate();
        } else {
            source = ScenarioBackend.current().freshSchema();
            delegate = ScenarioBackend.current().delegate();
        }
        var config = new HikariConfig();
        config.setDataSource(source);
        config.setMaximumPoolSize(8);
        config.setMinimumIdle(8);
        config.setConnectionTimeout(3000);
        try (var pool = new HikariDataSource(config)) {
            Instant end = Instant.parse("2026-12-03T12:00:00Z");
            new JdbcTemplate(pool).batchUpdate(
                    """
                            INSERT INTO mohs_execution(execution_id,job_key,state,scheduled_at,created_at,finished_at,actor,payload,input_contract)
                            VALUES (?, 'history', ?, ?, ?, ?, 'probe', '{}', 'probe')
                            """, IntStream.rangeClosed(1, 10000).boxed().toList(), 500, (ps, i) -> {
                        ps.setString(1, "00000000-0000-7000-8000-%012x".formatted(i));
                        ps.setString(2, i % 5 == 0 ? "FAILED" : "SUCCEEDED");
                        for (int column = 3; column <= 5; column++) {
                            ps.setObject(column, delegate.splitTimestamp(end.minusSeconds(i * 9L)));
                        }
                    }
            );
            var counted = new PerformanceDataSource(pool);
            var store = new JdbcHistoryStore(counted, delegate);
            JobMetadataPerformanceScenario.environment(pool);
            for (int hours : new int[]{1, 6, 24}) {
                for (int callers : new int[]{1, 4}) {
                    for (int block = 0; block <= BLOCKS; block++) {
                        measure(
                                counted, "history-" + hours + "h", block, SAMPLES, callers, 0, ignored -> {
                                    var result = store.activityHistory(hours, end);
                                    assertThat(result.buckets().stream().mapToLong(b -> b.failed()).sum()).isEqualTo(80L * hours);
                                    assertThat(result.buckets().stream().mapToLong(b -> b.succeeded()).sum()).isEqualTo(
                                            320L * hours);
                                }
                        );
                    }
                }
                Instant start = end.minusSeconds(hours * 3600L);
                var params = new MapSqlParameterSource("start", delegate.splitTimestamp(start))
                        .addValue("end", delegate.splitTimestamp(end));
                for (int i = 1; i < 24; i++) {
                    params.addValue("edge" + i, delegate.splitTimestamp(start.plusSeconds(hours * 150L * i)));
                }
                if (h2) {
                    var plan = new NamedParameterJdbcTemplate(pool).query(
                            "EXPLAIN ANALYZE " + JdbcHistoryStore.ACTIVITY_SQL,
                            params, (rs, row) -> rs.getString(1)
                    );
                    Files.writeString(OUTPUT.resolve("plan-" + hours + "h.txt"), String.join("\n", plan));
                } else {
                    BindingQueryPlanScenario.capture(
                            pool, ScenarioBackend.current(), OUTPUT, "plan-" + hours + "h",
                            JdbcHistoryStore.ACTIVITY_SQL, params
                    );
                }
            }
        }
    }
}
