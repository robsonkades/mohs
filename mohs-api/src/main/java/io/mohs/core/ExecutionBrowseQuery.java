/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.core;

import io.mohs.core.execution.ExecutionState;
import io.mohs.core.job.JobKey;
import org.jspecify.annotations.Nullable;

import java.text.Normalizer;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/**
 * Global history exploration. Time bounds are [from, to); cursors belong to the entire filter/order.
 *
 * @param jobKey job to include, or null for all jobs
 * @param status execution state to include, or null for all states
 * @param from   inclusive lower bound on scheduled time, or null for no lower bound
 * @param to     exclusive upper bound on scheduled time, or null for no upper bound
 * @param text   search text, up to 200 characters before normalization
 * @param order  creation order used for paging
 * @param cursor continuation token from the previous page of the same search, or null for the first page
 * @param limit  maximum page size, from 1 through 100
 */
public record ExecutionBrowseQuery(@Nullable JobKey jobKey, @Nullable ExecutionState status,
                                   @Nullable Instant from, @Nullable Instant to, String text, Order order,
                                   @Nullable String cursor, int limit) {
    /**
     * Creation order, with the unique UUIDv7 execution identity as the deterministic key.
     */
    public enum Order {
        /**
         * Oldest execution identities first.
         */
        ASC,
        /**
         * Newest execution identities first.
         */
        DESC
    }

    /**
     * Normalizes search text and time bounds and validates the cursor and page size.
     */
    public ExecutionBrowseQuery {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(order, "order");
        if (text.length() > 200) {
            throw new IllegalArgumentException("q must have at most 200 characters");
        }
        text = normalize(text);
        if (from != null && to != null && !from.isBefore(to)) {
            throw new IllegalArgumentException("from must be before to");
        }
        // Both predicates use the next representable microsecond: >= lower and < upper.
        // Flooring an exclusive upper bound would incorrectly discard the preceding stored instant.
        if (from != null) {
            from = TimePrecision.eligible(from);
        }
        if (to != null) {
            to = TimePrecision.eligible(to);
        }
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("size must be between 1 and 100");
        }
        if (cursor != null && (cursor.isBlank() || cursor.length() > 1024)) {
            throw new IllegalArgumentException("invalid cursor");
        }
    }

    /**
     * The same Unicode normalization on every database, including decomposed accents and literal %, _ and brackets.
     *
     * @param value text to normalize for matching
     * @return stripped, lower-case text with combining marks removed
     */
    public static String normalize(String value) {
        String decomposed = Normalizer.normalize(value, Normalizer.Form.NFD);
        StringBuilder unmarked = null;
        int segmentStart = 0;
        for (int offset = 0; offset < decomposed.length(); ) {
            int codePoint = decomposed.codePointAt(offset);
            int next = offset + Character.charCount(codePoint);
            int type = Character.getType(codePoint);
            if (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                    || type == Character.ENCLOSING_MARK) {
                if (unmarked == null) {
                    unmarked = new StringBuilder(decomposed.length());
                }
                unmarked.append(decomposed, segmentStart, offset);
                segmentStart = next;
            }
            offset = next;
        }
        String result = unmarked == null ? decomposed : unmarked.append(
                decomposed,
                segmentStart,
                decomposed.length()
        ).toString();
        // Lowercase the whole remaining string: casing can depend on neighboring characters.
        return result.toLowerCase(Locale.ROOT).strip();
    }
}
