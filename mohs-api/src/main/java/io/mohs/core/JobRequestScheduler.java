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

import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;

import io.mohs.core.event.Enqueued;
import io.mohs.core.job.JobRequest;
import io.mohs.core.schedule.RecurringOptions;
import io.mohs.core.schedule.RecurringSchedule;
import io.mohs.core.schedule.Schedule;

/**
 * Submits typed requests to the executable registered for their exact class. The Spring starter
 * provides this bean once the application is configured. Submit after singleton initialization.
 * Inputs, receipts, idempotency and transaction boundaries follow the same contract as {@link Mohs}.
 * An unregistered request type is rejected before work is accepted.
 */
public interface JobRequestScheduler {
    /**
     * Enqueues a request for immediate background execution after commit.
     *
     * @param request the invocation data to snapshot
     * @return the acceptance receipt, subject to commit
     */
    default Enqueued enqueue(JobRequest request) {
        return enqueue(request, SubmissionOptions.defaults());
    }

    /**
     * Enqueues a request with explicit priority, actor or idempotency key.
     *
     * @param request the invocation data to snapshot
     * @param options the options applied to this submission
     * @return the acceptance receipt, subject to commit
     */
    Enqueued enqueue(JobRequest request, SubmissionOptions options);

    /**
     * Collects a nonempty batch of registered requests and submits all members in one transaction.
     * An exception from the callback aborts the batch. Within a host transaction the returned
     * batch becomes durable on commit.
     *
     * @param name the human-readable batch name
     * @param configurer the callback that adds the requests belonging to this batch
     * @return the batch identity for tracking progress through {@link Mohs#findBatch}
     */
    Batch batch(String name, Consumer<BatchMembers> configurer);

    /**
     * Collects requests during a single batch callback.
     */
    @FunctionalInterface
    interface BatchMembers {
        /**
         * Adds an invocation for the executable registered for this concrete request class.
         *
         * @param request the invocation data for this member
         */
        void add(JobRequest request);
    }

    /**
     * Schedules a request for the supplied instant. A past instant is already due.
     *
     * @param request the invocation data to snapshot
     * @param when the earliest instant at which a worker may claim the work
     * @return the acceptance receipt, subject to commit
     */
    default Enqueued scheduleAt(JobRequest request, Instant when) {
        return scheduleAt(request, when, SubmissionOptions.defaults());
    }

    /**
     * Schedules a request with explicit submission options.
     *
     * @param request the invocation data to snapshot
     * @param when the earliest instant at which a worker may claim the work
     * @param options the options applied to this submission
     * @return the acceptance receipt, subject to commit
     */
    Enqueued scheduleAt(JobRequest request, Instant when, SubmissionOptions options);

    /**
     * Schedules a request after a nonnegative delay measured by the Mohs clock.
     *
     * @param request the invocation data to snapshot
     * @param delay the nonnegative time before the work becomes eligible
     * @return the acceptance receipt, subject to commit
     */
    default Enqueued scheduleAfter(JobRequest request, Duration delay) {
        return scheduleAfter(request, delay, SubmissionOptions.defaults());
    }

    /**
     * Schedules a delayed request with explicit submission options.
     *
     * @param request the invocation data to snapshot
     * @param delay the nonnegative time before the work becomes eligible
     * @param options the options applied to this submission
     * @return the acceptance receipt, subject to commit
     */
    Enqueued scheduleAfter(JobRequest request, Duration delay, SubmissionOptions options);

    /**
     * Creates or updates a named recurrence with a snapshot of the request.
     *
     * @param scheduleId the stable recurrence ID, distinct from its executable's job ID
     * @param request the invocation data to snapshot
     * @param recurrence the cron or interval schedule
     * @return the resulting recurring schedule
     */
    default RecurringSchedule scheduleRecurring(String scheduleId, JobRequest request, Schedule recurrence) {
        return scheduleRecurring(scheduleId, request, recurrence, RecurringOptions.defaults());
    }

    /**
     * Creates or updates a named recurrence with explicit execution and misfire options.
     *
     * @param scheduleId the stable recurrence ID, distinct from its executable's job ID
     * @param request the invocation data to snapshot
     * @param recurrence the cron or interval schedule
     * @param options the execution, pause and misfire settings
     * @return the resulting recurring schedule
     */
    RecurringSchedule scheduleRecurring(
            String scheduleId,
            JobRequest request,
            Schedule recurrence,
            RecurringOptions options
    );
}
