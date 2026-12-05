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
package io.mohs.core.definition;

import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;

import io.mohs.core.job.JobRef;
import io.mohs.core.job.JobRequest;

/**
 * Declares reusable executable code. Expose this value as a Spring singleton bean:
 * the starter registers it before workers start. Creating the value alone has no effect.
 * The action stays local; only the stable job key and invocation data are persisted.
 *
 * @param <T>     the input contract
 * @param job     the shared typed reference used by callers
 * @param action  the application action, typically calling an injected service
 * @param options the reusable execution policy
 */
public record JobRegistration<T>(JobRef<T> job, JobAction<T> action, JobOptions options) {
    /**
     * Creates and validates this immutable value.
     *
     * @param job     the shared typed reference used by callers
     * @param action  the application action, typically calling an injected service
     * @param options the reusable execution policy
     */
    public JobRegistration {
        Objects.requireNonNull(job, "job");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(options, "options");
    }

    /**
     * Declares an on-demand executable with default policy; no invocation is created.
     *
     * @param <T>    the input contract
     * @param job    the shared typed reference used by callers
     * @param action the application action, typically calling an injected service
     * @return the executable declaration; no work is submitted
     */
    public static <T> JobRegistration<T> of(JobRef<T> job, JobAction<T> action) {
        return new JobRegistration<>(job, action, JobOptions.defaults());
    }

    /**
     * Binds a request class to a stable executable ID and a service method. Expose the returned
     * declaration as a singleton bean. The executable ID is also its default input contract.
     * The method must complete its work before returning. For a method returning a
     * {@link CompletionStage}, use {@link #forAsyncRequest} so the worker observes its outcome.
     *
     * @param <T> the concrete request type
     * @param id the stable job ID
     * @param requestType the request class accepted by the handler
     * @param handler the service operation invoked on a worker
     * @return the reusable declaration with default execution policy
     */
    public static <T extends JobRequest> JobRegistration<T> forRequest(
            String id,
            Class<T> requestType,
            RequestHandler<? super T> handler
    ) {
        Objects.requireNonNull(handler, "handler");
        JobRef<T> job = JobRef.of(id, requestType);
        return of(job, (request, _) -> handler.handle(request));
    }

    /**
     * A service operation that handles one request on a worker.
     *
     * @param <T> the request type accepted by the service
     */
    @FunctionalInterface
    public interface RequestHandler<T extends JobRequest> {
        /**
         * Executes an attempt with the persisted request data.
         *
         * @param request the input for this attempt
         * @throws Exception when the attempt fails
         */
        void handle(T request) throws Exception;
    }

    /**
     * Registers a service method whose returned stage represents the whole attempt. The worker
     * waits interruptibly, ignores the result value and forwards failure to the usual retry policy.
     * Interrupting the wait does not guarantee that the underlying operation stops.
     *
     * @param <T> the concrete request type
     * @param id the stable job ID
     * @param requestType the request class accepted by the handler
     * @param handler the operation supplying the completion of this attempt
     * @return the reusable declaration with default execution policy
     */
    public static <T extends JobRequest> JobRegistration<T> forAsyncRequest(
            String id,
            Class<T> requestType,
            AsyncRequestHandler<? super T> handler
    ) {
        Objects.requireNonNull(handler, "handler");
        return forRequest(id, requestType, request -> {
            CompletionStage<?> stage = Objects.requireNonNull(handler.handle(request), "handler returned a null stage");
            try {
                stage.toCompletableFuture().get();
            } catch (ExecutionException failure) {
                // Let the dispatcher classify the application failure, including fatal errors.
                switch (failure.getCause()) {
                    case Error error -> throw error;
                    case Exception cause -> throw cause;
                    case null, default -> throw failure;
                }
            }
        });
    }

    /**
     * A service operation whose completion stage represents all work for one attempt.
     *
     * @param <T> the request type accepted by the service
     */
    @FunctionalInterface
    public interface AsyncRequestHandler<T extends JobRequest> {
        /**
         * Starts the work for an attempt.
         *
         * @param request the input for this attempt
         * @return the stage that completes when the work finishes
         * @throws Exception if the operation fails before returning a stage
         */
        CompletionStage<?> handle(T request) throws Exception;
    }

    /**
     * Returns a declaration with the supplied complete policy.
     *
     * @param options the reusable execution policy
     * @return a new value with the requested change
     */
    public JobRegistration<T> withOptions(JobOptions options) {
        return new JobRegistration<>(job, action, options);
    }
}
