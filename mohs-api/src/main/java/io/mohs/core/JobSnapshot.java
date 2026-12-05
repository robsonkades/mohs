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
package io.mohs.core;

import io.mohs.core.definition.JobDefinition;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;

/**
 * A {@link JobDefinition} plus the operational state it deliberately does not carry
 * ({@code paused}) and the computed next firing ({@code nextFireAt}) — the read form returned by
 * {@link Mohs#findJob}/{@link Mohs#jobs}.
 *
 * <p>The latest recorded attempt admission is independent of scheduling and of history retention.
 * Null means no recorded start, including data preceding that contract.
 *
 * @param nextFireAt    the next firing instant, or {@code null} when paused, on demand or disarmed
 * @param definition    the registered job definition
 * @param paused        whether automatic firing is suspended
 * @param lastExecution the latest observed start, or null when none has been recorded
 */
public record JobSnapshot(JobDefinition definition, boolean paused, @Nullable Instant nextFireAt,
                          @Nullable JobExecutionStart lastExecution) {

    /**
     * Source-compatible construction without recorded start information.
     *
     * @param definition registered job definition
     * @param paused     whether automatic firing is suspended
     * @param nextFireAt the next firing instant, or {@code null} when paused, on demand or disarmed
     */
    public JobSnapshot(JobDefinition definition, boolean paused, @Nullable Instant nextFireAt) {
        this(definition, paused, nextFireAt, null);
    }

    /**
     * Requires the registered definition even when there is no next firing or previous execution.
     *
     * @param definition the registered job definition
     * @param paused     whether automatic firing is suspended
     * @param nextFireAt the next firing instant, or {@code null} when paused, on demand or disarmed
     * @param lastExecution the most recent recorded start, or {@code null} before the first start
     */
    public JobSnapshot {
        Objects.requireNonNull(definition, "definition");
    }
}
