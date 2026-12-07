/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import io.mohs.core.ExecutionBrowseChangedException;
import io.mohs.core.ExecutionBrowseQuery;
import io.mohs.core.ExecutionSlice;
import io.mohs.core.execution.Execution;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.execution.ExecutionState;
import io.mohs.store.jdbc.delegate.JdbcDelegate;
import io.mohs.store.jdbc.delegate.MySqlJdbcDelegate;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.Objects;

/**
 * One statement snapshot, bounded DTO materialization. Keeps neither an HTTP session nor full history in memory.
 */
final class JdbcExecutionBrowser {
    private final NamedParameterJdbcTemplate reads;
    private final JdbcDelegate delegate;
    private final TransactionTemplate transaction;

    @FunctionalInterface
    interface SummaryMapper {
        Execution map(ResultSet row, Instant asOf) throws SQLException;
    }

    JdbcExecutionBrowser(DataSource source, JdbcDelegate delegate) {
        this.delegate = delegate;
        var jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(3);
        // PostgreSQL needs a transaction to fetch incrementally; Connector/J uses MIN_VALUE.
        jdbc.setFetchSize(delegate instanceof MySqlJdbcDelegate ? Integer.MIN_VALUE : 256);
        reads = new NamedParameterJdbcTemplate(jdbc);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setReadOnly(true);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setTimeout(3);
    }

    ExecutionSlice browse(ExecutionBrowseQuery query, Instant now, SummaryMapper summaries) {
        String scope = scope(query);
        Cursor cursor = query.cursor() == null ? null : Cursor.decode(query.cursor(), scope, now);
        return Objects.requireNonNull(transaction.execute(_ -> read(query, now, scope, cursor, summaries)));
    }

    private ExecutionSlice read(ExecutionBrowseQuery query, Instant now, String scope, @Nullable Cursor cursor,
            SummaryMapper summaries) {
        Instant asOf = cursor == null ? now : cursor.asOf();
        var parameters = new MapSqlParameterSource("now", delegate.splitTimestamp(asOf));
        var conditions = new ArrayList<String>();
        if (query.jobKey() != null) {
            conditions.add("e.job_key = :jobKey");
            parameters.addValue("jobKey", query.jobKey().value());
        }
        if (query.from() != null) {
            conditions.add("e.scheduled_at >= :from");
            parameters.addValue("from", delegate.splitTimestamp(query.from()));
        }
        if (query.to() != null) {
            conditions.add("e.scheduled_at < :to");
            parameters.addValue("to", delegate.splitTimestamp(query.to()));
        }
        if (cursor != null) {
            conditions.add("e.execution_id <= :upper");
            parameters.addValue("upper", cursor.upper());
        }
        boolean searching = !query.text().isEmpty();
        String sql = cohortSql(conditions.isEmpty() ? "" : "WHERE " + String.join(" AND ", conditions), query.order());
        var counts = new EnumMap<ExecutionState, Long>(ExecutionState.class);
        for (var state : ExecutionState.values()) {
            counts.put(state, 0L);
        }
        var digest = digest();
        var ids = new ArrayList<String>(query.limit() + 1);
        var items = new ArrayList<Execution>(query.limit());
        String[] upper = {cursor == null ? "" : cursor.upper()};
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        reads.query(
                sql, parameters, (RowCallbackHandler) rs -> {
                    if (System.nanoTime() > deadline) {
                        throw new QueryTimeoutException(
                                "Execution browse exceeded its read budget");
                    }
                    String id = rs.getString("execution_id");
                    if (id.compareTo(upper[0]) > 0) {
                        upper[0] = id;
                    }
                    String name = searching ? Objects.requireNonNullElse(rs.getString("job_name"), "") : "";
                    String runner = searching ? Objects.requireNonNullElse(rs.getString("search_runner"), "") : "";
                    if (searching && !ExecutionBrowseQuery.normalize(id + " " + rs.getString("job_key") + " " + name + " " + runner).contains(
                            query.text())) {
                        return;
                    }
                    String derived = rs.getString("derived_state");
                    if ("INVALID".equals(derived)) {
                        throw new IllegalStateException("Pending execution has no active work: " + id);
                    }
                    var state = ExecutionState.valueOf(derived);
                    counts.compute(state, (_, count) -> Objects.requireNonNull(count) + 1);
                    field(digest, id);
                    field(digest, state.name());
                    if (searching) {
                        field(digest, name);
                        field(digest, runner);
                    }
                    if (query.status() != null && query.status() != state) {
                        return;
                    }
                    boolean after = cursor == null || (query.order() == ExecutionBrowseQuery.Order.ASC
                            ? id.compareTo(cursor.after()) > 0 : id.compareTo(cursor.after()) < 0);
                    if (after && ids.size() <= query.limit()) {
                        ids.add(id);
                        if (items.size() < query.limit()) {
                            items.add(summaries.map(rs, asOf));
                        }
                    }
                }
        );
        String revision = HexFormat.of().formatHex(digest.digest());
        if (cursor != null && !revision.equals(cursor.revision())) {
            throw new ExecutionBrowseChangedException();
        }
        long total = query.status() == null ? counts.values().stream().mapToLong(Long::longValue).sum() : counts.get(
                query.status());
        boolean more = ids.size() > query.limit();
        if (more) {
            ids.removeLast();
        }
        String next = more ? new Cursor(scope, upper[0], ids.getLast(), asOf, revision).encode() : null;
        return new ExecutionSlice(items, next, total, counts, asOf, now);
    }

