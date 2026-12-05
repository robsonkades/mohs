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

import io.mohs.core.TimePrecision;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.job.JobKey;

import java.time.Instant;
import java.util.Objects;

/**
 * A deliberate dual role: it is both the receipt returned by {@link io.mohs.core.Mohs#enqueue}
 * ({@code now}/{@code at}/{@code after}) and the corresponding {@link ExecutionEvent} variant —
 * "the return value is a receipt, never a {@code Future} of the result" already describes both
 * roles with the same data.
 *
 * @param executionId the identity of the execution
 * @param jobKey      the stable identity of the job
 * @param scheduledAt the intended firing instant
 * @param actor       the identity attributed to the operation
 */
public record Enqueued(ExecutionId executionId, JobKey jobKey, Instant scheduledAt,
                       String actor) implements ExecutionEvent {

    /**
     * Rounds the requested firing time up to a representable microsecond when necessary.
     *
     * @param executionId the identity of the execution
     * @param jobKey      the stable identity of the job
     * @param scheduledAt the intended firing instant
     * @param actor       the identity attributed to the operation
     */
    public Enqueued {
        Objects.requireNonNull(executionId, "executionId");
        Objects.requireNonNull(jobKey, "jobKey");
        Objects.requireNonNull(scheduledAt, "scheduledAt");
        scheduledAt = TimePrecision.eligible(scheduledAt);
        Objects.requireNonNull(actor, "actor");
        if (actor.isBlank()) {
            throw new IllegalArgumentException("actor must not be blank");
        }
    }
}
