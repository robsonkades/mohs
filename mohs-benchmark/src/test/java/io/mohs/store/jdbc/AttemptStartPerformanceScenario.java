/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import java.time.Duration;

import io.mohs.engine.LeaseStore;
import org.junit.jupiter.api.Test;

/**
 * Opt-in admission and populated job-read budgets for the attempt-start protocol.
 */
class AttemptStartPerformanceScenario {
    @Test
    void measureFencedAdmissionOnAHotJobWithRetainedHistory() throws Exception {
        try (var workload = AttemptStartWorkload.open()) {
            var started = workload.measureStartsAndJobReads(Duration.ofMinutes(5), LeaseStore.StartRequest::new);
            workload.capturePlans(workload.startQueries(), workload.planParameters(started, null));
        }
    }
}
