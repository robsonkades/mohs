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

import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import io.mohs.core.definition.JobDefinition;
import io.mohs.core.job.JobKey;
import io.mohs.core.job.JobRef;
import io.mohs.core.job.JobRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.util.ClassUtils;

/**
 * Local executable catalog. Persisted contracts are decoded only with a locally declared type.
 */
public final class HandlerRegistry {
    private final Map<JobKey, Registration> invocations = new ConcurrentHashMap<>();
    private final Consumer<JobDefinition> policyValidator;
    private @Nullable ExecutableCatalog frozen;
    private volatile @Nullable Map<Class<?>, JobRef<?>> requestJobs;

    /**
     * Creates a registry with no additional policy checks.
     */
    public HandlerRegistry() {
        this(definition -> {
        });
    }

    /**
     * Creates a registry that delegates policy checks to the supplied validator.
     *
     * @param policyValidator validator for the execution policies referenced by a job
     */
    public HandlerRegistry(Consumer<JobDefinition> policyValidator) {
        this.policyValidator = Objects.requireNonNull(policyValidator, "policyValidator");
    }

    /**
     * Checks the policies referenced by a job before publication.
     *
     * @param definition job definition whose execution policies are checked
     */
    public void validatePolicy(JobDefinition definition) {
        policyValidator.accept(definition);
    }

    /**
     * Registers a handler using the executable key as its input contract.
     *
     * @param key         key under which the executable is registered
     * @param handler     code invoked for the executable
     * @param payloadType declared Java input type
     */
    public void register(JobKey key, JobHandler handler, Class<?> payloadType) {
        register(key, handler, payloadType, key.value());
    }

    /**
     * Registers or replaces a handler before the catalog is frozen.
     *
     * @param key           key under which the executable is registered
     * @param handler       code invoked for the executable
     * @param payloadType   declared Java input type
     * @param inputContract stable identifier of the persisted input format
     */
    public synchronized void register(JobKey key, JobHandler handler, Class<?> payloadType, String inputContract) {
        if (frozen != null) {
            throw new IllegalStateException("executable catalog is frozen; restart to change registrations");
        }
        var reference = new JobRef<>(key, payloadType, inputContract);
        invocations.put(key, new Registration(Objects.requireNonNull(handler, "handler"), reference));
    }

    /**
     * Looks up the code registered under an executable key.
     *
     * @param key key under which the executable is registered
     * @return registered handler, or empty for an unknown key
     */
    public Optional<JobHandler> find(JobKey key) {
        return Optional.ofNullable(invocations.get(Objects.requireNonNull(key, "key"))).map(Registration::handler);
    }

    /**
     * Looks up the Java input type recorded at registration.
     *
     * @param key key under which the executable is registered
     * @return declared input type, or empty for an unknown key
     */
    public Optional<Class<?>> payloadType(JobKey key) {
        return Optional.ofNullable(invocations.get(Objects.requireNonNull(
                key,
                "key"
        ))).map(r -> r.reference().payloadType());
    }

    /**
     * Resolves a registered executable or throws if the key is unknown.
     *
     * @param key key under which the executable is registered
     * @return registered executable reference carrying the payload type and contract
     */
    public JobRef<?> reference(JobKey key) {
        var registration = invocations.get(Objects.requireNonNull(key, "key"));
        if (registration == null) {
            throw new IllegalArgumentException("no registered executable '" + key.value() + "'");
        }
        return registration.reference();
    }

    /**
     * Freezes the local executable identities before publishing or joining the cluster.
     *
     * @return immutable catalog used for worker compatibility checks
     */
    public synchronized ExecutableCatalog freeze() {
        if (frozen == null) {
            var contracts = new HashMap<JobKey, String>();
            var requests = new HashMap<Class<?>, JobRef<?>>();
            for (Registration registration : invocations.values()) {
                JobRef<?> job = registration.reference();
                contracts.put(job.key(), job.inputContract());
                Class<?> type = job.payloadType();
                if (JobRequest.class.isAssignableFrom(type)) {
                    if (Modifier.isAbstract(type.getModifiers())) {
                        throw new IllegalStateException("job '" + job.key().value()
                                + "' must declare a concrete request class, got " + type.getName());
                    }
                    JobRef<?> previous = requests.putIfAbsent(type, job);
                    if (previous != null) {
                        throw new IllegalStateException("request type " + type.getName() + " is registered for both '"
                                + previous.key().value() + "' and '" + job.key().value() + "'");
                    }
                }
            }
            frozen = new ExecutableCatalog(contracts);
            requestJobs = Map.copyOf(requests);
        }
        return frozen;
    }

    /**
     * Resolves a request against the complete local catalog before its input is persisted.
     *
     * @param request the application request to route
     * @return the executable reference including its persisted input contract
     * @throws IllegalStateException if the catalog is still being initialized
     * @throws IllegalArgumentException if no executable accepts the concrete request type
     */
    public JobRef<?> requestReference(JobRequest request) {
        Objects.requireNonNull(request, "request");
        var jobs = requestJobs;
        if (jobs == null) {
            throw new IllegalStateException("submit job requests after the executable catalog has been initialized");
        }
        Class<?> type = request.getClass();
        JobRef<?> job = jobs.get(type);
        if (job == null) {
            throw new IllegalArgumentException("no executable registered for request type " + type.getName());
        }
        return job;
    }

    /**
     * Checks the input instance and any explicitly declared type against the registration.
     *
     * @param key          key under which the executable is registered
     * @param input        Java value to validate against the registered type
     * @param declaredType input type supplied by the caller, or null to check only the value
     */
    public void validateInput(JobKey key, Object input, @Nullable Class<?> declaredType) {
        Class<?> expected = boxed(reference(key).payloadType());
        if (!expected.isInstance(Objects.requireNonNull(input, "input"))
                || declaredType != null && !expected.equals(boxed(declaredType))) {
            throw new IllegalArgumentException("job '" + key.value() + "' expects " + expected.getName()
                    + "; received " + input.getClass().getName());
        }
    }

    /**
     * Rejects persisted input with a different contract from the registered executable.
     *
     * @param key      key under which the executable is registered
     * @param contract persisted input format identifier
     */
    public void requireContract(JobKey key, String contract) {
        String expected = reference(key).inputContract();
        if (!expected.equals(contract)) {
            throw new IllegalArgumentException("job '" + key.value()
                    + "' expects input contract '" + expected + "'; received '" + contract + "'");
        }
    }

    /**
     * Encodes and validates a JSON snapshot for a registered executable.
     *
     * @param key   key under which the executable is registered
     * @param input Java value to validate against the registered type
     * @return JSON input snapshot tagged with the registered contract
     */
    public JobPayload encode(JobKey key, Object input) {
        return InputCodec.JSON.encode(reference(key), input);
    }

    /**
     * Checks the persisted contract before decoding the handler input.
     *
     * @param key   key of the executable that will receive the decoded input
     * @param input persisted JSON and its contract identifier
     * @return input reconstructed with the executable's registered Java type
     */
    public Object decode(JobKey key, JobPayload input) {
        return InputCodec.JSON.decode(input, reference(key));
    }

    private static Class<?> boxed(Class<?> type) {
        return ClassUtils.resolvePrimitiveIfNecessary(type);
    }

    private record Registration(JobHandler handler, JobRef<?> reference) {
    }
}
