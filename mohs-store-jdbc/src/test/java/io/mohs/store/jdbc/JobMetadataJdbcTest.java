package io.mohs.store.jdbc;

import io.mohs.core.definition.JobDefinition;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.schedule.IntervalSpec;
import io.mohs.core.schedule.Misfire;
import io.mohs.engine.JobBinding;
import io.mohs.engine.JobDefinitions;
import io.mohs.test.MutableClock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class JobMetadataJdbcTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @ParameterizedTest(name = "{0}")
    @MethodSource("io.mohs.store.jdbc.JdbcJobBindingTest#backends")
    void metadataRoundTripsWithoutRearmingOrUnpausing(JdbcJobBindingTest.Backend backend) {
        var store = new JdbcJobStore(backend.dataSource(), MutableClock.startingAt(NOW), backend.delegate());
        var initial = definition(JobOptions.defaults());
        store.upsert(initial);
        var before = store.find(initial.key()).orElseThrow();
        assertThat(before.definition().description()).isNull();
        assertThat(before.definition().owner()).isNull();
        store.pause(initial.key());
        var options = JobOptions.defaults().withDescription("Conciliação • pagamentos 🧾")
                .withOwner("Operações financeiras");
        store.upsert(definition(options));
        var stored = store.find(initial.key()).orElseThrow();
        assertThat(stored.paused()).isTrue();
        assertThat(stored.nextFireAt()).isEqualTo(before.nextFireAt());
        assertThat(stored.scheduleRevision()).isEqualTo(before.scheduleRevision());
        assertThat(stored.definition()).isEqualTo(definition(options));
        assertThat(JobDefinitions.options(stored.definition())).isEqualTo(options);
        try (var all = store.findAll()) {
            assertThat(all.toList()).containsExactly(stored);
        }
        var restarted = new JdbcJobStore(backend.dataSource(), MutableClock.startingAt(NOW), backend.delegate());
        assertThat(restarted.find(initial.key())).contains(stored);
        restarted.resume(initial.key());
        assertThat(restarted.findDueRecurring(NOW.plus(Duration.ofDays(2)), 10).jobs())
                .extracting(job -> job.definition().description()).containsExactly(options.description());
        // The bound path used by scheduleRecurring must preserve metadata as well.
        restarted.upsertBound(
                definition(options.withOwner("Tesouraria")),
                new JobBinding(initial.key(), initial.key(), null)
        );
        assertThat(restarted.find(initial.key()).orElseThrow().definition().owner()).isEqualTo("Tesouraria");
        restarted.upsert(definition(options.withDescription(null).withOwner(null)));
        var cleared = restarted.find(initial.key()).orElseThrow().definition();
        assertThat(cleared.description()).isNull();
        assertThat(cleared.owner()).isNull();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("io.mohs.store.jdbc.JdbcJobBindingTest#backends")
    void maximumUnicodeMetadataFitsAllSchemas(JdbcJobBindingTest.Backend backend) {
        var store = new JdbcJobStore(backend.dataSource(), MutableClock.startingAt(NOW), backend.delegate());
        var definition = definition(JobOptions.defaults().withDescription("á".repeat(2000)).withOwner("ó".repeat(255)));
        store.upsert(definition);
        assertThat(store.find(definition.key()).orElseThrow().definition()).isEqualTo(definition);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("io.mohs.store.jdbc.JdbcJobBindingTest#backends")
    void explicitExpansionPreservesExistingRowsAndOldReadProjection(JdbcJobBindingTest.Backend backend) {
        var store = new JdbcJobStore(backend.dataSource(), MutableClock.startingAt(NOW), backend.delegate());
        var initial = definition(JobOptions.defaults());
        store.upsert(initial);
        store.pause(initial.key());
        var jdbc = new JdbcTemplate(backend.dataSource());
        // Reconstruct the immediately preceding pre-release schema in a disposable database only.
        jdbc.execute("ALTER TABLE mohs_job_definitions DROP COLUMN description");
        jdbc.execute("ALTER TABLE mohs_job_definitions DROP COLUMN owner");
        var before = jdbc.queryForMap(
                "SELECT job_key, name, paused, next_fire_at, schedule_revision FROM mohs_job_definitions");
        new ResourceDatabasePopulator(new ClassPathResource(
                "schema-changes/job-metadata/" + backend.name() + ".sql")).execute(backend.dataSource());
        assertThat(jdbc.queryForMap(
                "SELECT job_key, name, paused, next_fire_at, schedule_revision FROM mohs_job_definitions"))
                .isEqualTo(before);
        assertThat(store.find(initial.key()).orElseThrow().definition()).isEqualTo(initial);
        var updated = definition(JobOptions.defaults().withDescription("Fechamento").withOwner("Financeiro"));
        store.upsert(updated);
        // Rolling back the application keeps the nullable columns; no destructive contraction is needed.
        assertThat(jdbc.queryForMap(
                "SELECT job_key, name, paused, next_fire_at, schedule_revision FROM mohs_job_definitions"))
                .isEqualTo(before);
        jdbc.update("UPDATE mohs_job_definitions SET name = ? WHERE job_key = ?", "Old writer", initial.key().value());
        assertThat(store.find(initial.key()).orElseThrow().definition().description()).isEqualTo("Fechamento");
        assertThat(store.find(initial.key()).orElseThrow().definition().owner()).isEqualTo("Financeiro");
        new ResourceDatabasePopulator(new ClassPathResource("schema-" + backend.name() + ".sql")).execute(backend.dataSource());
        assertThat(store.find(initial.key()).orElseThrow().definition().owner()).isEqualTo("Financeiro");
    }

    private static JobDefinition definition(JobOptions options) {
        return JobDefinition.of(
                "metadata",
                new IntervalSpec(Duration.ofHours(1), false),
                options,
                Misfire.IGNORE,
                false
        );
    }
}
