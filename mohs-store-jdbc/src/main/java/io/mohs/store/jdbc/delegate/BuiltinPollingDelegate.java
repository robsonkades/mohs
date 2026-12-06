/*
 * Copyright 2026 The Mohs Authors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy at https://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software distributed under
 * the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND.
 */
package io.mohs.store.jdbc.delegate;

/**
 * The built-in clocks return a scalar SELECT and read its value by column index.
 */
interface BuiltinPollingDelegate extends JdbcDelegate {
    @Override
    default String liveSessionObservation() {
        return "SELECT (" + nowQuery() + "), expires_at FROM mohs_nodes "
                + "WHERE node_id = :nodeId AND state = :state AND revoked = :revoked";
    }

    @Override
    default String visibleShardSample() {
        return """
                SELECT shard FROM mohs_work
                WHERE work_state = 'READY' AND shard IN (:shards) AND visible_at <= :now
                LIMIT :limit
                """;
    }
}