    /**
     * Kept accessible to the opt-in query-plan harness. User input is exclusively bound parameters.
     */
    static String cohortSql(String where, ExecutionBrowseQuery.Order order) {
        return """
                SELECT e.execution_id, e.job_key, e.state, e.scheduled_at, e.created_at, e.actor, e.priority,
                       e.batch_id, e.idempotency_key, e.started_at, e.started_attempt,
                       e.started_runner, e.started_node_id, e.started_context_token, e.started_claim_token, e.last_claim_token,
                       e.finished_at, j.name AS job_name, w.claim_token AS current_claim_token,
                       e.last_attempt_number, e.last_attempt_finished_at, e.last_attempt_outcome,
                       w.node_id AS lease_node, w.claimed_at AS lease_claimed_at,
                       CASE WHEN w.work_state = 'READY' THEN w.execution_id END AS ready_id,
                       w.attempt AS ready_attempt, w.visible_at AS ready_visible_at,
                  CASE WHEN e.started_claim_token = e.started_context_token AND
                    ((w.execution_id IS NOT NULL AND w.attempt = e.started_attempt AND w.claim_token = e.started_claim_token)
                    OR (w.execution_id IS NULL AND e.last_attempt_number = e.started_attempt AND e.last_claim_token = e.started_claim_token))
                  THEN e.started_runner END AS search_runner,
                  CASE WHEN e.state <> 'PENDING' THEN e.state
                       WHEN w.work_state = 'LEASED' THEN 'RUNNING'
                       WHEN w.work_state = 'READY' AND w.attempt > 1 AND w.visible_at > :now THEN 'RETRY_WAITING'
                       WHEN w.work_state = 'READY' THEN 'ENQUEUED'
                       ELSE 'INVALID' END AS derived_state
                FROM mohs_execution e LEFT JOIN mohs_work w ON w.execution_id = e.execution_id
                LEFT JOIN mohs_job_definitions j ON j.job_key = e.job_key
                """
                + where + " ORDER BY e.execution_id " + order.name();
    }

    private static String scope(ExecutionBrowseQuery query) {
        var digest = digest();
        for (Object part : Arrays.asList(
                query.jobKey(),
                query.status(),
                query.from(),
                query.to(),
                query.text(),
                query.order()
        )) {
            field(digest, part == null ? "" : part.toString());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void field(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
        digest.update(bytes);
    }

    private record Cursor(String scope, String upper, String after, Instant asOf, String revision) {
        String encode() {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    String.join(
                            "\n",
                            "1",
                            scope,
                            upper,
                            after,
                            asOf.toString(),
                            revision
                    ).getBytes(StandardCharsets.UTF_8));
        }

        static Cursor decode(String value, String expectedScope, Instant now) {
            try {
                String[] parts = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8).split(
                        "\n",
                        -1
                );
                if (parts.length != 6 || !parts[0].equals("1") || !parts[1].equals(expectedScope)
                        || !parts[5].matches("[0-9a-f]{64}")) {
                    throw new IllegalArgumentException("invalid cursor scope");
                }
                var cursor = new Cursor(
                        parts[1],
                        ExecutionId.of(parts[2]).value(),
                        ExecutionId.of(parts[3]).value(),
                        Instant.parse(parts[4]),
                        parts[5]
                );
                if (cursor.after().compareTo(cursor.upper()) > 0 || cursor.asOf().isAfter(now.plusSeconds(30))) {
                    throw new IllegalArgumentException("invalid cursor boundary");
                }
                if (cursor.asOf().plus(Duration.ofMinutes(15)).isBefore(now)) {
                    throw new ExecutionBrowseChangedException();
                }
                return cursor;
            } catch (IllegalArgumentException | DateTimeException invalid) {
                throw new IllegalArgumentException("invalid cursor", invalid);
            }
        }
    }
}
