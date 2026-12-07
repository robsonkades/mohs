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
package io.mohs.rest.batch;

import io.mohs.core.GeneratedId;
import io.mohs.core.Mohs;
import io.mohs.rest.ApiPaths;
import io.mohs.rest.ExplicitRestRegistration;
import io.mohs.rest.error.BatchNotFoundException;
import io.mohs.rest.error.PayloadValidationException;
import org.springframework.context.annotation.Conditional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * {@code GET /batches/{id}} — a batch's aggregate counters and state.
 */
@Conditional(ExplicitRestRegistration.class)
@RestController
@RequestMapping("${mohs.api.base-path:" + ApiPaths.V1 + "}/batches")
public class BatchesController {

    private final Mohs mohs;

    /**
     * Creates a {@code BatchesController} with the supplied values.
     *
     * @param mohs the scheduling and operations facade
     */
    public BatchesController(Mohs mohs) {
        this.mohs = Objects.requireNonNull(mohs, "mohs");
    }

    /**
     * A seek on the primary key, flat in the batch's size — the maintained counter is what pays for
     * this route being cheap.
     *
     * <p>{@code pending} and {@code state} are derived from the three counters by
     * {@link BatchResponse#from} rather than stored: one more column could drift from the others, and
     * there is no question it would answer any faster.
     *
     * @param id the identity of the execution
     * @return the batch counters and completion state
     */
    @GetMapping("/{id}")
    public BatchResponse get(@PathVariable String id) {
        String batchId = PayloadValidationException.validating(
                "id",
                () -> GeneratedId.require(id, "batchId")
        );
        return mohs.findBatch(batchId)
                .map(BatchResponse::from)
                .orElseThrow(() -> new BatchNotFoundException(id));
    }
}
