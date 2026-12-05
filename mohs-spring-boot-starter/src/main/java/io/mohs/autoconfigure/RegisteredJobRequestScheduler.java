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
package io.mohs.autoconfigure;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Consumer;

import io.mohs.core.Batch;
import io.mohs.core.BatchBuilder;
import io.mohs.core.JobRequestScheduler;
import io.mohs.core.Mohs;
import io.mohs.core.SubmissionOptions;
import io.mohs.core.event.Enqueued;
import io.mohs.core.job.JobRef;
import io.mohs.core.job.JobRequest;
import io.mohs.core.schedule.RecurringOptions;
import io.mohs.core.schedule.RecurringSchedule;
import io.mohs.core.schedule.Schedule;
import io.mohs.engine.HandlerRegistry;

record RegisteredJobRequestScheduler(Mohs mohs, HandlerRegistry handlers) implements JobRequestScheduler {
    @Override
    public Enqueued enqueue(JobRequest request, SubmissionOptions options) {
        return enqueue(handlers.requestReference(request), request, options);
    }

    private <T> Enqueued enqueue(JobRef<T> job, JobRequest request, SubmissionOptions options) {
        return mohs.enqueue(job, job.payloadType().cast(request), options);
    }

    @Override
    public Batch batch(String name, Consumer<BatchMembers> configurer) {
        Objects.requireNonNull(configurer, "configurer");
        return mohs.batch(name, builder -> {
            BatchMembers members = request -> addMember(builder, handlers.requestReference(request), request);
            configurer.accept(members);
        });
    }

    private static <T> void addMember(BatchBuilder builder, JobRef<T> job, JobRequest request) {
        builder.add(job, job.payloadType().cast(request));
    }

    @Override
    public Enqueued scheduleAt(JobRequest request, Instant when, SubmissionOptions options) {
        return scheduleAt(handlers.requestReference(request), request, when, options);
    }

    private <T> Enqueued scheduleAt(JobRef<T> job, JobRequest request, Instant when, SubmissionOptions options) {
        return mohs.scheduleAt(job, job.payloadType().cast(request), when, options);
    }

    @Override
    public Enqueued scheduleAfter(JobRequest request, Duration delay, SubmissionOptions options) {
        return scheduleAfter(handlers.requestReference(request), request, delay, options);
    }

    private <T> Enqueued scheduleAfter(JobRef<T> job, JobRequest request, Duration delay, SubmissionOptions options) {
        return mohs.scheduleAfter(job, job.payloadType().cast(request), delay, options);
    }

    @Override
    public RecurringSchedule scheduleRecurring(
            String scheduleId,
            JobRequest request,
            Schedule recurrence,
            RecurringOptions options
    ) {
        return scheduleRecurring(scheduleId, handlers.requestReference(request), request, recurrence, options);
    }

    private <T> RecurringSchedule scheduleRecurring(
            String scheduleId,
            JobRef<T> job,
            JobRequest request,
            Schedule recurrence,
            RecurringOptions options
    ) {
        T input = job.payloadType().cast(request);
        return mohs.scheduleRecurring(scheduleId, job, input, recurrence, options);
    }
}
