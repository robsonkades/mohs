/*
 * Copyright 2026 The Mohs Authors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy at https://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software distributed under
 * the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND.
 */
package io.mohs.engine;

import io.github.robsonkades.uuidv7.UUIDv7;
import io.mohs.core.ClusterNodeCapacity.Reading;
import io.mohs.core.EngineState;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Owns this process's session; handlers retain the immutable identity of their own acquisition.
 */
final class NodeMembership {
    private final NodeStore nodes;
    private final Duration ttl;
    private final Duration renewalInterval;
    private final Supplier<ExecutableCatalog> catalog;
    private final Supplier<Reading> capacity;
    private volatile String nodeId = UUIDv7.randomUUIDString();
    private @Nullable StoredNode confirmed;
    private @Nullable Instant observedAt;
    private long nextRenewalNanos;
    private boolean renewalScheduled;
    private boolean registrationUnconfirmed;

    NodeMembership(NodeStore nodes, Duration ttl, Supplier<ExecutableCatalog> catalog, Supplier<Reading> capacity) {
        this.capacity = Objects.requireNonNull(capacity, "capacity");
        this.nodes = Objects.requireNonNull(nodes, "nodes");
        this.ttl = Objects.requireNonNull(ttl, "ttl");
        this.renewalInterval = ttl.dividedBy(3);
        this.catalog = Objects.requireNonNull(catalog, "catalog");
    }

    String nodeId() {
        return nodeId;
    }

    Instant observedAt() {
        return Objects.requireNonNull(observedAt, "session heartbeat has not been confirmed");
    }

    Duration untilRenewal() {
        if (!renewalScheduled) {
            return renewalInterval;
        }
        return Duration.ofNanos(Math.max(0, nextRenewalNanos - System.nanoTime()));
    }

    /**
     * Serialized by the engine lifecycle/tick owner. A timeout never fabricates confirmation.
     */
    void heartbeat(EngineState state) {
        long started = System.nanoTime();
        long remaining = nextRenewalNanos - started;
        boolean canObserve = renewalScheduled && remaining > 0;
        // A failed read or write leaves the next tick on the locking path with normal retry backoff.
        renewalScheduled = false;
        if (confirmed != null) {
            if (canObserve && state == confirmed.state() && observe(confirmed, started, remaining)) {
                return;
            }
            var renewed = nodes.renew(nodeId, state, ttl, capacity.get());
            if (renewed.isPresent()) {
                confirm(renewed.orElseThrow(), started);
                return;
            }
            nodeId = UUIDv7.randomUUIDString();
            confirmed = null;
        }
        boolean retrying = registrationUnconfirmed;
        registrationUnconfirmed = true;
        try {
            StoredNode session = nodes.register(nodeId, state, ttl, catalog.get(), capacity.get());
            if (retrying) {
                // An idempotent register may return a nearly expired grant from a lost response.
                session = nodes.renew(nodeId, state, ttl, capacity.get()).orElseThrow(NodeStore.SessionExpired::new);
            }
            confirm(session, started);
        } catch (NodeStore.SessionExpired _) {
            // The original register may have committed before its response was lost.
            nodeId = UUIDv7.randomUUIDString();
            confirm(nodes.register(nodeId, state, ttl, catalog.get(), capacity.get()), started);
        }
        registrationUnconfirmed = false;
    }

    private boolean observe(StoredNode session, long started, long remainingNanos) {
        var sample = nodes.observeLiveSession(nodeId, session.state());
        if (sample.isEmpty()) {
            return false;
        }
        Instant now = sample.orElseThrow();
        Instant renewAt = session.lastHeartbeatAt().plus(renewalInterval);
        if (now.isBefore(session.lastHeartbeatAt()) || !now.isBefore(renewAt)) {
            return false;
        }
        long databaseRemaining = Duration.between(now, renewAt).toNanos();
        nextRenewalNanos = started + Math.min(remainingNanos, databaseRemaining);
        renewalScheduled = true;
        observedAt = now;
        return true;
    }

    private void confirm(StoredNode session, long requestStarted) {
        confirmed = session;
        observedAt = session.lastHeartbeatAt();
        nextRenewalNanos = requestStarted + renewalInterval.toNanos();
        renewalScheduled = true;
    }

    void stop() {
        nodes.stop(nodeId);
        confirmed = null;
    }
}
