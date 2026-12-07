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
package io.mohs.engine;

import io.mohs.core.GeneratedId;

import java.util.Objects;

/**
 * A batch's aggregate counters — {@link #pending()} is derived, never persisted. An engine-internal
 * type; {@code io.mohs.rest.batch.BatchResponse} is the equivalent wire form, without depending on
 * this one (the wrong direction).
 *
 * @param batchId   the identity of the batch
 * @param name      the human-readable name
 * @param total     the total number of batch members
 * @param succeeded the number of successful terminal executions
 * @param failed    the number of failed terminal executions
 */
public record BatchCounters(String batchId, String name, long total, long succeeded, long failed) {

    /**
     * Requires the combined successful and failed counts to fit within the batch total.
     *
     * @param batchId   the identity of the batch
     * @param name      the human-readable name
     * @param total     the total number of batch members
     * @param succeeded the number of successful terminal executions
     * @param failed    the number of failed terminal executions
     */
    public BatchCounters {
        GeneratedId.require(batchId, "batchId");
        Objects.requireNonNull(name, "name");
        if (succeeded > total || failed > total - succeeded) {
            throw new IllegalArgumentException("terminal counters exceed total");
        }
        if (total < 0 || succeeded < 0 || failed < 0) {
            throw new IllegalArgumentException("counters must not be negative");
        }
    }

    /**
     * Returns the number of batch members not yet terminal.
     *
     * @return the total minus successful and failed members
     */
    public long pending() {
        return total - succeeded - failed;
    }
}
