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

import io.mohs.core.TimePrecision;

import java.time.Duration;
import java.util.Objects;

/**
 * An interval-based schedule: fixed-rate when {@code afterFinish} is {@code false} (anchored to the
 * scheduled firing time), fixed-delay when {@code true} (anchored to the end of the previous
 * execution).
 *
 * @param interval    the positive interval between firings
 * @param afterFinish whether the interval starts at completion rather than the scheduled firing instant
 */
public record IntervalSpec(Duration interval, boolean afterFinish) implements Schedule {

    /**
     * Requires a positive interval representable in whole microseconds.
     *
     * @param interval    the positive interval between firings
     * @param afterFinish whether the interval starts at completion rather than the scheduled firing instant
     */
    public IntervalSpec {
        Objects.requireNonNull(interval, "interval");
        TimePrecision.micros(interval);
        if (interval.isZero() || interval.isNegative()) {
            throw new IllegalArgumentException("interval must be positive");
        }
    }

    /**
     * Measures each interval from the previous scheduled firing time.
     *
     * @param interval the positive time between scheduled firings
     * @return a fixed-rate schedule
     */
    public static IntervalSpec fixedRate(Duration interval) {
        return new IntervalSpec(interval, false);
    }

    /**
     * Measures the interval from completion of the previous scheduled execution.
     *
     * @param delay the positive wait after completion
     * @return a fixed-delay schedule
     */
    public static IntervalSpec fixedDelay(Duration delay) {
        return new IntervalSpec(delay, true);
    }
}
