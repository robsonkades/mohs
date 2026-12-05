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
package io.mohs.rest.error;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.databind.exc.ValueInstantiationException;
import io.mohs.core.ExecutionBrowseChangedException;
import io.mohs.core.job.JobKey;
import io.mohs.rest.ExplicitRestRegistration;

/**
 * Translates the REST domain exceptions into {@link ProblemDetail} (RFC 7807,
 * {@code application/problem+json}) — "errors whose {@code detail} teaches you how to fix them".
 *
 * <p>It extends {@link ResponseEntityExceptionHandler} to inherit the translation of framework
 * errors (malformed JSON, a missing parameter) for free through
 * {@code spring.mvc.problemdetails}, leaving only the domain exceptions below to handle. Stateless,
 * with no constructor dependency.
 *
 * <p>{@code type} stays at RFC 7807's default ({@code about:blank}) — the {@code mohs.io} domain has
 * no confirmed registry yet, so no URI of our own is invented here.
 */
/*
 * Scoped to the package of Mohs's controllers, and NEVER global: a @RestControllerAdvice without
 * basePackages applies to every controller in the context, so turning on mohs.api.enabled would
 * start deciding the error handling of the HOST APPLICATION — one of its @ResponseStatus(NOT_FOUND)
 * would become a 500 because of the @ExceptionHandler(Exception.class) here, without a line of the
 * app changing.
 *
 * HIGHEST_PRECEDENCE because, on Mohs's endpoints, the house advice has to beat a generic advice
 * from the host; without it, the tie between two ResponseEntityExceptionHandlers at
 * LOWEST_PRECEDENCE falls to bean registration order. The same care MohsUiAutoConfiguration already
 * takes with static resources, applied to the exception axis.
 */
