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

import io.mohs.core.ClusterNodeCapacity;
import io.mohs.core.ClusterNodeCapacity.Reading;
import io.mohs.core.EngineState;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Durable sessions. The store arbitrates renewal and irrevocable revocation with its own clock.
 */
public interface NodeStore {
    /**
     * The identity is known but cannot be renewed or reused.
     */
    final class SessionExpired extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        /**
         * Signals that a worker must register a fresh session identity before continuing.
         */
        public SessionExpired() {
            super("session identity expired; rejoin with a fresh node ID");
        }
    }

    /**
     * Creates a fresh session; repeating an unconfirmed creation with the same ID is safe.
     *
     * @param nodeId  identifier of the owning node session
     * @param state   lifecycle state to record with the heartbeat
     * @param ttl     session lifetime measured on the database clock
     * @param catalog locally registered executable keys and input contracts
     * @return persisted session and its database-clock expiry
     */
    StoredNode register(String nodeId, EngineState state, Duration ttl, ExecutableCatalog catalog);

    /**
     * Empty means the session expired or was revoked, and rejoining requires a fresh identity.
     *
     * @param nodeId identifier of the owning node session
     * @param state  lifecycle state to record with the heartbeat
     * @param ttl    session lifetime measured on the database clock
     * @return renewed session, or empty if it can no longer be renewed
     */
    Optional<StoredNode> renew(String nodeId, EngineState state, Duration ttl);

    /**
     * Registers a session with its first capacity sample when the store supports publication.
     *
     * @param nodeId owning session identity
     * @param state lifecycle state
     * @param ttl session lifetime
     * @param catalog locally registered executables
     * @param capacity dispatch and runner observations
     * @return persisted session
     */
    default StoredNode register(String nodeId, EngineState state, Duration ttl, ExecutableCatalog catalog,
            Reading capacity) {
        return register(nodeId, state, ttl, catalog);
    }

    /**
     * Publishes a capacity sample with a successful lease renewal.
     *
     * @param nodeId owning session identity
     * @param state lifecycle state
     * @param ttl session lifetime
     * @param capacity dispatch and runner observations
     * @return renewed session when its previous lease is still valid
     */
    default Optional<StoredNode> renew(String nodeId, EngineState state, Duration ttl, Reading capacity) {
        return renew(nodeId, state, ttl);
    }

    /**
     * Reads the latest published samples, ordered by session identity.
     *
     * @return retained sessions, including those without a live reading
     */
    default List<ClusterNodeCapacity> clusterCapacity() {
        throw new UnsupportedOperationException("Cluster capacity is unavailable");
    }

    /**
     * Reads database time if this session is live and its published state matches.
     * An empty result asks the engine to use the locking renewal path. Stores without a
     * read-only probe retain their existing renewal behavior.
     *
     * @param nodeId session to observe
     * @param state expected published state
     * @return time sampled by the store for this observation
     */
    default Optional<Instant> observeLiveSession(String nodeId, EngineState state) {
        return Optional.empty();
    }

    /**
     * Revalidates expiration under the same lock as renewal, then irrevocably revokes the session.
     *
     * @param nodeId identifier of the owning node session
     * @return true if the session is now revoked, including a session already revoked
     */
    boolean revokeExpired(String nodeId);

    /**
     * Revokes after graceful draining; outstanding work becomes recoverable.
     *
     * @param nodeId identifier of the owning node session
     */
    void stop(String nodeId);

    /**
     * Includes revoked sessions awaiting cleanup; lifecycle and validity are separate facts.
     *
     * @return retained sessions, including revoked sessions awaiting cleanup
     */
    List<StoredNode> findAll();

    /**
     * Deletes only old revoked sessions without outstanding work.
     *
     * @param cutoff exclusive upper bound on the last heartbeat time
     * @return number of old, revoked and unreferenced sessions deleted
     */
    int deleteHeartbeatsBefore(Instant cutoff);
}
