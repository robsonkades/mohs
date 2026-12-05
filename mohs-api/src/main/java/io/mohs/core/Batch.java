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
package io.mohs.core;

/**
 * Identity of an accepted batch. Inside a host transaction it becomes durable only at commit.
 * Read {@link Mohs#findBatch} for durable progress; global execution listeners are best-effort.
 *
 * @param batchId the batch identity
 */
public record Batch(String batchId) {
    /**
     * Validates the batch identity as a canonical UUIDv7.
     */
    public Batch {
        GeneratedId.require(batchId, "batchId");
    }
}
