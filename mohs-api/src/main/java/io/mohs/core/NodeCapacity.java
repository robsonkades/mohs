package io.mohs.core;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import io.mohs.core.resource.RunnerMode;

/** Local best-effort readings from a single responding process. */
public record NodeCapacity(@Nullable String nodeId, EngineState state, Instant asOf, List<Runner> runners) {
    public NodeCapacity { runners = List.copyOf(runners); }
    public record Runner(String name, RunnerMode mode, int max, int active, int queued, @Nullable String description) {
        public Runner(String name, RunnerMode mode, int max, int active, int queued) { this(name, mode, max, active, queued, null); }
    }
}
