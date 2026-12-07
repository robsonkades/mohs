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

import io.mohs.core.execution.ExecutionId;
import io.mohs.core.job.JobKey;
import io.mohs.engine.WorkQueue;
import io.mohs.store.jdbc.delegate.PostgresJdbcDelegate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The claim in the form only Tier 1 has — a SINGLE statement
 * ({@code WITH picked … DELETE … RETURNING → INSERT}) — plus the split tables'
 * {@code TIMESTAMPTZ}/{@code OffsetDateTime} crossing. The shared-semantics scenarios live in
 * {@code JdbcWorkQueueTest} (H2, portable form); what stays here are the ones that prove Postgres's
 * FORM.
 */
@Tag("docker")
class JdbcWorkQueuePostgresTest extends JdbcWorkQueueContract {

    @BeforeEach
    void setUp() {
        setUpQueue(
                PostgresTestSupport.freshSchema(),
                new PostgresJdbcDelegate(),
                "01991337-0000-7000-8000-00000000006f",
                "01991337-0000-7000-8000-000000000067"
        );
    }

    @Test
    void singleStatementClaimMovesQueueEntriesIntoLeases() {
        ready(
                entry("01991337-0000-7000-8000-000000000033", "job-a", 10, 1, NOW.minusSeconds(10)),
                entry("01991337-0000-7000-8000-00000000003c", "job-a", 20, 2, NOW.minusSeconds(20)),
                entry("01991337-0000-7000-8000-000000000030", "job-a", 10, 1, NOW.plusSeconds(60))
        );

        List<WorkQueue.ClaimedWork> claimed = queue.claim(
                0,
                "01991337-0000-7000-8000-00000000006f",
                10,
                List.of(),
                NOW
        );

        // The ORDER is pinned on purpose: an INSERT's RETURNING guarantees no order, so the statement
        // returns from the ordered SELECT over picked — the port's contract is the same in all four
        // delegates
        assertThat(claimed).extracting(w -> w.executionId().value())
                .containsExactly("01991337-0000-7000-8000-000000000033", "01991337-0000-7000-8000-00000000003c");
        assertThat(claimed).filteredOn(w -> w.executionId().value().equals("01991337-0000-7000-8000-00000000003c"))
                .singleElement().satisfies(w -> assertThat(w.attemptNumber()).isEqualTo(2));
        assertThat(rawJdbcTemplate.queryForList(
                "SELECT execution_id FROM mohs_work WHERE work_state = 'READY'",
                String.class
        ))
                .containsExactly("01991337-0000-7000-8000-000000000030");
        assertThat(rawJdbcTemplate.queryForList(
                "SELECT execution_id FROM mohs_work WHERE work_state = 'LEASED' AND  node_id = '01991337-0000-7000-8000-00000000006f'",
                String.class
        ))
                .containsExactlyInAnyOrder(
                        "01991337-0000-7000-8000-000000000033",
                        "01991337-0000-7000-8000-00000000003c"
                );
    }

    @Test
    void singleStatementClaimRestrictsCandidateJobs() {
        ready(
                entry("01991337-0000-7000-8000-000000000043", "job-open", 20, 1, NOW.minusSeconds(2)),
                entry("01991337-0000-7000-8000-000000000027", "job-closed", 10, 1, NOW.minusSeconds(1))
        );

        List<WorkQueue.ClaimedWork> claimed = queue.claim(
                0,
                "01991337-0000-7000-8000-00000000006f",
                10,
                List.of(JobKey.of("job-open")),
                NOW
        );

        assertThat(claimed).extracting(w -> w.executionId().value()).containsExactly(
                "01991337-0000-7000-8000-000000000043");
        assertThat(rawJdbcTemplate.queryForList(
                "SELECT execution_id FROM mohs_work WHERE work_state = 'READY'",
                String.class
        ))
                .containsExactly("01991337-0000-7000-8000-000000000027");
    }

    /**
     * The UTC OffsetDateTime crossing: the instant crosses the TIMESTAMPTZ column verbatim, regardless of the session's zone.
     */
    @Test
    void visibleAtRoundTripsThroughTimestamptzVerbatim() {
        Instant visibleAt = Instant.parse("2026-11-01T05:30:00.123456Z");
        ready(entry("01991337-0000-7000-8000-00000000004a", "job-a", 20, 1, visibleAt));

        Instant readBack = rawJdbcTemplate.queryForObject(
                        "SELECT visible_at FROM mohs_work WHERE work_state = 'READY' AND  execution_id = '01991337-0000-7000-8000-00000000004a'",
                        OffsetDateTime.class
                )
                .toInstant();

        assertThat(readBack).isEqualTo(visibleAt);
    }

    /**
     * The heart of a multi-node claim (JCIP ch. 12 — controlled interleaving, not a race): another
     * transaction holds an entry's lock; the claim SKIPS the locked row without blocking — the CTE's
     * {@code SKIP LOCKED} doing the work that was measured under load.
     */
    @Test
    void claimSkipsRowsLockedByAConcurrentClaimant() throws Exception {
        ready(
                entry("01991337-0000-7000-8000-000000000036", "job-a", 10, 1, NOW.minusSeconds(2)),
                entry("01991337-0000-7000-8000-00000000002f", "job-a", 20, 1, NOW.minusSeconds(1))
        );
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            try (Statement st = other.createStatement()) {
                st.execute(
                        "SELECT execution_id FROM mohs_work WHERE work_state = 'READY' AND  execution_id = '01991337-0000-7000-8000-000000000036' FOR UPDATE");

                assertThat(queue.claim(0, "01991337-0000-7000-8000-000000000067", 10, List.of(), NOW))
                        .extracting(w -> w.executionId().value())
                        .containsExactly("01991337-0000-7000-8000-00000000002f");
            } finally {
                other.rollback();
            }
        }
    }

    @Test
    void requeueFenceHoldsOnPostgresToo() {
        ready(entry("01991337-0000-7000-8000-00000000001c", "job-a", 20, 1, NOW.minusSeconds(1)));
        queue.claim(0, "01991337-0000-7000-8000-00000000006f", 10, List.of(), NOW);

        assertThat(queue.requeue(List.of(new WorkQueue.Requeue(
                ExecutionId.of("01991337-0000-7000-8000-00000000001c"),
                "01991337-0000-7000-8000-00000000006f",
                "01991337-0000-7000-8000-000000000085",
                1,
                NOW
        )))).isZero();
        assertThat(queue.requeue(List.of(new WorkQueue.Requeue(
                ExecutionId.of("01991337-0000-7000-8000-00000000001c"),
                "01991337-0000-7000-8000-00000000006f",
                rawJdbcTemplate.queryForObject(
                        "SELECT claim_token FROM mohs_work WHERE work_state = 'LEASED' AND  execution_id = ?",
                        String.class,
                        ExecutionId.of("01991337-0000-7000-8000-00000000001c").value()
                ),
                1,
                NOW
        )))).isEqualTo(1);
    }
}
