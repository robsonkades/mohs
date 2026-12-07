package io.mohs.core.execution;

import io.mohs.core.TimePrecision;

import java.time.Instant;

/**
 * Durable admission to the interceptor chain, after runner queueing and payload decoding.
 * Recorded before invoking application code; a crash can still occur between commit and invocation.
 * Unlike a claim or a completed attempt's legacy timing, this never represents a pre-start failure.
 *
 * @param number    the one-based attempt number
 * @param startedAt the worker-clock observation at admission, at microsecond precision
 */
public record AttemptStart(int number, Instant startedAt) {
    /**
     * Records a one-based admission at the database's microsecond precision.
     */
    public AttemptStart {
        if (number < 1) {
            throw new IllegalArgumentException("number must be positive");
        }
        startedAt = TimePrecision.observed(startedAt);
    }
}
