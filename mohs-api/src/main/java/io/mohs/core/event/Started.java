/*
 * Copyright 2026 The Mohs Authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.mohs.core.event;

import io.mohs.core.execution.ExecutionId;
import io.mohs.core.job.JobKey;

import java.time.Instant;
import java.util.Objects;

/**
 * An attempt began executing: its interceptor chain — and, unless an interceptor short-circuits it,
 * the handler — is about to be invoked. An attempt that ends before the chain runs at all (no
 * handler registered for the job, or a cancellation that arrived before the start) publishes its
 * terminal event without a {@code Started}.
 *
 * @param executionId the identity of the execution
 * @param jobKey      the stable identity of the job
 * @param attempt     the one-based attempt number
 * @param firedAt     the instant this attempt began
 */
public record Started(ExecutionId executionId, JobKey jobKey, int attempt, Instant firedAt)
        implements ExecutionEvent {

    /**
     * Attaches the observed start time to the one-based attempt that entered the handler chain.
     *
     * @param executionId the identity of the execution
     * @param jobKey      the stable identity of the job
     * @param attempt     the one-based attempt number
     * @param firedAt     the instant this attempt began
     */
    public Started {
        Objects.requireNonNull(executionId, "executionId");
        Objects.requireNonNull(jobKey, "jobKey");
        Objects.requireNonNull(firedAt, "firedAt");
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt is 1-based, must be >= 1");
        }
    }
}
