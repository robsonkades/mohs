package io.mohs.core;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Retained terminal outcomes, grouped by finish time in half-open intervals.
 * Providers supply 24 consecutive buckets in chronological order, ending at {@code asOf}.
 *
 * @param hours        window length in hours, one of 1, 6 or 24
 * @param asOf         exclusive end of the activity window
 * @param coveredSince retention watermark before which counts may be incomplete
 * @param buckets      24 consecutive finish-time intervals in chronological order
 */
public record ActivityHistory(int hours, Instant asOf, Instant coveredSince, List<Bucket> buckets) {
    public static final int BUCKET_COUNT = 24;

    /**
     * Copies the bucket list and requires exactly 24 buckets for a supported window.
     */
    public ActivityHistory {
        window(hours);
        Objects.requireNonNull(asOf);
        Objects.requireNonNull(coveredSince);
        buckets = List.copyOf(buckets);
        if (buckets.size() != BUCKET_COUNT) {
            throw new IllegalArgumentException("Expected 24 buckets");
        }
    }

    /**
     * Converts a supported reporting window to its duration.
     *
     * @param hours window length in hours, one of 1, 6 or 24
     * @return duration represented by the supported window
     */
    public static Duration window(int hours) {
        if (hours != 1 && hours != 6 && hours != 24) {
            throw new IllegalArgumentException("Expected 1, 6 or 24 hours");
        }
        return Duration.ofHours(hours);
    }

    /**
     * Before coveredSince, retained counts are lower bounds.
     *
     * @param start     inclusive start of the bucket
     * @param end       exclusive end of the bucket
     * @param complete  whether retained history covers the entire bucket
     * @param succeeded number of successful executions retained in the interval
     * @param failed    number of failed executions retained in the interval
     */
    public record Bucket(Instant start, Instant end, boolean complete, long succeeded, long failed) {
        /**
         * Requires an interval of positive duration and nonnegative counts.
         */
        public Bucket {
            Objects.requireNonNull(start, "start");
            Objects.requireNonNull(end, "end");
            if (!start.isBefore(end)) {
                throw new IllegalArgumentException("Bucket start must precede end");
            }
            if (succeeded < 0 || failed < 0) {
                throw new IllegalArgumentException("Bucket counts must be non-negative");
            }
        }
    }
}
