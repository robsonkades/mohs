package io.mohs.rest.overview;

import java.time.Instant;
import java.util.List;

import io.mohs.core.ActivityHistory;

/**
 * Cluster-wide counts at the same reference instant as the series.
 *
 * @param hours        length of the reporting window in hours
 * @param asOf         exclusive end of the final bucket
 * @param coveredSince earliest instant with complete history coverage
 * @param succeeded    total retained successful executions across the buckets
 * @param failed       total retained failed executions across the buckets
 * @param buckets      finish-time intervals in chronological order
 */
public record ActivityHistoryResponse(int hours, Instant asOf, Instant coveredSince,
                                      long succeeded, long failed, List<ActivityHistory.Bucket> buckets) {
    /**
     * Captures bucket order and membership at construction time.
     */
    public ActivityHistoryResponse {
        buckets = List.copyOf(buckets);
    }

    static ActivityHistoryResponse from(ActivityHistory history) {
        var buckets = history.buckets();
        return new ActivityHistoryResponse(
                history.hours(), history.asOf(), history.coveredSince(),
                buckets.stream().mapToLong(ActivityHistory.Bucket::succeeded).sum(),
                buckets.stream().mapToLong(ActivityHistory.Bucket::failed).sum(), buckets
        );
    }
}
