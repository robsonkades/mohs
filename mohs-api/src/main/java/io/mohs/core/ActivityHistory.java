package io.mohs.core;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Retained terminal outcomes, grouped by finish time in half-open intervals. */
public record ActivityHistory(int hours, Instant asOf, Instant coveredSince, List<Bucket> buckets) {
    public static final int BUCKET_COUNT = 24;

    public ActivityHistory {
        window(hours);
        Objects.requireNonNull(asOf);
        Objects.requireNonNull(coveredSince);
        buckets = List.copyOf(buckets);
        if (buckets.size() != BUCKET_COUNT) throw new IllegalArgumentException("Expected 24 buckets");
    }

    public static Duration window(int hours) {
        if (hours != 1 && hours != 6 && hours != 24) throw new IllegalArgumentException("Expected 1, 6 or 24 hours");
        return Duration.ofHours(hours);
    }

    /** Before coveredSince, retained counts are lower bounds. */
    public record Bucket(Instant start, Instant end, boolean complete, long succeeded, long failed) {}
}
