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

import io.mohs.store.jdbc.delegate.PostgresJdbcDelegate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;

/**
 * Runs the store contracts against the PostgreSQL schema, including its {@code TEXT} payload
 * column and the bounded history sweep using a subquery with {@code LIMIT}.
 */
@Tag("docker")
class SchemaPostgresRoundTripTest extends JdbcSchemaRoundTripContract {

    @BeforeEach
    void setUp() {
        setUpSchema(PostgresTestSupport.freshSchema(), new PostgresJdbcDelegate());
    }
}
