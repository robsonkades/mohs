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
package io.mohs.rest.execution;

import java.time.Instant;
import java.util.Objects;

import org.jspecify.annotations.Nullable;
import io.mohs.core.execution.Execution;
import io.mohs.core.execution.ExecutionContext;
import io.mohs.core.execution.AttemptStart;
import io.mohs.core.execution.ExecutionState;

/**
 * The wire form of {@link Execution} — the detail view, including the latest completed attempt.
 *
 * @param executionId        the identity of the execution
 * @param jobKey             the stable identity of the job
 * @param state              the current derived execution state
 * @param scheduledAt        the intended firing instant
 * @param firedAt            the current claim acquisition instant, not handler start
 * @param actor              the identity attributed to the operation
 * @param lastAttempt        the latest completed attempt, or null before completion of this execution
 * @param lastStartedAttempt most recent recorded admission, or null if unavailable
 * @param context            execution context, or null when unavailable
 */
public record ExecutionResponse(
        String executionId,
        String jobKey,
        ExecutionState state,
        Instant scheduledAt,
        @Nullable Instant firedAt,
        String actor,
        @Nullable AttemptResponse lastAttempt,
        @Nullable AttemptStart lastStartedAttempt,
        @Nullable ExecutionContext context) {

    /**
     * Builds an execution detail response with its last admission and no extended context.
     *
     * @param executionId        identifier of the execution
     * @param jobKey             the stable identity of the job
     * @param state              the current derived execution state
     * @param scheduledAt        the intended firing instant
     * @param firedAt            the current claim acquisition instant, not handler start
     * @param actor              the identity attributed to the operation
     * @param lastAttempt        the latest completed attempt, or null before completion of this execution
     * @param lastStartedAttempt most recent recorded admission, or null if unavailable
     */
    public ExecutionResponse(String executionId, String jobKey, ExecutionState state, Instant scheduledAt,
            @Nullable Instant firedAt, String actor, @Nullable AttemptResponse lastAttempt,
            @Nullable AttemptStart lastStartedAttempt) {
        this(executionId, jobKey, state, scheduledAt, firedAt, actor, lastAttempt, lastStartedAttempt, null);
    }

    /**
     * Builds an execution detail response without recorded admission or extended context.
     *
     * @param executionId identifier of the execution
     * @param jobKey      the stable identity of the job
     * @param state       the current derived execution state
     * @param scheduledAt the intended firing instant
     * @param firedAt     the current claim acquisition instant, not handler start
     * @param actor       the identity attributed to the operation
     * @param lastAttempt the latest completed attempt, or null before completion of this execution
     */
    public ExecutionResponse(String executionId, String jobKey, ExecutionState state, Instant scheduledAt,
            @Nullable Instant firedAt, String actor, @Nullable AttemptResponse lastAttempt) {
        this(executionId, jobKey, state, scheduledAt, firedAt, actor, lastAttempt, null);
    }

    /**
     * Retains the execution identity and scheduled time when attempt details are absent.
     *
     * @param executionId the identity of the execution
     * @param jobKey      the stable identity of the job
     * @param state       the current derived execution state
     * @param scheduledAt the intended firing instant
     * @param firedAt     the current claim acquisition instant, not handler start
     * @param actor       the identity attributed to the operation
     * @param lastAttempt the latest completed attempt, or null before completion of this execution
     */
    public ExecutionResponse {
        Objects.requireNonNull(executionId, "executionId");
        Objects.requireNonNull(jobKey, "jobKey");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(scheduledAt, "scheduledAt");
        Objects.requireNonNull(actor, "actor");
    }

    /**
     * Converts the supplied snapshot to its REST representation.
     *
     * @param execution the execution to represent
     * @return the corresponding REST representation
     */
    public static ExecutionResponse from(Execution execution) {
        return new ExecutionResponse(
                execution.id().value(),
                execution.jobKey().value(),
                execution.state(),
                execution.scheduledAt(),
                execution.firedAt(),
                execution.actor(),
                execution.lastAttempt().map(AttemptResponse::from).orElse(null),
                execution.lastStartedAttempt(),
                execution.context()
        );
    }
}
