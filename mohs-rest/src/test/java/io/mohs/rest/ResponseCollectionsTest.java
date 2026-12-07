/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.rest;

import io.mohs.core.ActivityHistory;
import io.mohs.core.execution.ExecutionState;
import io.mohs.rest.execution.ExecutionSliceResponse;
import io.mohs.rest.execution.ExecutionSummaryResponse;
import io.mohs.rest.overview.ActivityHistoryResponse;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResponseCollectionsTest {
    private static final Instant NOW = Instant.parse("2026-12-04T12:00:00Z");

    @Test
    void pageRetainsItemsAndStatusOrderWhenSourceCollectionsChange() {
        var item = new ExecutionSummaryResponse("execution", "job", ExecutionState.RUNNING, NOW, NOW, "tester");
        var items = new ArrayList<>(List.of(item));
        var counts = new LinkedHashMap<ExecutionState, Long>();
        counts.put(ExecutionState.FAILED, 2L);
        counts.put(ExecutionState.RUNNING, 1L);
        var page = new ExecutionSliceResponse(items, null, 1L, counts, NOW, NOW);

        items.clear();
        counts.clear();

        assertThat(page.items()).containsExactly(item);
        assertThat(page.countsByStatus().keySet()).containsExactly(ExecutionState.FAILED, ExecutionState.RUNNING);
        assertThat(page.countsByStatus().values()).containsExactly(2L, 1L);
        assertThatThrownBy(() -> page.items().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> page.countsByStatus().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void historyRetainsItsBucketsWhenTheSourceListChanges() {
        Instant start = NOW.minusSeconds(3_600);
        var bucket = new ActivityHistory.Bucket(start, NOW, true, 2, 1);
        var buckets = new ArrayList<>(List.of(bucket));
        var history = new ActivityHistoryResponse(1, NOW, start, 2, 1, buckets);

        buckets.clear();

        assertThat(history.buckets()).containsExactly(bucket);
        assertThatThrownBy(() -> history.buckets().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
