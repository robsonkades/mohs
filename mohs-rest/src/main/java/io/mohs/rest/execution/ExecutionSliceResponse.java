/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.rest.execution;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import io.mohs.core.ExecutionSlice;
import io.mohs.core.execution.ExecutionState;
import org.jspecify.annotations.Nullable;

/** Bounded summaries and exact counts of the searched cohort, without failure diagnostics. */
public record ExecutionSliceResponse(List<ExecutionSummaryResponse> items, @Nullable String nextCursor,
        long total, Map<ExecutionState, Long> countsByStatus, Instant asOf, Instant checkedAt) {
    public static ExecutionSliceResponse from(ExecutionSlice slice) {
        return new ExecutionSliceResponse(slice.items().stream().map(ExecutionSummaryResponse::from).toList(),
                slice.nextCursor(), slice.total(), slice.countsByStatus(), slice.asOf(), slice.checkedAt());
    }
}
