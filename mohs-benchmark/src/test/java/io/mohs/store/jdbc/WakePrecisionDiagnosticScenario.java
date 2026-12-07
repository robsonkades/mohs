/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import io.mohs.core.MohsLifecycle;
import io.mohs.core.SubmissionOptions;
import io.mohs.core.TimePrecision;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.job.JobRef;
import io.mohs.core.resource.MohsRunner;
import io.mohs.core.schedule.Misfire;
import io.mohs.core.schedule.OnDemandSpec;
import io.mohs.engine.HandlerRegistry;
import io.mohs.engine.MohsImpl;
import io.mohs.engine.RateLimitStore;
import io.mohs.engine.RunnerRegistry;
import io.mohs.engine.SubmissionStore;
import io.mohs.store.jdbc.delegate.H2JdbcDelegate;
import io.mohs.test.MutableClock;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Replays the original 21-case diagnostic against the corrected immediate-wake contract.
 */
class WakePrecisionDiagnosticScenario {
    @Test
    void immediateWakeSurvivesSubMicrosecondReceiptRounding() throws Exception {
        var output = new ArrayList<Map<String, Object>>();
        for (int advance : new int[]{0, 1000}) {
            for (int fraction = 0; fraction < 1000; fraction += 100) {
                output.add(run(fraction, advance, false));
            }
        }
        output.add(run(400, 1000, true));
        Files.writeString(
                Path.of(System.getProperty("mohs.perf.output"), "wake-precision-reproduction.json"),
                JsonMapper.builder().build().writerWithDefaultPrettyPrinter().writeValueAsString(output)
        );
        assertThat(output).hasSize(21);
    }

    private Map<String, Object> run(int fraction, int advance, boolean future) {
        Instant now = Instant.parse("2026-11-19T12:00:00Z").plusNanos(fraction);
        var clock = MutableClock.startingAt(now);
        var source = new DriverManagerDataSource(
                "jdbc:h2:mem:wake-" + fraction + "-" + advance + "-" + future + ";DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );
        new ResourceDatabasePopulator(new ClassPathResource("schema-h2.sql")).execute(source);
        var dialect = new H2JdbcDelegate();
        var jobs = new JdbcJobStore(source, clock, dialect);
        var reference = JobRef.of("precision", String.class);
        var handlers = new HandlerRegistry();
        handlers.register(
                reference.key(), (_, _) -> {
                }, String.class
        );
        jobs.upsert(JobDefinition.of("precision", new OnDemandSpec(), JobOptions.defaults(), Misfire.IGNORE, false));
        var store = new JdbcSubmissionStore(source, dialect, Duration.ofDays(7));
        SubmissionStore controlled = (executions, batch, durable) -> store.accept(
                executions, batch, () -> {
                    clock.advance(Duration.ofNanos(advance));
                    durable.run();
                }
        );
        var wakes = new AtomicInteger();
        try (var runners = new RunnerRegistry(List.of(MohsRunner.io("io").build()))) {
            var facade = new MohsImpl(
                    jobs,
                    new JdbcWorkQueue(source, dialect),
                    new JdbcHistoryStore(source, dialect),
                    new JdbcLeaseStore(source, dialect),
                    controlled,
                    new JdbcNodeStore(source, dialect),
                    mock(RateLimitStore.class),
                    handlers,
                    clock,
                    mock(MohsLifecycle.class),
                    new JdbcBatchStore(source, dialect),
                    runners,
                    wakes::incrementAndGet,
                    List.of(),
                    Runnable::run
            );
            var receipt = future ? facade.scheduleAfter(
                    reference,
                    "input",
                    Duration.ofSeconds(1),
                    SubmissionOptions.defaults()
            )
                    : facade.enqueue(reference, "input", SubmissionOptions.defaults());
            assertThat(receipt.scheduledAt()).isEqualTo(TimePrecision.eligible(future ? now.plusSeconds(1) : now));
            assertThat(new JdbcTemplate(source).queryForObject(
                    "SELECT COUNT(*) FROM mohs_execution",
                    Integer.class
            )).isEqualTo(1);
            int expected = future ? 0 : 1;
            assertThat(wakes.get()).as(
                    "fraction=%s advance=%s future=%s",
                    fraction,
                    advance,
                    future
            ).isEqualTo(expected);
            return Map.of(
                    "fractionNanos", fraction, "advanceAfterCommitNanos", advance, "future", future,
                    "scheduledAt", receipt.scheduledAt().toString(), "callbackClock", clock.instant().toString(),
                    "wakes", wakes.get(), "persisted", true
            );
        }
    }
}
