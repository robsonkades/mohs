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
package io.mohs.core;

import org.jspecify.annotations.Nullable;

import java.time.Duration;

/**
 * The engine's lifecycle on this node — not to be confused with pausing a job, which is
 * cluster-wide and per-job, through {@link Mohs} or REST.
 */
public interface MohsLifecycle {

    /**
     * Returns the current state of this local engine.
     *
     * @return the current lifecycle state
     */
    EngineState state();

    /**
     * Session identity of this process when available.
     *
     * @return local session identity, or null when no session is available
     */
    default @Nullable String localNodeId() {
        return null;
    }

    /**
     * Starts this engine from its created state without blocking the caller. A configured startup
     * delay keeps it in {@link EngineState#STARTING} before processing begins. The delay is local
     * to this node and begins with this call, including in manual mode.
     */
    void start();

    /**
     * Suspends claiming new work while preserving node liveness.
     */
    void pause();

    /**
     * Resumes claiming work after a pause.
     */
    void resume();

    /**
     * Stops accepting claims and waits for in-flight work for up to {@code grace}. A drain is not a cancel.
     *
     * @param grace the maximum time allowed for in-flight work to finish
     */
    void drain(Duration grace);

    /**
     * {@link #drain} followed by shutting the runners down.
     * During {@link EngineState#STARTING}, cancels startup without processing or heartbeating.
     *
     * @param grace the maximum time allowed for in-flight work to finish
     */
    void stop(Duration grace);
}
