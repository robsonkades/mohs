/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.core;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.mohs.core.execution.Execution;
import io.mohs.core.execution.ExecutionState;
import org.jspecify.annotations.Nullable;

/**
 * A bounded page and exact cohort counts. State counts ignore only the selected status tab.
 *
 * @param items          the executions on this page
 * @param nextCursor     the continuation cursor, or null on the last page
 * @param total          the nonnegative number of executions matching the selected filters, across all pages
 * @param countsByStatus nonnegative counts by state before applying the status filter
 * @param asOf           the reference instant shared by the pages of this cohort
 * @param checkedAt      the instant at which this page was checked
 */
public record ExecutionSlice(List<Execution> items, @Nullable String nextCursor, long total,
                             Map<ExecutionState, Long> countsByStatus, Instant asOf, Instant checkedAt) {
    /**
     * Snapshots the ordered items and counts and rejects negative totals.
     */
    public ExecutionSlice {
        Objects.requireNonNull(asOf, "asOf");
        Objects.requireNonNull(checkedAt, "checkedAt");
        items = List.copyOf(items);
        countsByStatus = Map.copyOf(countsByStatus);
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
        for (long count : countsByStatus.values()) {
            if (count < 0) {
                throw new IllegalArgumentException("state counts must not be negative");
            }
        }
    }
}
