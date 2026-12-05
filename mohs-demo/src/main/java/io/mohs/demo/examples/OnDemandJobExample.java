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
package io.mohs.demo.examples;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import io.mohs.core.JobRequestScheduler;
import io.mohs.core.definition.OnDemandJob;
import io.mohs.core.event.Enqueued;
import io.mohs.core.job.JobRef;
import io.mohs.core.job.JobRequest;

/**
 * <b>Scenario 3 — a job with no schedule, invoked by the application.</b> This is the background
 * work of a request: the user clicked "send", and the HTTP response must not wait for SMTP.
 *
 * <p>{@code @OnDemandJob} exposes no trigger attributes at all — there is no firing to miss, so no
 * {@code misfire}, and pausing does not affect manual invocation, so no {@code startPaused}. What
 * it does have is the payload, supplied at invocation time.
 *
 * <p>Callers submit a {@link WelcomeEmail}. The starter finds its handler by the declared parameter
 * type and persists the handler's stable job ID. {@link #WELCOME_EMAIL} is also available to
 * callers using the explicit job reference, including batch submissions.
 *
 * <h2>The payload crosses a process boundary</h2>
 *
 * <p>It is serialised to JSON, stored, and deserialised — possibly on another node, possibly after
 * a deploy. So it is data, not an object graph: a record of plain fields and ids, never an entity
 * or anything holding a connection. Treat it as a wire contract, because that is what it is: a
 * payload written before a deploy is read after it.
 *
 * <p>The {@link Enqueued} receipt identifies the accepted execution. Inside a host transaction,
 * the job becomes durable when the application commits that transaction.
 */
@Component
public class OnDemandJobExample {

    /**
     * The job's public signature: its id and the payload it accepts, checked by the compiler.
     */
    public static final JobRef<WelcomeEmail> WELCOME_EMAIL =
            JobRef.of("example-welcome-email", WelcomeEmail.class);

    private static final Logger log = LoggerFactory.getLogger(OnDemandJobExample.class);

    private final JobRequestScheduler jobs;

    /**
     * Creates a {@code OnDemandJobExample} with the supplied values.
     *
     * @param jobs the scheduler for typed requests
     */
    public OnDemandJobExample(JobRequestScheduler jobs) {
        this.jobs = jobs;
    }

    /**
     * A record of plain data — it will be JSON on the way in and on the way out.
     *
     * @param address the destination email address
     * @param locale  the locale used to render the message
     */
    public record WelcomeEmail(String address, String locale) implements JobRequest {
    }

    /**
     * Submits the welcome message for a worker to send after commit.
     *
     * @param address the destination email address
     * @param locale  the locale used to render the message
     * @return the enqueue receipt, subject to commit of any enclosing transaction
     */
    public Enqueued sendWelcome(String address, String locale) {
        return jobs.enqueue(new WelcomeEmail(address, locale));
    }

    /**
     * The handler. It runs on some node of the cluster, on the {@code io} runner, up to twice
     * ({@code retries = 1} beyond the first attempt) — see {@link RetryAndTimeoutExample} for why
     * that default is not zero.
     */
    @OnDemandJob(id = "example-welcome-email", name = "Welcome e-mail", retries = 1, timeout = "PT30S")
    void sendWelcomeEmail(WelcomeEmail email) {
        log.info("sending the welcome e-mail to {} in {}", email.address(), email.locale());
    }
}
