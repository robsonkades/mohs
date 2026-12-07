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

import io.mohs.core.NoInput;
import io.mohs.core.job.JobKey;
import io.mohs.core.job.JobRequest;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HandlerRegistryTest {

    private static final JobHandler UNEXPECTED_INVOCATION = (payload, context) -> {
        throw new AssertionError("catalog lookup invoked a job");
    };

    record ReceiptRequest(int id) implements JobRequest {
    }

    @Test
    void requestLookupRetainsTheExplicitContractFromTheFrozenCatalog() {
        var registry = new HandlerRegistry();
        var key = JobKey.of("receipt");
        var request = new ReceiptRequest(7);
        registry.register(key, UNEXPECTED_INVOCATION, ReceiptRequest.class, "receipt-v2");
        Assertions.assertThatThrownBy(() -> registry.requestReference(request))
                .isInstanceOf(IllegalStateException.class);

        registry.freeze();

        assertThat(registry.requestReference(request)).isSameAs(registry.reference(key));
        assertThat(registry.requestReference(request).inputContract()).isEqualTo("receipt-v2");
    }

    @Test
    void handlerForAnAbstractRequestFailsAtStartup() {
        var registry = new HandlerRegistry();
        registry.register(JobKey.of("receipt"), UNEXPECTED_INVOCATION, JobRequest.class);
        Assertions.assertThatThrownBy(registry::freeze)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("concrete request class");
    }

    @Test
    void frozenCatalogRejectsMutationAndIgnoresLocalClassNamesInItsFingerprint() {
        var before = new HandlerRegistry();
        before.register(
                JobKey.of("job"), (payload, ctx) -> {
                }, String.class, "format-v1"
        );
        var afterRename = new HandlerRegistry();
        afterRename.register(
                JobKey.of("job"), (payload, ctx) -> {
                }, Object.class, "format-v1"
        );
        assertThat(before.freeze().fingerprint()).isEqualTo(afterRename.freeze().fingerprint());
        Assertions.assertThatThrownBy(() -> before.register(
                JobKey.of("new-job"),
                (payload, ctx) -> {
                }, Object.class
        )).isInstanceOf(IllegalStateException.class).hasMessageContaining("frozen");
    }

    @Test
    void noInputHasAnExplicitLocalTypeAndDurableContract() {
        HandlerRegistry registry = new HandlerRegistry();
        registry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, NoInput.class
        );

        assertThat(registry.payloadType(JobKey.of("welcome-email"))).contains(NoInput.class);
        assertThat(registry.reference(JobKey.of("welcome-email")).inputContract()).isEqualTo("welcome-email");
    }

    @Test
    void registerWithPayloadTypeIsFindable() {
        HandlerRegistry registry = new HandlerRegistry();
        registry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, String.class
        );

        assertThat(registry.payloadType(JobKey.of("welcome-email"))).contains(String.class);
    }

    @Test
    void unknownJobHasNoPayloadType() {
        HandlerRegistry registry = new HandlerRegistry();

        assertThat(registry.payloadType(JobKey.of("ghost"))).isEmpty();
    }

    @Test
    void findStillResolvesTheHandlerRegardlessOfPayloadType() throws Exception {
        HandlerRegistry registry = new HandlerRegistry();
        registry.register(
                JobKey.of("welcome-email"), (payload, ctx) -> {
                }, String.class
        );

        assertThat(registry.find(JobKey.of("welcome-email"))).isPresent();
    }
}
