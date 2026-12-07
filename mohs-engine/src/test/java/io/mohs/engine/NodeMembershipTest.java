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

import io.mohs.core.ClusterNodeCapacity.Reading;
import io.mohs.core.EngineState;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NodeMembershipTest {
    private static final Duration TTL = Duration.ofSeconds(15);
    private static final Instant START = Instant.parse("2026-08-15T00:00:00Z");
    private final NodeStore nodes = mock(NodeStore.class);
    private final ExecutableCatalog catalog = new ExecutableCatalog(Map.of());
    private final Reading capacity = new Reading(0, 64, List.of());
    private final NodeMembership membership = new NodeMembership(nodes, TTL, () -> catalog, () -> capacity);
    private final String id = membership.nodeId();

    private StoredNode snapshot(EngineState state, Instant now) {
        return new StoredNode(id, state, now, now.plus(TTL), false);
    }

    private void register() {
        when(nodes.register(id, EngineState.RUNNING, TTL, catalog, capacity)).thenReturn(snapshot(EngineState.RUNNING, START));
        membership.heartbeat(EngineState.RUNNING);
    }

    @Test
    void advancesTheRecoveryClockOnReadAndRenewsAtTheDatabaseDeadline() {
        register();
        Instant before = START.plusSeconds(4);
        Instant due = START.plusSeconds(5);
        when(nodes.observeLiveSession(id, EngineState.RUNNING)).thenReturn(Optional.of(before), Optional.of(due));
        when(nodes.renew(id, EngineState.RUNNING, TTL, capacity)).thenReturn(Optional.of(snapshot(EngineState.RUNNING, due)));

        membership.heartbeat(EngineState.RUNNING);
        assertThat(membership.observedAt()).isEqualTo(before);
        assertThat(membership.untilRenewal()).isLessThanOrEqualTo(Duration.ofSeconds(1));
        verify(nodes, never()).renew(id, EngineState.RUNNING, TTL, capacity);

        membership.heartbeat(EngineState.RUNNING);
        verify(nodes).renew(id, EngineState.RUNNING, TTL, capacity);
        assertThat(membership.observedAt()).isEqualTo(due);
    }

    @Test
    void retryingAnUnconfirmedRegisterRenewsThePersistedGrantBeforeSchedulingItsNextDeadline() {
        Instant fresh = START.plusSeconds(14);
        when(nodes.register(id, EngineState.RUNNING, TTL, catalog, capacity))
                .thenThrow(new IllegalStateException("response lost"))
                .thenReturn(snapshot(EngineState.RUNNING, START));
        when(nodes.renew(id, EngineState.RUNNING, TTL, capacity)).thenReturn(Optional.of(snapshot(EngineState.RUNNING, fresh)));
        assertThatThrownBy(() -> membership.heartbeat(EngineState.RUNNING)).isInstanceOf(IllegalStateException.class);
        membership.heartbeat(EngineState.RUNNING);
        assertThat(membership.nodeId()).isEqualTo(id);
        assertThat(membership.observedAt()).isEqualTo(fresh);
    }

    @Test
    void changingStatePublishesWithoutWaitingForTheDeadline() {
        register();
        when(nodes.renew(id, EngineState.PAUSED, TTL, capacity)).thenReturn(Optional.of(snapshot(EngineState.PAUSED, START)));
        membership.heartbeat(EngineState.PAUSED);
        verify(nodes).renew(id, EngineState.PAUSED, TTL, capacity);
        verify(nodes, never()).observeLiveSession(id, EngineState.PAUSED);
    }

    @Test
    void aFailedObservationDoesNotAdvanceValidityAndTheNextTickMustRenew() {
        register();
        when(nodes.observeLiveSession(id, EngineState.RUNNING)).thenThrow(new IllegalStateException("unavailable"));
        assertThatThrownBy(() -> membership.heartbeat(EngineState.RUNNING)).isInstanceOf(IllegalStateException.class);
        assertThat(membership.observedAt()).isEqualTo(START);
        when(nodes.renew(id, EngineState.RUNNING, TTL, capacity)).thenReturn(Optional.of(snapshot(EngineState.RUNNING, START)));
        membership.heartbeat(EngineState.RUNNING);
        verify(nodes).renew(id, EngineState.RUNNING, TTL, capacity);
    }
}
