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
import io.mohs.store.jdbc.delegate.JdbcDelegate;
import io.mohs.store.jdbc.delegate.SqlServerJdbcDelegate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

/**
 * The claim's T-SQL sweep ({@code TOP} plus {@code UPDLOCK, ROWLOCK, READPAST}) against a real SQL Server (Tier 2).
 */
@Tag("docker")
class JdbcWorkQueueSqlServerTest extends JdbcWorkQueueContract {

    @BeforeEach
    void setUp() {
        setUpQueue(
                SqlServerTestSupport.freshSchema(),
                new SqlServerJdbcDelegate(),
                "01991337-0000-7000-8000-00000000006c",
                "01991337-0000-7000-8000-000000000067"
        );
    }

    @Test
    void aDelegateWithoutShardSamplingUsesItsExistingVisibilityQuery() {
        var delegate = mock(JdbcDelegate.class, CALLS_REAL_METHODS);
        var legacyQueue = new JdbcWorkQueue(dataSource, delegate);
        List<Integer> owned = List.of(0, 1);
        assertThat(legacyQueue.visibleShards(owned, NOW)).isEmpty();

        ready(entry("01991337-0000-7000-8000-00000000003c", "job-a", 20, 1, NOW));
        assertThat(legacyQueue.visibleShards(owned, NOW)).containsExactlyInAnyOrder(0, 1);
    }

    @Test
    void claimMovesQueueEntriesIntoLeasesInOrder() {
        ready(
                entry("01991337-0000-7000-8000-00000000003c", "job-a", 20, 1, NOW.minusSeconds(20)),
                entry("01991337-0000-7000-8000-000000000033", "job-a", 10, 2, NOW.minusSeconds(10)),
                entry("01991337-0000-7000-8000-000000000034", "job-closed", 0, 1, NOW.minusSeconds(30))
        );

        List<WorkQueue.ClaimedWork> claimed = queue.claim(
                0,
                "01991337-0000-7000-8000-00000000006c",
                10,
                List.of(JobKey.of("job-a")),
                NOW
        );

        assertThat(claimed).extracting(w -> w.executionId().value())
                .containsExactly("01991337-0000-7000-8000-000000000033", "01991337-0000-7000-8000-00000000003c");
        assertThat(rawJdbcTemplate.queryForList(
                "SELECT execution_id FROM mohs_work WHERE work_state = 'READY'",
                String.class
        ))
                .containsExactly("01991337-0000-7000-8000-000000000034");
        assertThat(rawJdbcTemplate.queryForObject(
                "SELECT attempt FROM mohs_work WHERE work_state = 'LEASED' AND  execution_id = '01991337-0000-7000-8000-000000000033'",
                Integer.class
        )).isEqualTo(2);
    }

    /**
     * The lock here sits on the CLUSTERED key only (a seek by execution_id — the shape a mid-flight
     * {@code cancelQueued} holds), so the covering seek on {@code idx_mohs_ready_claim} still PICKS the
     * row: what makes the claim skip it instead of blocking is the {@code READPAST} on the DELETE
     * target, not the one on the pick. A concurrent claimant, by contrast, holds the claim-index key
     * and is skipped at the pick — {@code ConcurrentClaimAcrossDialectsTest} pins that. Losing either
     * hint passes green through the rest of the suite and becomes a lock wait against a cancel, or a
     * peer, in production (JCIP ch. 12, controlled interleaving).
     */
    @Test
    void claimSkipsARowAnotherTransactionHoldsAtTheClusteredKey() throws Exception {
        ready(
                entry("01991337-0000-7000-8000-000000000036", "job-a", 10, 1, NOW.minusSeconds(2)),
                entry("01991337-0000-7000-8000-00000000002f", "job-a", 20, 1, NOW.minusSeconds(1))
        );
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            try (Statement st = other.createStatement()) {
                st.execute(
                        "SELECT execution_id FROM mohs_work WITH (UPDLOCK, ROWLOCK) WHERE work_state = 'READY' AND  execution_id = '01991337-0000-7000-8000-000000000036'");

                assertThat(queue.claim(0, "01991337-0000-7000-8000-000000000067", 10, List.of(), NOW))
                        .extracting(w -> w.executionId().value())
                        .containsExactly("01991337-0000-7000-8000-00000000002f");
            } finally {
                other.rollback();
            }
        }
    }

    @Test
    void requeueFenceHoldsOnSqlServerToo() {
        ready(entry("01991337-0000-7000-8000-00000000001c", "job-a", 20, 1, NOW.minusSeconds(1)));
        queue.claim(0, "01991337-0000-7000-8000-00000000006c", 10, List.of(), NOW);

        assertThat(queue.requeue(List.of(new WorkQueue.Requeue(
                ExecutionId.of("01991337-0000-7000-8000-00000000001c"),
                "01991337-0000-7000-8000-00000000006c",
                "01991337-0000-7000-8000-000000000085",
                1,
                NOW
        )))).isZero();
        assertThat(queue.requeue(List.of(new WorkQueue.Requeue(
                ExecutionId.of("01991337-0000-7000-8000-00000000001c"),
                "01991337-0000-7000-8000-00000000006c",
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
