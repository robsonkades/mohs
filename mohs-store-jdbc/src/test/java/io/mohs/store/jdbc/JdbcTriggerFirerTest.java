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
package io.mohs.store.jdbc;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;

import org.h2.jdbcx.JdbcDataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.json.JsonMapper;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.execution.Execution;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.execution.ExecutionState;
import io.mohs.core.execution.Priority;
import io.mohs.core.job.JobKey;
import io.mohs.core.schedule.IntervalSpec;
import io.mohs.core.schedule.Misfire;
import io.mohs.store.jdbc.delegate.H2JdbcDelegate;
import io.mohs.test.MutableClock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link JdbcSubmissionStore} — the transactional CAS over the split tables: the {@code next_fire_at}
 * advance, history ({@code mohs_execution}) and the queue ({@code mohs_ready}) all win or lose together.
 */
class JdbcTriggerFirerTest {

    private static final Instant NOW = Instant.parse("2026-08-15T12:00:00Z");

    record Handler() {
    }

    private DataSource dataSource;
    private MutableClock clock;
    private JdbcJobStore jobStore;
    private JdbcSubmissionStore firer;
    private JdbcTemplate rawJdbc;

    @BeforeEach
    void setUp() {
        dataSource = freshH2DataSource();
        clock = new MutableClock(NOW, ZoneId.of("UTC"));
        jobStore = new JdbcJobStore(dataSource, clock, new H2JdbcDelegate());
        JdbcHistoryStore historyStore = new JdbcHistoryStore(dataSource, new H2JdbcDelegate());
        JdbcWorkQueue workQueue = new JdbcWorkQueue(dataSource, new H2JdbcDelegate());
        firer = new JdbcSubmissionStore(dataSource, new H2JdbcDelegate(), Duration.ofDays(7));
        rawJdbc = new JdbcTemplate(dataSource);
    }

