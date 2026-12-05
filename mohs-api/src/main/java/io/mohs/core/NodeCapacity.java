package io.mohs.core;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;
import io.mohs.core.resource.RunnerMode;

/**
 * Local best-effort readings from a single responding process.
 *
 * @param nodeId  the local node identity, or null before registration
 * @param state   the engine's lifecycle state at observation
 * @param asOf    the observation time
 * @param runners the capacity readings for the local runners
 */
public record NodeCapacity(@Nullable String nodeId, EngineState state, Instant asOf, List<Runner> runners) {
    /**
     * Snapshots the runner list at the specified observation time.
     */
    public NodeCapacity {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(asOf, "asOf");
        runners = List.copyOf(runners);
    }

    /**
     * Reports one runner's active work and queued work separately.
     *
     * @param name        the nonblank configured runner name
     * @param mode        the configured workload mode
     * @param max         the positive concurrency ceiling
     * @param active      the nonnegative number of executing tasks
     * @param queued      the nonnegative number of waiting tasks, sampled separately from active tasks
     * @param description the optional operator-facing description
     */
    public record Runner(String name, RunnerMode mode, int max, int active, int queued, @Nullable String description) {
        /**
         * Requires positive capacity and nonnegative active and queued task counts.
         */
        public Runner {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(mode, "mode");
            if (name.isBlank()) {
                throw new IllegalArgumentException("name must not be blank");
            }
            if (max <= 0) {
                throw new IllegalArgumentException("max must be positive");
            }
            if (active < 0 || queued < 0) {
                throw new IllegalArgumentException("active and queued must not be negative");
            }
        }

        /**
         * Records runner occupancy when no description has been configured.
         *
         * @param name   the nonblank configured runner name
         * @param mode   the configured workload mode
         * @param max    the positive concurrency ceiling
         * @param active the nonnegative number of executing tasks
         * @param queued the nonnegative number of waiting tasks, sampled separately from active tasks
         */
        public Runner(String name, RunnerMode mode, int max, int active, int queued) {
            this(name, mode, max, active, queued, null);
        }
    }
}
