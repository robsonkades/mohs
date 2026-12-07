/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.core;

import io.mohs.core.execution.ExecutionState;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExecutionSliceTest {
    private static final Instant NOW = Instant.EPOCH;

    @Test
    void anEmptyStatusTabCanHaveExecutionsInOtherStates() {
        var counts = Map.of(ExecutionState.SUCCEEDED, 3L, ExecutionState.FAILED, 0L);
        var slice = new ExecutionSlice(List.of(), null, 0, counts, NOW, NOW);

        assertEquals(0, slice.total());
        assertEquals(counts, slice.countsByStatus());
    }

    @Test
    void rejectsNegativeTotalsAndIndividualCounts() {
        var counts = Map.of(ExecutionState.FAILED, -1L);

        assertThrows(
                IllegalArgumentException.class,
                () -> new ExecutionSlice(List.of(), null, -1, Map.of(), NOW, NOW)
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> new ExecutionSlice(List.of(), null, 0, counts, NOW, NOW)
        );
    }

    @Test
    void requiresBothTheCohortTimeAndTheObservationTime() {
        assertThrows(
                NullPointerException.class,
                () -> new ExecutionSlice(List.of(), null, 0, Map.of(), null, NOW)
        );
        assertThrows(
                NullPointerException.class,
                () -> new ExecutionSlice(List.of(), null, 0, Map.of(), NOW, null)
        );
    }
}
