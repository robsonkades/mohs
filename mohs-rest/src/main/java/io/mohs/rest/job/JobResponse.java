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
package io.mohs.rest.job;

import io.mohs.core.JobSnapshot;
import io.mohs.core.definition.DefinitionSource;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.schedule.Misfire;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * The wire form of {@link JobDefinition} — {@code paused} and {@code nextFireAt} are operational
 * state with no counterpart in the definition itself (which models only static configuration); they
 * come from {@link JobSnapshot}.
 *
 * @param jobKey        the stable identity of the job
 * @param name          the human-readable name
 * @param executableKey the stable executable identity
 * @param schedule      the firing schedule representation
 * @param runner        the selected runner name, or {@code null} for the default
 * @param window        the exclusion-window name, or {@code null} for no exclusion
 * @param rateLimit     the rate-limit name, or {@code null} for no throughput limit
 * @param misfire       the policy for missed automatic firings
 * @param retries       the allowed retry attempts beyond the first
 * @param timeout       the per-attempt timeout, or {@code null} for no job-specific timeout
 * @param retryPolicy   the custom retry-policy bean name, or {@code null} for the default
 * @param source        the origin of the definition
 * @param paused        whether automatic firing is suspended
 * @param nextFireAt    the next automatic firing instant, or {@code null} when disarmed
 * @param description   optional business description
 * @param owner         optional responsible person or team
 * @param lastExecution latest recorded attempt start for this job, or null if unavailable
 */
public record JobResponse(
        String jobKey,
        String name,
        String executableKey,
        ScheduleView schedule,
        @Nullable String runner,
        @Nullable String window,
        @Nullable String rateLimit,
        Misfire misfire,
        int retries,
        @Nullable Duration timeout,
        @Nullable String retryPolicy,
        DefinitionSource source,
        boolean paused,
        @Nullable Instant nextFireAt,
        @Nullable String description,
        @Nullable String owner,
        @Nullable JobExecutionStartResponse lastExecution) {

    /**
     * Builds a job response when the latest execution start is unavailable.
     *
     * @param jobKey        the stable identity of the job
     * @param name          the human-readable name
     * @param executableKey registered executable serving this binding
     * @param schedule      schedule that determines when the job is eligible
     * @param runner        configured runner name, or null to use the default runner
     * @param window        the exclusion-window name, or {@code null} for no exclusion
     * @param rateLimit     the rate-limit name, or {@code null} for no throughput limit
     * @param misfire       policy for missed firings
     * @param retries       the allowed retry attempts beyond the first
     * @param timeout       the per-attempt timeout, or {@code null} for no job-specific timeout
     * @param retryPolicy   the custom retry-policy bean name, or {@code null} for the default
     * @param source        the origin of the definition
     * @param paused        whether automatic firing is suspended
     * @param nextFireAt    the next automatic firing instant, or {@code null} when disarmed
     * @param description   optional operator-facing description
     * @param owner         optional responsible person or team
     */
    public JobResponse(String jobKey, String name, String executableKey, ScheduleView schedule,
            @Nullable String runner, @Nullable String window, @Nullable String rateLimit, Misfire misfire,
            int retries, @Nullable Duration timeout, @Nullable String retryPolicy, DefinitionSource source,
            boolean paused, @Nullable Instant nextFireAt, @Nullable String description, @Nullable String owner) {
        this(
                jobKey, name, executableKey, schedule, runner, window, rateLimit, misfire, retries, timeout,
                retryPolicy, source, paused, nextFireAt, description, owner, null
        );
    }

    /**
     * Creates a response without business metadata, retaining the original constructor.
     *
     * @param jobKey        the stable identity of the job
     * @param name          the human-readable name
     * @param executableKey the stable executable identity
     * @param schedule      the firing schedule representation
     * @param runner        the selected runner name, or {@code null} for the default
     * @param window        the exclusion-window name, or {@code null} for no exclusion
     * @param rateLimit     the rate-limit name, or {@code null} for no throughput limit
     * @param misfire       the policy for missed automatic firings
     * @param retries       the allowed retry attempts beyond the first
     * @param timeout       the per-attempt timeout, or {@code null} for no job-specific timeout
     * @param retryPolicy   the custom retry-policy bean name, or {@code null} for the default
     * @param source        the origin of the definition
     * @param paused        whether automatic firing is suspended
     * @param nextFireAt    the next automatic firing instant, or {@code null} when disarmed
     */
    public JobResponse(String jobKey, String name, String executableKey, ScheduleView schedule,
            @Nullable String runner, @Nullable String window, @Nullable String rateLimit, Misfire misfire,
            int retries, @Nullable Duration timeout, @Nullable String retryPolicy, DefinitionSource source,
            boolean paused, @Nullable Instant nextFireAt) {
        this(
                jobKey, name, executableKey, schedule, runner, window, rateLimit, misfire, retries,
                timeout, retryPolicy, source, paused, nextFireAt, null, null
        );
    }

    /**
     * Requires the job and executable identities, name, schedule, misfire policy and source.
     */
    public JobResponse {
        Objects.requireNonNull(jobKey, "jobKey");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(executableKey, "executableKey");
        Objects.requireNonNull(schedule, "schedule");
        Objects.requireNonNull(misfire, "misfire");
        Objects.requireNonNull(source, "source");
    }

    /**
     * {@code name} falls back to the {@code jobKey}'s value when no human-readable label was set.
     *
     * @param snapshot the current operational snapshot
     * @return the corresponding REST representation
     */
    public static JobResponse from(JobSnapshot snapshot) {
        JobDefinition definition = snapshot.definition();
        String name = definition.name() != null ? definition.name() : definition.key().value();
        return new JobResponse(
                definition.key().value(),
                name,
                definition.executableKey().value(),
                ScheduleView.from(definition.schedule()),
                definition.runner(),
                definition.window(),
                definition.rateLimit(),
                definition.misfire(),
                definition.retries(),
                definition.timeout(),
                definition.retryPolicy(),
                definition.source(),
                snapshot.paused(),
                snapshot.nextFireAt(),
                definition.description(),
                definition.owner(),
                snapshot.lastExecution() == null ? null : JobExecutionStartResponse.from(snapshot.lastExecution())
        );
    }
}
