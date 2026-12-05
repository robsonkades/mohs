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
package io.mohs.core.job;

import io.mohs.core.Mohs;
import io.mohs.core.TechnicalKey;

import java.util.Objects;

/**
 * A typed reference to a job definition, binding its {@link JobKey} to the payload type at compile
 * time.
 *
 * <p>Passing a {@code JobRef<WelcomeEmail>} to {@link Mohs#enqueue(JobRef, Object)} makes an
 * incompatible payload a compilation error rather than a runtime surprise — the point of preferring
 * typed references over stringly-typed ones.
 *
 * @param <T>           the payload type accepted by the referenced job
 * @param key           the stable identity of the job
 * @param payloadType   the runtime class of the job payload
 * @param inputContract the stable persisted format identifier
 */
public record JobRef<T>(JobKey key, Class<T> payloadType, String inputContract) {

    /**
     * Validates the input contract name and retains the declared Java payload type.
     *
     * @param key           the stable identity of the job
     * @param payloadType   the runtime class of the job payload
     * @param inputContract the stable persisted format identifier
     */
    public JobRef {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(payloadType, "payloadType");
        inputContract = TechnicalKey.require(inputContract, "inputContract");
    }

    /**
     * Creates a typed job reference for scheduling without string-based payload checks.
     *
     * @param <T>         the payload type accepted by the referenced job
     * @param id          the stable identity of the job
     * @param payloadType the runtime class of the job payload
     * @return the typed reference to the job
     */
    public static <T> JobRef<T> of(String id, Class<T> payloadType) {
        return new JobRef<>(JobKey.of(id), payloadType, id);
    }

    /**
     * The contract identity stays stable across compatible Java class renames.
     *
     * @param <T>           the locally declared input type
     * @param id            the job identity
     * @param payloadType   the local Java class
     * @param inputContract the stable persisted format identifier
     * @return the typed reference
     */
    public static <T> JobRef<T> of(String id, Class<T> payloadType, String inputContract) {
        return new JobRef<>(JobKey.of(id), payloadType, inputContract);
    }
}
