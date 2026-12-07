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
import io.mohs.engine.HistoryStore;
import io.mohs.store.jdbc.delegate.MySqlJdbcDelegate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves that the schema (all of it, not only what {@code JdbcWorkQueue} touches) and each store's DML
 * round-trip against a real MySQL, not just H2 and Postgres — in particular
 * {@code mohs_execution.payload}/{@code mohs_execution.last_attempt_error} ({@code TEXT}) and the {@code DATETIME}
 * columns (MySQL does not use {@code TIMESTAMP} — see schema-mysql.sql).
 */
@Tag("docker")
class SchemaMySqlRoundTripTest extends JdbcSchemaRoundTripContract {

    @BeforeEach
    void setUp() {
        setUpSchema(MySqlTestSupport.freshSchema(), new MySqlJdbcDelegate());
    }

    /**
     * Every table declares its character set, so the two statements that compare {@code job_key}
     * across tables never meet an "Illegal mix of collations" on a server whose default is not
     * {@code utf8mb4}. The five tables of the table split forgot the clause once. The assertion is
     * "the same collation as the first table", not "some utf8mb4 collation": two utf8mb4 collations
     * mix just as illegally as utf8mb4 and latin1 do.
     */
    @Test
    void everyTableSharesTheCollationOfTheFirstOne() {
        List<String> tables = new JdbcTemplate(dataSource).queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()"
                        + " AND table_name LIKE 'mohs_%' AND table_collation <> (SELECT t.table_collation"
                        + " FROM information_schema.tables t WHERE t.table_schema = DATABASE()"
                        + " AND t.table_name = 'mohs_job_definitions')", String.class
        );

        assertThat(tables).as("tables whose collation differs from mohs_job_definitions").isEmpty();
    }

    /**
     * A plain DATETIME (no fraction) would round this to the second — this proves DATETIME(6) preserves the microsecond.
     */
    @Test
    void historyStoreRoundTripsSubSecondPrecision() {
        storeWelcomeEmailJob();
        var store = new JdbcHistoryStore(dataSource, delegate);
        var id = ExecutionId.of("01991337-0000-7000-8000-000000000003");
        Instant scheduledAt = Instant.parse("2026-08-13T00:00:00.123456Z");

        submitEmail(id, scheduledAt, null);

        assertThat(store.findHeads(List.of(id)))
                .singleElement()
                .extracting(HistoryStore.ExecutionHead::scheduledAt)
                .isEqualTo(scheduledAt);
    }
}
