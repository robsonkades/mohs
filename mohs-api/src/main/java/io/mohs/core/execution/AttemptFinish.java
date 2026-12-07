/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.core.execution;

import io.mohs.core.TimePrecision;

import java.time.Instant;
import java.util.Objects;

/**
 * A completed attempt's result without its potentially large diagnostic text or legacy start time.
 *
 * @param number     one-based attempt number
 * @param finishedAt observed completion instant
 * @param outcome    terminal result of this attempt
 */
public record AttemptFinish(int number, Instant finishedAt, ExecutionState outcome) {
    /**
     * Requires a one-based attempt number and a terminal outcome.
     */
    public AttemptFinish {
        if (number < 1) {
            throw new IllegalArgumentException("number must be positive");
        }
        finishedAt = TimePrecision.observed(finishedAt);
        Objects.requireNonNull(outcome, "outcome");
        if (outcome != ExecutionState.SUCCEEDED && outcome != ExecutionState.FAILED && outcome != ExecutionState.CANCELLED) {
            throw new IllegalArgumentException("outcome must be terminal");
        }
    }
}
