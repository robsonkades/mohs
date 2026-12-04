/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.core;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import io.mohs.core.execution.Execution;
import io.mohs.core.execution.ExecutionState;
import org.jspecify.annotations.Nullable;

/** A bounded page and exact cohort counts. State counts ignore only the selected status tab. */
public record ExecutionSlice(List<Execution> items, @Nullable String nextCursor, long total,
        Map<ExecutionState, Long> countsByStatus, Instant asOf, Instant checkedAt) {
    public ExecutionSlice {
        items = List.copyOf(items);
        countsByStatus = Map.copyOf(countsByStatus);
    }
}
