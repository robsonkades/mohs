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

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import io.mohs.core.execution.ExecutionId;
import io.mohs.engine.WorkQueue;
import io.mohs.store.jdbc.delegate.MySqlJdbcDelegate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The claim's portable form against a real MySQL (Tier 2) — the complete semantics live in {@code JdbcWorkQueueTest} (H2, same form).
 */
@Tag("docker")
class JdbcWorkQueueMySqlTest extends JdbcWorkQueueContract {

    @BeforeEach
    void setUp() {
        setUpQueue(
                MySqlTestSupport.freshSchema(),
                new MySqlJdbcDelegate(),
                "01991337-0000-7000-8000-00000000006d"
        );
    }

    @Test
    void claimMovesQueueEntriesIntoLeasesInOrder() {
        ready(
                entry("01991337-0000-7000-8000-00000000003c", "job-a", 20, 1, NOW.minusSeconds(20)),
                entry("01991337-0000-7000-8000-000000000033", "job-a", 10, 2, NOW.minusSeconds(10)),
                entry("01991337-0000-7000-8000-000000000030", "job-a", 10, 1, NOW.plusSeconds(60))
        );

        List<WorkQueue.ClaimedWork> claimed = queue.claim(
                0,
                "01991337-0000-7000-8000-00000000006d",
                10,
                List.of(),
                NOW
        );

        assertThat(claimed).extracting(w -> w.executionId().value())
                .containsExactly("01991337-0000-7000-8000-000000000033", "01991337-0000-7000-8000-00000000003c");
        assertThat(rawJdbcTemplate.queryForList(
                "SELECT execution_id FROM mohs_work WHERE work_state = 'READY'",
                String.class
        ))
                .containsExactly("01991337-0000-7000-8000-000000000030");
        assertThat(rawJdbcTemplate.queryForObject(
                "SELECT attempt FROM mohs_work WHERE work_state = 'LEASED' AND  execution_id = '01991337-0000-7000-8000-000000000033'",
                Integer.class
        )).isEqualTo(2);
    }

    @Test
    void requeueFenceHoldsOnMySqlToo() {
        ready(entry("01991337-0000-7000-8000-00000000001c", "job-a", 20, 1, NOW.minusSeconds(1)));
        queue.claim(0, "01991337-0000-7000-8000-00000000006d", 10, List.of(), NOW);

        assertThat(queue.requeue(List.of(new WorkQueue.Requeue(
                ExecutionId.of("01991337-0000-7000-8000-00000000001c"),
                "01991337-0000-7000-8000-00000000006d",
                "01991337-0000-7000-8000-000000000085",
                1,
                NOW
        )))).isZero();
        assertThat(queue.requeue(List.of(new WorkQueue.Requeue(
                ExecutionId.of("01991337-0000-7000-8000-00000000001c"),
                "01991337-0000-7000-8000-00000000006d",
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
