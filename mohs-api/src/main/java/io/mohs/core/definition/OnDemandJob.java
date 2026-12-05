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

import io.mohs.core.Mohs;
import io.mohs.core.resource.ExecutionWindow;
import io.mohs.core.resource.MohsRunner;
import io.mohs.core.resource.RateLimit;
import org.springframework.core.annotation.AliasFor;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A {@link MohsJob} stereotype for the <b>on-demand</b> job: no schedule — it runs only when
 * invoked ({@link Mohs#enqueue}, the REST API or the dashboard), with the payload supplied at
 * invocation.
 *
 * <p>It therefore exposes no trigger attributes, no {@code misfire} (there is no firing to miss)
 * and no {@code startPaused} (pausing does not affect manual invocation) — those stay fixed at the
 * meta-annotation's defaults.
 *
 * <p>Meta-annotated with {@code @MohsJob} (Spring's {@code @Service}/{@code @Component} pattern):
 * exact sugar for {@code @MohsJob} without {@code cron}/{@code every}, resolved by the scanner
 * through merged annotations — one translation, no mechanics of its own.
 */
@Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Documented
@Retention(RetentionPolicy.RUNTIME)
@MohsJob(id = "")
public @interface OnDemandJob {

    /**
     * Alias for {@link #id()} — the concise form {@code @OnDemandJob("import-file")}.
     *
     * @return the job ID alias
     */
    @AliasFor(annotation = MohsJob.class, attribute = "id")
    String value() default "";

    /**
     * The stable identity — it becomes the {@code JobKey}; an alias of {@link #value()}. Mandatory (blank fails the boot), upserted at boot.
     *
     * @return the stable job identity
     */
    @AliasFor(annotation = MohsJob.class, attribute = "id")
    String id() default "";

    /**
     * A mutable display label. Defaults to the id when left empty.
     *
     * @return the display label, or empty to use the ID
     */
    @AliasFor(annotation = MohsJob.class, attribute = "name")
    String name() default "";

    /**
     * Business description shown in the dashboard.
     *
     * @return nonblank text up to 2000 characters, or empty when unspecified
     */
    @AliasFor(annotation = MohsJob.class, attribute = "description")
    String description() default "";

    /**
     * Responsible person or team, independent of the worker executing the job.
     *
     * @return nonblank text up to 255 characters, or empty when unspecified
     */
    @AliasFor(annotation = MohsJob.class, attribute = "owner")
    String owner() default "";

    /**
     * The named {@link MohsRunner} this job runs on.
     *
     * @return the runner name, or empty for the default runner
     */
    @AliasFor(annotation = MohsJob.class, attribute = "runner")
    String runner() default "";

    /**
     * The named {@link ExecutionWindow} that excludes firing times.
     *
     * @return the exclusion-window name, or empty for no exclusion
     */
    @AliasFor(annotation = MohsJob.class, attribute = "window")
    String window() default "";

    /**
     * The named {@link RateLimit} bounding this job's firing rate, cluster-wide.
     *
     * @return the rate-limit name, or empty for no rate limit
     */
    @AliasFor(annotation = MohsJob.class, attribute = "rateLimit")
    String rateLimit() default "";


    /**
     * Global admitted grants per job; zero is unlimited, positive values impose the cap.
     *
     * @return maximum simultaneous grants for this job across the cluster, or zero for unlimited
     */
    @AliasFor(annotation = MohsJob.class, attribute = "maxConcurrentExecutions")
    int maxConcurrentExecutions() default 0;

    /**
     * See {@link MohsJob#retries()} — the default permits one additional attempt; it does not guarantee eventual success.
     *
     * @return the number of retry attempts beyond the first
     */
    @AliasFor(annotation = MohsJob.class, attribute = "retries")
    int retries() default 1;

    /**
     * The attempt's timeout (an ISO-8601 duration, e.g. {@code "PT5M"}).
     *
     * @return the ISO-8601 attempt timeout, or empty for no job-specific timeout
     */
    @AliasFor(annotation = MohsJob.class, attribute = "timeout")
    String timeout() default "";

    /**
     * The bean name of a custom retry policy, for cases {@link #retries()} cannot express.
     *
     * @return the retry-policy bean name, or empty for the default policy
     */
    @AliasFor(annotation = MohsJob.class, attribute = "retryPolicy")
    String retryPolicy() default "";
}
