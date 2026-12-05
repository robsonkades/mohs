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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class BatchResponseTest {

    @Test
    void factoryRejectsCountsThatOverflowThePendingCalculation() {
        assertThatIllegalArgumentException().isThrownBy(
                () -> BatchResponse.of("batch-1", "nightly", 0, Long.MAX_VALUE, Long.MAX_VALUE)
        );
    }

    @Test
    void explicitPendingAndStateMustAgreeWithTheCounters() {
        assertThatIllegalArgumentException().isThrownBy(
                () -> new BatchResponse("batch-1", "nightly", BatchState.RUNNING, 10, 6, 1, 2)
        );
        assertThatIllegalArgumentException().isThrownBy(
                () -> new BatchResponse("batch-1", "nightly", BatchState.COMPLETED, 10, 6, 1, 3)
        );
    }

    @Test
    void ofDerivesPendingAndRunningState() {
        BatchResponse response = BatchResponse.of("batch-1", "nightly", 10, 6, 1);

        assertThat(response.pending()).isEqualTo(3);
        assertThat(response.state()).isEqualTo(BatchState.RUNNING);
    }

    @Test
    void ofDerivesCompletedStateWhenNothingIsPending() {
        BatchResponse response = BatchResponse.of("batch-1", "nightly", 10, 8, 2);

        assertThat(response.pending()).isZero();
        assertThat(response.state()).isEqualTo(BatchState.COMPLETED);
    }
}
