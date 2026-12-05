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
package io.mohs.core.execution;

import io.mohs.core.TimePrecision;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.job.JobKey;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * A single firing of a {@link JobDefinition}: its identity, current state, the actor that caused
 * the firing, and its latest completed {@link Attempt}. Earlier attempt details are not retained.
 * Summary listings omit completed-attempt diagnostics; use the execution lookup for the latest result.
 *
 * <p>{@code firedAt} is the instant the execution was claimed by a node, and is {@code null} until
 * that happens (in {@link ExecutionState#ENQUEUED}, for instance). Since ownership moved into
 * LEASED {@code mohs_work} it also returns to {@code null} AFTER completion. Historical
 * completed-attempt timing belongs to {@link Attempt#startedAt}. That legacy timing also covers
 * pre-start failures; only {@code lastStartedAttempt} establishes a durable admission to the chain.
 *
 * <p>{@code owner} answers "WHO is running this right now": the {@code node_id} holding ownership
 * while {@link ExecutionState#RUNNING}, and {@code null} otherwise.
 *
 * @param id                 the identity of the execution
 * @param jobKey             the stable identity of the job
 * @param state              the current derived execution state
 * @param scheduledAt        the intended firing instant
 * @param firedAt            the current claim acquisition instant, not handler start
 * @param lastAttempt        the latest completed attempt; empty before completion or in a summary
 * @param actor              the identity attributed to the operation
 * @param priority           the ordering priority used when claiming work
 * @param idempotencyKey     the optional key used to deduplicate scheduling requests
 * @param batchId            the identity of the batch
 * @param owner              the node currently owning the execution
 * @param lastStartedAttempt the latest admitted attempt, retained through retry queueing and completion;
 *                           null when no start was recorded (also for older data)
 * @param context            execution context, or null when unavailable
 */
public record Execution(
        ExecutionId id,
        JobKey jobKey,
        ExecutionState state,
        Instant scheduledAt,
        @Nullable Instant firedAt,
        Optional<Attempt> lastAttempt,
        String actor,
        Priority priority,
        @Nullable String idempotencyKey,
        @Nullable String batchId,
        @Nullable String owner,
        @Nullable AttemptStart lastStartedAttempt,
        @Nullable ExecutionContext context) {

    /**
     * Source-compatible construction for stores without the richer read context.
     *
     * @param id                 the identity of the execution
     * @param jobKey             the stable identity of the job
     * @param state              the current derived execution state
     * @param scheduledAt        the intended firing instant
     * @param firedAt            the current claim acquisition instant, not handler start
     * @param lastAttempt        the latest completed attempt; empty before completion or in a summary
     * @param actor              the identity attributed to the operation
     * @param priority           the ordering priority used when claiming work
     * @param idempotencyKey     the optional key used to deduplicate scheduling requests
     * @param batchId            the identity of the batch
     * @param owner              the node currently owning the execution
     * @param lastStartedAttempt most recent recorded admission, or null if unavailable
     */
    public Execution(ExecutionId id, JobKey jobKey, ExecutionState state, Instant scheduledAt,
            @Nullable Instant firedAt, Optional<Attempt> lastAttempt, String actor, Priority priority,
            @Nullable String idempotencyKey, @Nullable String batchId, @Nullable String owner,
            @Nullable AttemptStart lastStartedAttempt) {
        this(
                id, jobKey, state, scheduledAt, firedAt, lastAttempt, actor, priority, idempotencyKey,
                batchId, owner, lastStartedAttempt, null
        );
    }

    /**
     * Source-compatible construction; legacy timing does not establish a durable start.
     *
     * @param id             the identity of the execution
     * @param jobKey         the stable identity of the job
     * @param state          the current derived execution state
     * @param scheduledAt    the intended firing instant
     * @param firedAt        the current claim acquisition instant, not handler start
     * @param lastAttempt    the latest completed attempt; empty before completion or in a summary
     * @param actor          the identity attributed to the operation
     * @param priority       the ordering priority used when claiming work
     * @param idempotencyKey the optional key used to deduplicate scheduling requests
     * @param batchId        the identity of the batch
     * @param owner          the node currently owning the execution
     */
    public Execution(ExecutionId id, JobKey jobKey, ExecutionState state, Instant scheduledAt,
            @Nullable Instant firedAt, Optional<Attempt> lastAttempt, String actor, Priority priority,
            @Nullable String idempotencyKey, @Nullable String batchId, @Nullable String owner) {
        this(
                id,
                jobKey,
                state,
                scheduledAt,
                firedAt,
                lastAttempt,
                actor,
                priority,
                idempotencyKey,
                batchId,
                owner,
                null
        );
    }

    /**
     * The actor of occurrences materialised by a recurring trigger — how a firing by the engine
     * itself is told apart from a manual or programmatic schedule.
     *
     * <p>This is an audit label. Persisted origin and schedule revision govern automatic firing.
     */
    public static final String SCHEDULER_ACTOR = "scheduler";

    /**
     * Normalizes the scheduled instant to queue eligibility precision.
     *
     * @param id             the identity of the execution
     * @param jobKey         the stable identity of the job
     * @param state          the current derived execution state
     * @param scheduledAt    the intended firing instant
     * @param firedAt        the current claim acquisition instant, not handler start
     * @param lastAttempt    the latest completed attempt; empty before completion or in a summary
     * @param actor          the identity attributed to the operation
     * @param priority       the ordering priority used when claiming work
     * @param idempotencyKey the optional key used to deduplicate scheduling requests
     * @param batchId        the identity of the batch
     * @param owner          the node currently owning the execution
     */
    public Execution {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(jobKey, "jobKey");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(scheduledAt, "scheduledAt");
        scheduledAt = TimePrecision.eligible(scheduledAt);
        Objects.requireNonNull(actor, "actor");

        if (actor.isBlank()) {
            throw new IllegalArgumentException("actor must not be blank");
        }

        if (actor.length() > 255) {
            throw new IllegalArgumentException("actor must be at most 255 characters");
        }

        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(lastAttempt, "lastAttempt");

        lastAttempt.ifPresent(attempt -> {
            if (attempt.finishedAt() == null || (attempt.outcome() != ExecutionState.SUCCEEDED && attempt.outcome() != ExecutionState.FAILED && attempt.outcome() != ExecutionState.CANCELLED)) {
                throw new IllegalArgumentException("lastAttempt must describe a completed attempt");
            }
        });
    }

    /**
     * {@link Priority#NORMAL}, no {@code idempotencyKey}, outside any batch and with no current owner — the same defaults as the schema (`DEFAULT 20`).
     *
     * @param id          the identity of the execution
     * @param jobKey      the stable identity of the job
     * @param state       the current derived execution state
     * @param scheduledAt the intended firing instant
     * @param firedAt     the current claim acquisition instant, not handler start
     * @param lastAttempt the latest completed attempt; empty before completion or in a summary
     * @param actor       the identity attributed to the operation
     */
    public Execution(ExecutionId id,
            JobKey jobKey,
            ExecutionState state,
            Instant scheduledAt,
            @Nullable Instant firedAt,
            Optional<Attempt> lastAttempt,
            String actor) {
        this(id, jobKey, state, scheduledAt, firedAt, lastAttempt, actor, Priority.NORMAL, null, null, null);
    }

    /**
     * A freshly enqueued occurrence: no attempts, no firing, no {@code idempotencyKey}, outside any
     * batch and with no current owner.
     *
     * <p>A NAMED factory replacing the two overloads with an AMBIGUOUS tail that used to live here
     * (the seven-argument one, which ends in {@code actor}, remains — nothing in it can be
     * transposed). Effective Java, Item 1: the removed overloads ended in a row of
     * {@code @Nullable String}, and {@code (priority, null, nodeId)} compiled while writing the
     * {@code nodeId} into {@code batchId} — an execution declaring itself a member of a batch that
     * does not exist, with nothing to flag it. This type is a READ model: the user never constructs
     * it, and internal convenience did not justify publishing the trap.
     *
     * @param id          the identity of the execution
     * @param jobKey      the stable identity of the job
     * @param scheduledAt the intended firing instant
     * @param actor       the identity attributed to the operation
     * @param priority    the ordering priority used when claiming work
     * @return the new execution with no attempts or owner
     */
    public static Execution enqueued(ExecutionId id,
            JobKey jobKey,
            Instant scheduledAt,
            String actor,
            Priority priority) {
        return new Execution(
                id,
                jobKey,
                ExecutionState.ENQUEUED,
                scheduledAt,
                null,
                Optional.empty(),
                actor,
                priority,
                null,
                null,
                null
        );
    }
}
