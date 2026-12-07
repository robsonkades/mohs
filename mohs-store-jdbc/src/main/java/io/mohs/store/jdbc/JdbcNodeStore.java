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

import io.mohs.core.ClusterNodeCapacity;
import io.mohs.core.ClusterNodeCapacity.Reading;
import io.mohs.core.EngineState;
import io.mohs.core.GeneratedId;
import io.mohs.core.TimePrecision;
import io.mohs.engine.ExecutableCatalog;
import io.mohs.engine.NodeStore;
import io.mohs.engine.StoredNode;
import io.mohs.store.jdbc.delegate.JdbcDelegate;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Serializes renewal and irrevocable revocation against the current database time.
 */
public final class JdbcNodeStore implements NodeStore {
    private static final JsonMapper CAPACITY_JSON = JsonMapper.builder().build();
    private final NamedParameterJdbcTemplate jdbc;
    private final JdbcDelegate dialect;
    private final JdbcSessions sessions;
    private final TransactionTemplate transaction;

    /**
     * Uses the supplied database to register, renew and revoke node sessions.
     *
     * @param dataSource data source for the scheduler tables
     * @param dialect    SQL dialect for the configured database
     */
    public JdbcNodeStore(DataSource dataSource, JdbcDelegate dialect) {
        this.jdbc = JdbcSupport.tickTemplate(Objects.requireNonNull(dataSource, "dataSource"));
        this.dialect = Objects.requireNonNull(dialect, "dialect");
        this.sessions = new JdbcSessions(jdbc, dialect);
        this.transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setTimeout(JdbcSupport.TICK_STATEMENT_TIMEOUT_SECONDS);
    }

    @Override
    public StoredNode register(String nodeId,
            EngineState state,
            Duration ttl,
            ExecutableCatalog catalog) {
        return register(nodeId, state, ttl, catalog, null);
    }

    @Override
    public StoredNode register(String nodeId, EngineState state, Duration ttl, ExecutableCatalog catalog,
            @Nullable Reading capacity) {
        GeneratedId.require(nodeId, "nodeId");
        requireTtl(ttl);
        return Objects.requireNonNull(transaction.execute(_ -> {
            new JdbcCatalog(jdbc, dialect).join(Objects.requireNonNull(catalog, "catalog"));
            var existing = sessions.lock(nodeId);
            if (existing.isPresent()) {
                if (!sessions.active(existing.orElseThrow())) {
                    throw new NodeStore.SessionExpired();
                }
                return existing.orElseThrow();
            }
            Instant now = sessions.now();
            var node = new StoredNode(nodeId, state, now, now.plus(ttl), false);
            jdbc.update(dialect.insertNode(), parameters(node, capacity));
            return node;
        }));
    }

    @Override
    public Optional<Instant> observeLiveSession(String nodeId, EngineState state) {
        GeneratedId.require(nodeId, "nodeId");
        String sql = dialect.liveSessionObservation();
        if (sql == null) {
            return Optional.empty();
        }
        var parameters = new MapSqlParameterSource("nodeId", nodeId)
                .addValue("state", state.name())
                .addValue("revoked", false);
        return Objects.requireNonNull(jdbc.query(sql, parameters, rs -> {
            if (!rs.next()) {
                return Optional.empty();
            }
            Instant now = TimePrecision.observed(dialect.readNow(rs));
            Instant expiry = dialect.readSplitTimestamp(rs, "expires_at");
            return now.isBefore(expiry) ? Optional.of(now) : Optional.empty();
        }));
    }

    @Override
    public Optional<StoredNode> renew(String nodeId, EngineState state, Duration ttl) {
        return renew(nodeId, state, ttl, null);
    }

