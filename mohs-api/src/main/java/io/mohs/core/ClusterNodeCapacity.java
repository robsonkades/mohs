package io.mohs.core;

import io.mohs.core.NodeCapacity.Runner;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Capacity at a session's last heartbeat. The database checks session validity when serving the list.
 *
 * @param nodeId session identity
 * @param state last published lifecycle state
 * @param asOf database timestamp of the last heartbeat
 * @param live whether the session is unrevoked and unexpired
 * @param capacity dispatch and runner readings, absent for an expired session or an older writer
 */
public record ClusterNodeCapacity(String nodeId, EngineState state, Instant asOf, boolean live,
        @Nullable Reading capacity) {

    /**
     * Captures the engine-wide dispatch budget and executor readings at the same heartbeat.
     *
     * @param inFlight submitted dispatches that have not completed
     * @param dispatchLimit maximum concurrent dispatches on this engine
     * @param runners local executor readings
     */
    public record Reading(int inFlight, int dispatchLimit, List<Runner> runners) {
        /** Takes an immutable copy of the runner samples. */
        public Reading {
            if (dispatchLimit <= 0 || inFlight < 0) {
                throw new IllegalArgumentException("Invalid dispatch occupancy " + inFlight + " / " + dispatchLimit);
            }
            runners = List.copyOf(runners);
        }
    }

    /** Requires a session identity, lifecycle state and database timestamp. */
    public ClusterNodeCapacity {
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(asOf, "asOf");
    }
}