    private static DataSource freshH2DataSource() {
        JdbcDataSource h2 = new JdbcDataSource();
        h2.setURL("jdbc:h2:mem:trigger-firer-test-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        h2.setUser("sa");
        h2.setPassword("");
        new ResourceDatabasePopulator(new ClassPathResource("schema-h2.sql")).execute(h2);
        return h2;
    }

    /**
     * The upsert arms the trigger at {@code NOW + 1min} — the value the tests observe.
     */
    private Instant armEveryMinuteJob(String jobKey) {
        jobStore.upsert(JobDefinition.of(
                jobKey,
                new IntervalSpec(Duration.ofMinutes(1), false),
                JobOptions.defaults(),
                Misfire.IGNORE,
                false
        ));
        return NOW.plus(Duration.ofMinutes(1));
    }

    private static Execution occurrence(String id, String jobKey, Instant scheduledAt) {
        return Execution.enqueued(
                ExecutionId.of(id), JobKey.of(jobKey), scheduledAt, Execution.SCHEDULER_ACTOR,
                Priority.NORMAL
        );
    }

    private @Nullable Instant nextFireAtOf(String jobKey) {
        LocalDateTime stored = rawJdbc.queryForObject(
                "SELECT next_fire_at FROM mohs_job_definitions WHERE job_key = ?", LocalDateTime.class, jobKey);
        return stored == null ? null : JdbcTimestamps.fromUtcLocalDateTime(stored);
    }

    private @Nullable String historyStateOf(String id) {
        List<String> states = rawJdbc.queryForList(
                "SELECT state FROM mohs_execution WHERE execution_id = ?", String.class, id);
        return states.isEmpty() ? null : states.get(0);
    }

    @Test
    void fireAdvancesTheTriggerAndInsertsTheOccurrences() {
        Instant observed = armEveryMinuteJob("poll");
        Instant newNextFire = observed.plus(Duration.ofMinutes(1));

        boolean fired = firer.fire(
                JobKey.of("poll"), 1L, observed, newNextFire,
                List.of(occurrence("01991337-0000-7000-8000-000000000074", "poll", observed)), observed
        );

        assertThat(fired).isTrue();
        assertThat(nextFireAtOf("poll")).isEqualTo(newNextFire);
        // Advisory history plus a queue entry due at scheduledAt — the enqueue unit
        assertThat(historyStateOf("01991337-0000-7000-8000-000000000074")).isEqualTo("PENDING");
        assertThat(rawJdbc.queryForObject(
                "SELECT actor FROM mohs_execution WHERE execution_id = '01991337-0000-7000-8000-000000000074'",
                String.class
        ))
                .isEqualTo(Execution.SCHEDULER_ACTOR);
        assertThat(rawJdbc.queryForObject(
                "SELECT visible_at FROM mohs_work WHERE work_state = 'READY' AND  execution_id = '01991337-0000-7000-8000-000000000074'",
                LocalDateTime.class
        ))
                .isEqualTo(JdbcTimestamps.toUtcLocalDateTime(observed));
        // createdAt = the firing's now, not the scheduledAt
        assertThat(rawJdbc.queryForObject(
                "SELECT created_at FROM mohs_execution WHERE execution_id = '01991337-0000-7000-8000-000000000074'",
                LocalDateTime.class
        ))
                .isEqualTo(JdbcTimestamps.toUtcLocalDateTime(observed));
    }

    /**
     * The race between nodes: whoever observes a next_fire_at that has already advanced loses and inserts nothing.
     */
    @Test
    void fireLosesWhenTheObservedTriggerIsStale() {
        Instant observed = armEveryMinuteJob("poll");
        Instant stale = observed.minus(Duration.ofMinutes(1));

        boolean fired = firer.fire(
                JobKey.of("poll"), 1L, stale, observed,
                List.of(occurrence("01991337-0000-7000-8000-000000000074", "poll", stale)), NOW
        );

        assertThat(fired).isFalse();
        assertThat(nextFireAtOf("poll")).isEqualTo(observed);
        assertThat(historyStateOf("01991337-0000-7000-8000-000000000074")).isNull();
    }

    /**
     * fixed-delay: the plan disarms the trigger — the completion rearms it.
     */
    @Test
    void fireCanDisarmTheTrigger() {
        Instant observed = armEveryMinuteJob("poll");

        boolean fired = firer.fire(
                JobKey.of("poll"), 1L, observed, null,
                List.of(occurrence("01991337-0000-7000-8000-000000000074", "poll", observed)), observed
        );

        assertThat(fired).isTrue();
        assertThat(nextFireAtOf("poll")).isNull();
    }

    /**
     * A Mohs.remove between the sweep and the CAS: the retired predicate prevents materialising a zombie occurrence the remove's cancel can no longer reach.
     */
    @Test
    void fireLosesWhenTheJobWasRetiredAfterTheSweep() {
        Instant observed = armEveryMinuteJob("poll");
        jobStore.remove(JobKey.of("poll"));

        boolean fired = firer.fire(
                JobKey.of("poll"), 1L, observed, observed.plus(Duration.ofMinutes(1)),
                List.of(occurrence("01991337-0000-7000-8000-000000000074", "poll", observed)), observed
        );

        assertThat(fired).isFalse();
        assertThat(historyStateOf("01991337-0000-7000-8000-000000000074")).isNull();
    }

    /**
     * The advance and the insert are atomic: a failing insert undoes the advance — the occurrence is not lost, and the next tick tries again.
     */
    @Test
    void aFailedInsertRollsBackTheAdvance() {
        Instant observed = armEveryMinuteJob("poll");
        // The second occurrence collides with a pre-existing execution — the primary key is violated in record
        rawJdbc.update(
                """
                        INSERT INTO mohs_execution (execution_id, job_key, state, scheduled_at, created_at, actor, payload, input_contract)
                        VALUES ('01991337-0000-7000-8000-000000000075', 'poll', 'PENDING', ?, ?, 'test', '{}', 'java.lang.Object')
                        """, JdbcTimestamps.toUtcLocalDateTime(NOW), JdbcTimestamps.toUtcLocalDateTime(NOW)
        );

        assertThatThrownBy(() -> firer.fire(
                JobKey.of("poll"), 1L, observed, observed.plus(Duration.ofMinutes(1)),
                List.of(
                        occurrence("01991337-0000-7000-8000-000000000074", "poll", observed),
                        occurrence("01991337-0000-7000-8000-000000000075", "poll", observed)
                ), observed
        ))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(nextFireAtOf("poll")).isEqualTo(observed);
        assertThat(historyStateOf("01991337-0000-7000-8000-000000000074")).isNull();
    }
}
