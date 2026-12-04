package io.mohs.rest.overview;

import java.time.Instant;
import java.util.List;
import io.mohs.core.ActivityHistory;

/** Cluster-wide counts at the same reference instant as the series. */
public record ActivityHistoryResponse(int hours, Instant asOf, Instant coveredSince,
        long succeeded, long failed, List<ActivityHistory.Bucket> buckets) {
    static ActivityHistoryResponse from(ActivityHistory history) {
        var buckets = history.buckets();
        return new ActivityHistoryResponse(history.hours(), history.asOf(), history.coveredSince(),
                buckets.stream().mapToLong(ActivityHistory.Bucket::succeeded).sum(),
                buckets.stream().mapToLong(ActivityHistory.Bucket::failed).sum(), buckets);
    }
}