@Conditional(ExplicitRestRegistration.class)
@RestControllerAdvice(basePackages = "io.mohs.rest")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RestExceptionHandler extends ResponseEntityExceptionHandler {

    /**
     * Creates the REST exception translator.
     */
    public RestExceptionHandler() {
    }

    private static final Logger log = LoggerFactory.getLogger(RestExceptionHandler.class);
    private static final int MAX_CAUSE_DEPTH = 64;

    /**
     * Translates this exception into an HTTP problem response.
     *
     * @param ex the exception being translated
     * @return the HTTP problem describing this failure
     */
    @ExceptionHandler(RateLimitNotFoundException.class)
    public ProblemDetail handleRateLimitNotFound(RateLimitNotFoundException ex) {
        return problem(
                HttpStatus.NOT_FOUND, "Rate limit not found",
                "Declare the rate limit with mohs.rate-limits.<name>.max/.window (or a @Bean RateLimit) "
                        + "and restart; PATCH only adjusts what boot declared"
        );
    }

    /**
     * Translates this exception into an HTTP problem response.
     *
     * @param ex the exception being translated
     * @return the HTTP problem describing this failure
     */
    @ExceptionHandler(JobNotFoundException.class)
    public ProblemDetail handleJobNotFound(JobNotFoundException ex) {
        ProblemDetail problem = problem(HttpStatus.NOT_FOUND, "Job not found", "The requested job was not found");
        if (!ex.nearbyJobKeys().isEmpty()) {
            problem.setProperty("nearbyJobKeys", ex.nearbyJobKeys().stream().map(JobKey::value).toList());
        }
        return problem;
    }

    /**
     * Translates this exception into an HTTP problem response.
     *
     * @param ex the exception being translated
     * @return the HTTP problem describing this failure
     */
    @ExceptionHandler(BatchNotFoundException.class)
    public ProblemDetail handleBatchNotFound(BatchNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "Batch not found", "The requested batch was not found");
    }

    /**
     * Translates this exception into an HTTP problem response.
     *
     * @param ex the exception being translated
     * @return the HTTP problem describing this failure
     */
    @ExceptionHandler(ExecutionNotFoundException.class)
    public ProblemDetail handleExecutionNotFound(ExecutionNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "Execution not found", "The requested execution was not found");
    }

    /**
     * Translates this exception into an HTTP problem response.
     *
     * @param ex the exception being translated
     * @return the HTTP problem describing this failure
     */
    @ExceptionHandler(ExecutionNotRetryableException.class)
    public ProblemDetail handleExecutionNotRetryable(ExecutionNotRetryableException ex) {
        return problem(HttpStatus.CONFLICT, "Execution not retryable", ex.getMessage());
    }

    /**
     * Continuations must be refreshed after retention, a membership/state change or expiry.
     *
     * @param ex the exception being translated
     * @return HTTP 409 problem indicating that the search must be restarted
     */
    @ExceptionHandler(ExecutionBrowseChangedException.class)
    public ProblemDetail handleExecutionBrowseChanged(ExecutionBrowseChangedException ex) {
        return problem(HttpStatus.CONFLICT, "Execution list changed", ex.getMessage());
    }

    /**
     * Translates this exception into an HTTP problem response.
     *
     * @param ex the exception being translated
     * @return the HTTP problem describing this failure
     */
    @ExceptionHandler(InvalidActorException.class)
    public ProblemDetail handleInvalidActor(InvalidActorException ex) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid actor", ex.getMessage());
    }

    /**
     * Translates this exception into an HTTP problem response.
     *
     * @param ex the exception being translated
     * @return the HTTP problem describing this failure
     */
    @ExceptionHandler(PayloadValidationException.class)
    public ProblemDetail handlePayloadValidation(PayloadValidationException ex) {
        ProblemDetail problem = problem(HttpStatus.UNPROCESSABLE_CONTENT, "Request validation failed", ex.getMessage());
        problem.setProperty("field", ex.field());
        return problem;
    }

    /**
     * The base {@code ResponseEntityExceptionHandler.handleHttpMessageNotReadable} replaces the
     * original message with a fixed {@code detail} ("Failed to read request"), losing the
     * well-written validation the request records (e.g.
     * {@link io.mohs.rest.ratelimit.RateLimitPatchRequest}) already perform in their compact
     * constructors, thrown during Jackson's deserialisation.
     *
     * <p>When Jackson identifies a Mohs request constructor whose cause is an
     * {@link IllegalArgumentException}, it returns a 422 with the validation message — the same shape as
     * {@link #handlePayloadValidation}, without a structured {@code field} because that exception
     * does not carry one (the message already names the field by convention, e.g. "max must be at
     * least 1"). Malformed JSON and conversion failures outside those constructors retain Spring's
     * default response rather than exposing an arbitrary exception message.
     */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        IllegalArgumentException validation = validationCause(ex);
        if (validation == null) {
            return super.handleHttpMessageNotReadable(ex, headers, status, request);
        }
        ProblemDetail problem = problem(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "Request validation failed",
                validation.getMessage()
        );
        return new ResponseEntity<>(problem, HttpStatus.UNPROCESSABLE_CONTENT);
    }

    /**
     * Only our own request constructors produce public validation text. The bound also terminates
     * cyclic cause chains; an unrecognised or deeper chain keeps the generic response.
     */
    private static @Nullable IllegalArgumentException validationCause(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < MAX_CAUSE_DEPTH; depth++, cause = cause.getCause()) {
            if (cause instanceof ValueInstantiationException instantiation
                    && instantiation.getType().getRawClass().getPackageName().startsWith("io.mohs.rest.")
                    && instantiation.getCause() instanceof IllegalArgumentException validation) {
                return validation;
            }
        }
        return null;
    }

    /**
     * A transient database failure may occur during a write or the read that builds its response.
     * The latter can fail after commit, so this boundary cannot promise rollback or safe replay.
     *
     * @param ex the exception being translated
     * @return the HTTP problem describing this failure
     */
    @ExceptionHandler({QueryTimeoutException.class, PessimisticLockingFailureException.class})
    public ProblemDetail handleContention(TransientDataAccessException ex) {
        log.warn("database request timed out or encountered contention; operation outcome may be unknown", ex);
        return problem(
                HttpStatus.SERVICE_UNAVAILABLE, "Resource busy",
                "The database is temporarily busy. A requested change may already have applied; check the resource"
                        + " before retrying, and reuse the same Idempotency-Key for a submission"
        );
    }

    /**
     * Every v1 route is implemented today, so this handler is a net rather than a route: an honest
     * 501 for an operation that declares itself unimplemented, instead of letting the
     * {@code UnsupportedOperationException} become a 500 "unexpected error" with a stack trace in
     * the log. It stays because the alternative on the day a contract route lands ahead of its
     * implementation is the worst of the two answers.
     *
     * @param ex the exception being translated
     * @return the HTTP problem describing this failure
     */
    @ExceptionHandler(UnsupportedOperationException.class)
    public ProblemDetail handleNotImplemented(UnsupportedOperationException ex) {
        return problem(
                HttpStatus.NOT_IMPLEMENTED, "Not implemented",
                "This operation is part of the v1 contract but is not implemented yet"
        );
    }

    /**
     * A safety net for any unforeseen exception (an infrastructure failure, a bug) — without it,
     * that would fall through to Boot's default {@code /error}, whose body is structurally different
     * from RFC 7807. The real cause goes only to the server's log — never {@code ex.getMessage()} in
     * the body, so as not to leak internal detail to an untrusted caller.
     *
     * @param ex the exception being translated
     * @return the HTTP problem describing this failure
     */
    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("unhandled exception reaching the REST layer", ex);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
    }

    /**
     * The shape the 4xx/5xx translations above share: a status, a title naming the problem and a detail that teaches — {@link #handleUnexpected} alone keeps the status's reason phrase as its title, on purpose.
     */
    private static ProblemDetail problem(HttpStatus status, String title, @Nullable String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        return problem;
    }
}
