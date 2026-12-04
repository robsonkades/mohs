package io.mohs.rest.job;

import java.time.Instant;
import io.mohs.core.JobExecutionStart;

/** Latest recorded admission for a job; history retention may have removed its execution detail. */
public record JobExecutionStartResponse(String executionId, int attemptNumber, Instant startedAt) {
    public static JobExecutionStartResponse from(JobExecutionStart start) {
        return new JobExecutionStartResponse(start.executionId().value(), start.attemptNumber(), start.startedAt());
    }
}
