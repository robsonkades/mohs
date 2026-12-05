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
package io.mohs.core.schedule;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IntervalSpecTest {

    @Test
    void acceptsPositiveInterval() {
        IntervalSpec spec = new IntervalSpec(Duration.ofSeconds(30), false);

        assertThat(spec.interval()).isEqualTo(Duration.ofSeconds(30));
        assertThat(spec.afterFinish()).isFalse();
    }

    @Test
    void namedFactoriesSelectTheFiringAnchor() {
        Duration interval = Duration.ofMinutes(5);
        assertThat(IntervalSpec.fixedRate(interval)).isEqualTo(new IntervalSpec(interval, false));
        assertThat(IntervalSpec.fixedDelay(interval)).isEqualTo(new IntervalSpec(interval, true));
    }

    @Test
    void rejectsZeroInterval() {
        assertThatThrownBy(() -> new IntervalSpec(Duration.ZERO, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNegativeInterval() {
        assertThatThrownBy(() -> new IntervalSpec(Duration.ofSeconds(-1), false))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
