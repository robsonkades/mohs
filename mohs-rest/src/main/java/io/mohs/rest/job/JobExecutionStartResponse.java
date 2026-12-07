package io.mohs.rest.job;

import io.mohs.core.JobExecutionStart;

import java.time.Instant;

/**
 * Latest recorded admission for a job; history retention may have removed its execution detail.
 *
 * @param executionId   identifier of the execution
 * @param attemptNumber one-based attempt number
 * @param startedAt     worker-clock time observed at attempt admission
 */
public record JobExecutionStartResponse(String executionId, int attemptNumber, Instant startedAt) {
    /**
     * Projects a job's latest attempt admission into its REST representation.
     *
     * @param start recorded admission to expose to the client
     * @return execution identity, attempt number and recorded start time
     */
    public static JobExecutionStartResponse from(JobExecutionStart start) {
        return new JobExecutionStartResponse(start.executionId().value(), start.attemptNumber(), start.startedAt());
    }
}
