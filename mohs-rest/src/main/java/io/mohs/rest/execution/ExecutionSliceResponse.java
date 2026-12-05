/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.rest.execution;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.mohs.core.ExecutionSlice;
import io.mohs.core.execution.ExecutionState;
import org.jspecify.annotations.Nullable;

/**
 * Bounded summaries and exact counts of the searched cohort, without failure diagnostics.
 *
 * @param items          execution summaries in page order
 * @param nextCursor     continuation cursor, or null on the last page
 * @param total          count across all pages for the selected filters
 * @param countsByStatus counts by state before applying the selected status filter
 * @param asOf           reference instant shared by the pages of this search
 * @param checkedAt      instant when the server checked this page
 */
public record ExecutionSliceResponse(List<ExecutionSummaryResponse> items, @Nullable String nextCursor,
                                     long total, Map<ExecutionState, Long> countsByStatus, Instant asOf,
                                     Instant checkedAt) {
    /**
     * Captures the page items and status counts in their supplied iteration order.
     */
    public ExecutionSliceResponse {
        items = List.copyOf(items);
        countsByStatus = Collections.unmodifiableMap(new LinkedHashMap<>(countsByStatus));
    }

    /**
     * Converts the domain page to its REST representation.
     *
     * @param slice page and counts returned by the history search
     * @return HTTP representation of the supplied page with its counts and observation times
     */
    public static ExecutionSliceResponse from(ExecutionSlice slice) {
        return new ExecutionSliceResponse(
                slice.items().stream().map(ExecutionSummaryResponse::from).toList(),
                slice.nextCursor(), slice.total(), slice.countsByStatus(), slice.asOf(), slice.checkedAt()
        );
    }
}
