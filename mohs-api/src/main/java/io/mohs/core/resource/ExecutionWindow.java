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
package io.mohs.core.resource;

import io.mohs.core.TechnicalKey;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * An admission exclusion window: queued work waits while the claim-time instant matches any
 * configured exclusion. Occurrences are retained for later admission. Predicates exist only in code — there is no property-based equivalent, unlike
 * {@link MohsRunner}.
 *
 * <p>This first version's predicates evaluate the {@link Instant} in UTC. Whether an exclusion
 * should respect the job's own zone is a decision for the engine consuming this window, not for
 * this contract.
 *
 * <p><b>The record's generated {@code equals()}/{@code hashCode()} are, in practice, identity-based.</b>
 * {@code exclusions} is a list of {@link Predicate}, and every call to
 * {@link Builder#excludeWeekends()}/{@link Builder#excludeDaily}/{@link Builder#excludeDates}/
 * {@link Builder#exclude} creates a new, distinct lambda — so two windows built from exactly the
 * same calls are never {@code equals()}. True value semantics would require modelling the
 * exclusions as sealed data ({@code Weekends}/{@code Dates}/{@code DailyRange}/{@code Custom})
 * rather than raw predicates: a larger change, out of scope while nothing depends on equality or
 * deduplication of this type.
 *
 * @param name       the stable name used by job definitions to select this window
 * @param exclusions predicates that exclude firing instants; the list is defensively copied
 */
public record ExecutionWindow(String name, List<Predicate<Instant>> exclusions) {

    /**
     * Copies the exclusion list so later edits cannot change the declared window.
     *
     * @param name       the stable name used by job definitions to select this window
     * @param exclusions predicates that exclude firing instants; the list is defensively copied
     */
    public ExecutionWindow {
        TechnicalKey.require(name, "name");
        exclusions = List.copyOf(exclusions); // a defensive copy (Effective Java, Item 50)
    }

    /**
     * Starts an exclusion-window builder with the supplied name.
     *
     * @param name the stable name used by job definitions to select this window
     * @return the builder for the named resource
     */
    public static Builder named(String name) {
        return new Builder(name);
    }

    /**
     * {@code true} if the instant falls inside any configured exclusion.
     *
     * @param instant the instant to evaluate
     * @return whether any configured exclusion matches the instant
     */
    public boolean excludes(Instant instant) {
        return exclusions.stream().anyMatch(exclusion -> exclusion.test(instant));
    }

    /**
     * Accumulates exclusions evaluated against UTC instants.
     */
    public static final class Builder {
        private final String name;
        private final List<Predicate<Instant>> exclusions = new ArrayList<>();

        private Builder(String name) {
            this.name = name;
        }

        /**
         * The one place the contract's "evaluated in UTC" lives — every exclusion reads the instant through it.
         */
        private static ZonedDateTime inUtc(Instant instant) {
            return instant.atZone(ZoneOffset.UTC);
        }

        /**
         * Excludes Saturdays and Sundays in UTC.
         *
         * @return this configuration stage for further customization
         */
        public Builder excludeWeekends() {
            exclusions.add(instant -> {
                DayOfWeek day = inUtc(instant).getDayOfWeek();
                return day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY;
            });
            return this;
        }

        /**
         * Excludes the supplied UTC dates using a defensive copy.
         *
         * @param dates the UTC calendar dates to exclude
         * @return this configuration stage for further customization
         */
        public Builder excludeDates(Collection<LocalDate> dates) {
            Set<LocalDate> copy = Set.copyOf(dates);
            exclusions.add(instant -> copy.contains(inUtc(instant).toLocalDate()));
            return this;
        }

        /**
         * Excludes the half-open daily interval {@code [from, to)}, in UTC.
         *
         * <p>It supports crossing midnight (for example {@code excludeDaily(22:00, 02:00)} for an
         * overnight maintenance window): when {@code from} is after {@code to}, the interval is
         * read as {@code [from, 24:00) union [00:00, to)} instead of silently becoming a no-op.
         * {@code from} equal to {@code to} remains empty by definition, as any half-open interval
         * {@code [t, t)} is.
         *
         * @param from the inclusive start of the excluded daily interval in UTC
         * @param to   the exclusive end of the excluded daily interval in UTC
         * @return this configuration stage for further customization
         */
        public Builder excludeDaily(LocalTime from, LocalTime to) {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
            if (from.equals(to)) {
                exclusions.add(instant -> false);
            } else if (from.isBefore(to)) {
                exclusions.add(instant -> {
                    LocalTime time = inUtc(instant).toLocalTime();
                    return !time.isBefore(from) && time.isBefore(to);
                });
            } else {
                exclusions.add(instant -> {
                    LocalTime time = inUtc(instant).toLocalTime();
                    return !time.isBefore(from) || time.isBefore(to);
                });
            }
            return this;
        }

        /**
         * Adds an application-defined exclusion predicate.
         *
         * @param predicate an exclusion predicate returning true for instants that must not fire
         * @return this configuration stage for further customization
         */
        public Builder exclude(Predicate<Instant> predicate) {
            exclusions.add(Objects.requireNonNull(predicate, "predicate"));
            return this;
        }

        /**
         * Builds a window with an immutable copy of the exclusions.
         *
         * @return the validated {@code ExecutionWindow}
         */
        public ExecutionWindow build() {
            return new ExecutionWindow(name, exclusions);
        }
    }
}
