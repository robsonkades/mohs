package io.mohs.core;

import io.mohs.core.execution.ExecutionId;

import java.time.Instant;
import java.util.Objects;

/**
 * The latest observed attempt admission for a job, retained independently of execution history.
 * Ordered by start time, then execution ID on a timestamp tie; a retry can reuse an older ID.
 * Null on JobSnapshot means no recorded start, including jobs predating this contract.
 *
 * @param executionId   the execution whose attempt was admitted
 * @param attemptNumber the one-based attempt number
 * @param startedAt     the worker-clock observation at admission; cluster clocks must be synchronized
 */
public record JobExecutionStart(ExecutionId executionId, int attemptNumber, Instant startedAt) {
    /**
     * Associates a one-based attempt with its execution and normalized start time.
     */
    public JobExecutionStart {
        Objects.requireNonNull(executionId, "executionId");
        if (attemptNumber < 1) {
            throw new IllegalArgumentException("attemptNumber must be positive");
        }
        startedAt = TimePrecision.observed(startedAt);
    }
}
