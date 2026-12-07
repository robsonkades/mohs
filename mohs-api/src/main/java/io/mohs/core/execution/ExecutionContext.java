/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.core.execution;

import org.jspecify.annotations.Nullable;

import java.time.Instant;

/**
 * Bounded context shared by execution lists and details; no payload or error text.
 *
 * @param jobName              current display name of the job, not a historical name snapshot
 * @param activeAttemptNumber  queued/leased attempt number; null for terminal executions
 * @param nextAttemptAt        eligibility of a queued retry, not evidence that it started
 * @param finishedAt           terminal execution time, including cancellation between attempts
 * @param lastFinishedAttempt  latest completed attempt; may precede the active one
 * @param attemptStartRecorded whether lastStartedAttempt belongs to the active lease or latest
 *                             completion, checked by both attempt number and ownership token
 * @param startedRunner        runner recorded with lastStartedAttempt, null for unknown/legacy data
 * @param startedNodeId        node recorded with lastStartedAttempt, null for unknown/legacy data
 */
public record ExecutionContext(
        @Nullable String jobName,
        @Nullable Integer activeAttemptNumber,
        @Nullable Instant nextAttemptAt,
        @Nullable Instant finishedAt,
        @Nullable AttemptFinish lastFinishedAttempt,
        boolean attemptStartRecorded,
        @Nullable String startedRunner,
        @Nullable String startedNodeId) {
    /**
     * Requires a positive active attempt number when one is present.
     */
    public ExecutionContext {
        if (activeAttemptNumber != null && activeAttemptNumber < 1) {
            throw new IllegalArgumentException("activeAttemptNumber must be positive");
        }
    }
}