    @Override
    public Optional<StoredNode> renew(String nodeId, EngineState state, Duration ttl, @Nullable Reading capacity) {
        GeneratedId.require(nodeId, "nodeId");
        requireTtl(ttl);
        return Objects.requireNonNull(transaction.execute(_ -> {
            var current = sessions.lock(nodeId);
            Instant now = sessions.now();
            if (current.isEmpty() || !current.orElseThrow().validAt(now)) {
                return Optional.empty();
            }
            var renewed = new StoredNode(nodeId, state, now, now.plus(ttl), false);
            jdbc.update(dialect.heartbeatUpdate(), parameters(renewed, capacity));
            return Optional.of(renewed);
        }));
    }

    @Override
    public boolean revokeExpired(String nodeId) {
        return Boolean.TRUE.equals(transaction.execute(_ -> {
            var current = sessions.lock(nodeId);
            if (current.isEmpty()) {
                return false;
            }
            var node = current.orElseThrow();
            if (node.revoked()) {
                return true;
            }
            if (node.expiresAt().isAfter(sessions.now())) {
                return false;
            }
            jdbc.update(
                    "UPDATE mohs_nodes SET revoked = :revoked WHERE node_id = :nodeId",
                    new MapSqlParameterSource("nodeId", nodeId).addValue("revoked", true)
            );
            return true;
        }));
    }

    @Override
    public void stop(String nodeId) {
        transaction.executeWithoutResult(_ -> {
            if (sessions.lock(nodeId).isEmpty()) {
                return;
            }
            Instant now = sessions.now();
            jdbc.update(
                    "UPDATE mohs_nodes SET revoked = :revoked, state = :state, expires_at = :at WHERE node_id = :nodeId",
                    new MapSqlParameterSource("nodeId", nodeId).addValue("revoked", true)
                            .addValue("state", EngineState.STOPPED.name()).addValue(
                                    "at",
                                    JdbcTimestamps.toUtcLocalDateTime(now)
                            )
            );
        });
    }

    @Override
    public List<ClusterNodeCapacity> clusterCapacity() {
        String sql = "SELECT (" + dialect.nowQuery() + "), node_id, state, last_heartbeat_at, expires_at,"
                + " revoked, capacity_snapshot FROM mohs_nodes ORDER BY node_id";
        return jdbc.query(sql, (rs, _) -> {
            StoredNode session = JdbcSessions.read(rs);
            boolean live = session.validAt(dialect.readNow(rs));
            String payload = live ? rs.getString("capacity_snapshot") : null;
            Reading reading = payload == null ? null : CAPACITY_JSON.readValue(payload, Reading.class);
            return new ClusterNodeCapacity(session.nodeId(), session.state(), session.lastHeartbeatAt(), live, reading);
        });
    }

    @Override
    public List<StoredNode> findAll() {
        return jdbc.query(dialect.findAllNodes(), (rs, _) -> JdbcSessions.read(rs));
    }

    @Override
    public int deleteHeartbeatsBefore(Instant cutoff) {
        return jdbc.update(
                dialect.deleteHeartbeatsBefore(), new MapSqlParameterSource()
                        .addValue("cutoff", JdbcTimestamps.toUtcLocalDateTime(cutoff)).addValue("revoked", true)
        );
    }

    private static MapSqlParameterSource parameters(StoredNode node, @Nullable Reading capacity) {
        String payload = capacity == null ? null : CAPACITY_JSON.writeValueAsString(capacity);
        return new MapSqlParameterSource("capacity", payload)
                .addValue("nodeId", node.nodeId())
                .addValue("state", node.state().name())
                .addValue("lastHeartbeatAt", JdbcTimestamps.toUtcLocalDateTime(node.lastHeartbeatAt()))
                .addValue("expiresAt", JdbcTimestamps.toUtcLocalDateTime(node.expiresAt()))
                .addValue("revoked", node.revoked());
    }

    private static void requireTtl(Duration ttl) {
        Objects.requireNonNull(ttl, "ttl");
        TimePrecision.micros(ttl);
        if (ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("session ttl must be positive");
        }
    }
}
