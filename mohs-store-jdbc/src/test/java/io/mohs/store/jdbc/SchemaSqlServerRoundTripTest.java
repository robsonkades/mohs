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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import io.mohs.store.jdbc.delegate.SqlServerJdbcDelegate;

/**
 * Proves that the schema (all of it, not only what {@code JdbcWorkQueue} touches) and each store's DML
 * round-trip against a real SQL Server, not just H2 and Postgres — in particular
 * {@code mohs_execution.payload}/{@code mohs_execution.last_attempt_error} ({@code NVARCHAR(MAX)}, not
 * {@code CLOB}/{@code TEXT}, which are deprecated on SQL Server) and the
 * {@code DATETIME2}/{@code NVARCHAR}/{@code BIT} columns (see schema-sqlserver.sql).
 */
@Tag("docker")
class SchemaSqlServerRoundTripTest extends JdbcSchemaRoundTripContract {

    @BeforeEach
    void setUp() {
        setUpSchema(SqlServerTestSupport.freshSchema(), new SqlServerJdbcDelegate());
    }
}
