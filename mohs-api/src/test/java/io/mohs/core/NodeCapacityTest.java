/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.core;

import java.time.Instant;
import java.util.List;

import io.mohs.core.resource.RunnerMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NodeCapacityTest {
    @Test
    void anIdleRunnerCanBeReportedBeforeTheNodeHasAnIdentity() {
        var runner = new NodeCapacity.Runner("exports", RunnerMode.CPU, 1, 0, 0);
        var capacity = new NodeCapacity(null, EngineState.CREATED, Instant.EPOCH, List.of(runner));

        assertNull(capacity.nodeId());
        assertEquals(List.of(runner), capacity.runners());
    }

    @Test
    void requiresTheEngineStateAndObservationTime() {
        assertThrows(
                NullPointerException.class,
                () -> new NodeCapacity(null, null, Instant.EPOCH, List.of())
        );
        assertThrows(
                NullPointerException.class,
                () -> new NodeCapacity(null, EngineState.CREATED, null, List.of())
        );
    }

    @Test
    void requiresANonblankRunnerNameAndAMode() {
        assertThrows(
                NullPointerException.class,
                () -> new NodeCapacity.Runner(null, RunnerMode.IO, 1, 0, 0)
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> new NodeCapacity.Runner(" ", RunnerMode.IO, 1, 0, 0)
        );
        assertThrows(
                NullPointerException.class,
                () -> new NodeCapacity.Runner("exports", null, 1, 0, 0)
        );
    }

    @ParameterizedTest
    @CsvSource({"0, 0, 0", "-1, 0, 0", "1, -1, 0", "1, 0, -1"})
    void rejectsInvalidCapacityReadings(int max, int active, int queued) {
        assertThrows(
                IllegalArgumentException.class,
                () -> new NodeCapacity.Runner("exports", RunnerMode.CPU, max, active, queued)
        );
    }
}
