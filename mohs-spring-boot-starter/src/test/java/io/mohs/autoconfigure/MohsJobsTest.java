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
package io.mohs.autoconfigure;

import io.mohs.core.definition.DefinitionSource;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.definition.MohsJob;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.execution.JobContext;
import io.mohs.core.job.JobKey;
import io.mohs.core.schedule.CronSpec;
import io.mohs.core.schedule.IntervalSpec;
import io.mohs.core.schedule.Misfire;
import io.mohs.core.schedule.OnDemandSpec;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MohsJobsTest {

    record Greeting(String name) {
    }

    static class Handlers {
        final List<Object> calls = new ArrayList<>();

        void noArgs() {
            calls.add("noArgs");
        }

        void payloadOnly(Greeting payload) {
            calls.add(payload);
        }

        void contextOnly(JobContext ctx) {
            calls.add(ctx);
        }

        void payloadThenContext(Greeting payload, JobContext ctx) {
            calls.add(payload);
            calls.add(ctx);
        }

        void contextThenPayload(JobContext ctx, Greeting payload) {
            calls.add(ctx);
            calls.add(payload);
        }

        void tooManyArgs(Greeting a, JobContext b, Greeting c) {
        }

        void twoPayloads(Greeting a, Greeting b) {
        }

        void twoContexts(JobContext a, JobContext b) {
        }

        void throwsCheckedFromHandler() throws IOException {
            throw new IOException("boom");
        }

        CompletableFuture<Void> asyncFailure() {
            return CompletableFuture.failedFuture(new IOException("boom"));
        }
    }

    static class AnnotatedFixtures {
        @MohsJob(id = "cron-job", cron = "0 0 2 * * *", zone = "UTC")
        void cronMethod() {
        }

        @MohsJob(id = "every-job", every = "PT30S")
        void everyMethod() {
        }

        @MohsJob(id = "every-after-finish-job", everyAfterFinish = "PT1M")
        void everyAfterFinishMethod() {
        }

        @MohsJob(id = "on-demand-job")
        void onDemandMethod() {
        }

        @MohsJob(id = "conflicting-job", cron = "0 0 2 * * *", zone = "UTC", every = "PT30S")
        void conflictingTriggersMethod() {
        }

        @MohsJob(id = "cron-no-zone-job", cron = "0 0 2 * * *")
        void cronWithoutZoneMethod() {
        }

        @MohsJob(id = "named-job", name = "Friendly Name")
        void namedMethod() {
        }

        @MohsJob(id = "unnamed-job")
        void unnamedMethod() {
        }

        @MohsJob(id = "exclusive-job", maxConcurrentExecutions = 3)
        void exclusiveMethod() {
        }

        @MohsJob(id = "invalid-exclusive-job", maxConcurrentExecutions = -1)
        void invalidExclusiveMethod() {
        }

        @MohsJob(id = "dormant-job", every = "PT30S", startPaused = true)
        void dormantMethod() {
        }
    }

    private static Method method(String name, Class<?>... paramTypes) {
        try {
            return Handlers.class.getDeclaredMethod(name, paramTypes);
        } catch (NoSuchMethodException e) {
            throw new AssertionError(e);
        }
    }

    private static MohsJob annotationOf(String methodName) {
        try {
            return AnnotatedFixtures.class.getDeclaredMethod(methodName).getAnnotation(MohsJob.class);
        } catch (NoSuchMethodException e) {
            throw new AssertionError(e);
        }
    }

    private static JobContext fakeContext() {
        return new JobContext() {
            @Override
            public JobKey jobKey() {
                return JobKey.of("test");
            }

            @Override
            public ExecutionId executionId() {
                return ExecutionId.of("01991337-0000-7000-8000-00000000001c");
            }

            @Override
            public int attempt() {
                return 1;
            }

            @Override
            public Instant scheduledAt() {
                return Instant.EPOCH;
            }

            @Override
            public Instant firedAt() {
                return Instant.EPOCH;
            }

            @Override
            public boolean cancellationRequested() {
                return false;
            }
        };
    }

    // ---- adaptHandler ----

    @Test
    void rejectsAnAsyncResultBeforeItCanBeMistakenForSuccess() {
        assertThatThrownBy(() -> MohsJobs.adaptHandler(new Handlers(), method("asyncFailure")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("asyncFailure").hasMessageContaining("must return void");
    }

    @Test
    void invokesNoArgMethod() throws Exception {
        Handlers bean = new Handlers();
        MohsJobs.AdaptedHandler adapted = MohsJobs.adaptHandler(bean, method("noArgs"));

        adapted.handler().invoke("payload-ignored", fakeContext());

        assertThat(bean.calls).containsExactly("noArgs");
        assertThat(adapted.payloadType()).isNull();
    }

    @Test
    void invokesPayloadOnlyMethod() throws Exception {
        Handlers bean = new Handlers();
        MohsJobs.AdaptedHandler adapted = MohsJobs.adaptHandler(bean, method("payloadOnly", Greeting.class));
        Greeting payload = new Greeting("ana");

        adapted.handler().invoke(payload, fakeContext());

        assertThat(bean.calls).containsExactly(payload);
        assertThat(adapted.payloadType()).isEqualTo(Greeting.class);
    }

    @Test
    void invokesContextOnlyMethod() throws Exception {
        Handlers bean = new Handlers();
        MohsJobs.AdaptedHandler adapted = MohsJobs.adaptHandler(bean, method("contextOnly", JobContext.class));
        JobContext ctx = fakeContext();

        adapted.handler().invoke("payload-ignored", ctx);

        assertThat(bean.calls).containsExactly(ctx);
        assertThat(adapted.payloadType()).isNull();
    }

    @Test
    void invokesPayloadThenContextInDeclaredOrder() throws Exception {
        Handlers bean = new Handlers();
        MohsJobs.AdaptedHandler adapted = MohsJobs.adaptHandler(
                bean,
                method("payloadThenContext", Greeting.class, JobContext.class)
        );
        Greeting payload = new Greeting("ana");
        JobContext ctx = fakeContext();

        adapted.handler().invoke(payload, ctx);

        assertThat(bean.calls).containsExactly(payload, ctx);
        assertThat(adapted.payloadType()).isEqualTo(Greeting.class);
    }

    @Test
    void invokesContextThenPayloadInDeclaredOrder() throws Exception {
        Handlers bean = new Handlers();
        MohsJobs.AdaptedHandler adapted = MohsJobs.adaptHandler(
                bean,
                method("contextThenPayload", JobContext.class, Greeting.class)
        );
        Greeting payload = new Greeting("ana");
        JobContext ctx = fakeContext();

        adapted.handler().invoke(payload, ctx);

        assertThat(bean.calls).containsExactly(ctx, payload);
        assertThat(adapted.payloadType()).isEqualTo(Greeting.class);
    }

    @Test
    void rejectsMoreThanTwoParameters() {
        assertThatThrownBy(() -> MohsJobs.adaptHandler(
                new Handlers(),
                method("tooManyArgs", Greeting.class, JobContext.class, Greeting.class)
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at most 2 parameters");
    }

    @Test
    void rejectsTwoPayloadParameters() {
        assertThatThrownBy(() -> MohsJobs.adaptHandler(
                new Handlers(),
                method("twoPayloads", Greeting.class, Greeting.class)
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("more than one non-JobContext");
    }

    @Test
    void rejectsTwoContextParameters() {
        assertThatThrownBy(() -> MohsJobs.adaptHandler(
                new Handlers(),
                method("twoContexts", JobContext.class, JobContext.class)
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("more than one JobContext");
    }

    @Test
    void unwrapsTheOriginalExceptionFromTheHandler() {
        MohsJobs.AdaptedHandler adapted = MohsJobs.adaptHandler(new Handlers(), method("throwsCheckedFromHandler"));

        assertThatThrownBy(() -> adapted.handler().invoke("x", fakeContext()))
                .isInstanceOf(IOException.class)
                .hasMessage("boom");
    }

    /**
     * Reflection's raw IAE ("argument type mismatch") names neither the method nor the types — the wrapper supplies the context {@code Attempt.error()} will carry.
     */
    @Test
    void wrongTypedPayloadFailsNamingMethodAndTypes() {
        MohsJobs.AdaptedHandler adapted = MohsJobs.adaptHandler(new Handlers(), method("payloadOnly", Greeting.class));

        assertThatThrownBy(() -> adapted.handler().invoke("not-a-greeting", fakeContext()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("payloadOnly")
                .hasMessageContaining(Greeting.class.getName())
                .hasMessageContaining(String.class.getName())
                .hasCauseInstanceOf(IllegalArgumentException.class);
    }

    // ---- ParameterBinding ----

    @Test
    void noArgsBindsNothing() {
        MohsJobs.ParameterBinding binding = MohsJobs.ParameterBinding.of(method("noArgs"));

        assertThat(binding.payloadIndex()).isEqualTo(-1);
        assertThat(binding.contextIndex()).isEqualTo(-1);
        assertThat(binding.argCount()).isZero();
        assertThat(binding.payloadType()).isNull();
    }

    @Test
    void payloadThenContextBindsInDeclarationOrder() {
        MohsJobs.ParameterBinding binding =
                MohsJobs.ParameterBinding.of(method("payloadThenContext", Greeting.class, JobContext.class));

        assertThat(binding.payloadIndex()).isZero();
        assertThat(binding.contextIndex()).isEqualTo(1);
        assertThat(binding.argCount()).isEqualTo(2);
        assertThat(binding.payloadType()).isEqualTo(Greeting.class);
    }

    /**
     * The order is free by {@code @MohsJob}'s contract — the binding follows the declaration, not a convention.
     */
    @Test
    void contextThenPayloadBindsInDeclarationOrder() {
        MohsJobs.ParameterBinding binding =
                MohsJobs.ParameterBinding.of(method("contextThenPayload", JobContext.class, Greeting.class));

        assertThat(binding.payloadIndex()).isEqualTo(1);
        assertThat(binding.contextIndex()).isZero();
        assertThat(binding.argCount()).isEqualTo(2);
        assertThat(binding.payloadType()).isEqualTo(Greeting.class);
    }

    /**
     * One {@code ParameterBinding} is shared by ALL concurrent executions of the same job: a single
     * instance, captured in the lambda, registered once in the {@code HandlerRegistry}. Caching the
     * array would hand one execution's payload to another — per-call confinement is the guarantee,
     * not an implementation detail (JCIP 3.3).
     */
    @Test
    void argumentsAreNotSharedBetweenInvocations() {
        MohsJobs.ParameterBinding binding =
                MohsJobs.ParameterBinding.of(method("payloadThenContext", Greeting.class, JobContext.class));
        JobContext ctx = fakeContext();
        Greeting first = new Greeting("ana");
        Greeting second = new Greeting("bruno");

        Object[] a = binding.arguments(first, ctx);
        Object[] b = binding.arguments(second, ctx);

        assertThat(a).isNotSameAs(b);
        assertThat(a).containsExactly(first, ctx);
        assertThat(b).containsExactly(second, ctx);
    }

    // ---- toDefinition ----

    /**
     * startPaused travels from the annotation into the definition; when absent, the job is born armed (the long-standing default).
     */
    @Test
    void translatesStartPaused() {
        JobDefinition dormant = MohsJobs.toDefinition(JobKey.of("dormant-job"), annotationOf("dormantMethod"));
        JobDefinition armed = MohsJobs.toDefinition(JobKey.of("every-job"), annotationOf("everyMethod"));

        assertThat(dormant.startPaused()).isTrue();
        assertThat(armed.startPaused()).isFalse();
    }

    @Test
    void translatesCronTrigger() {
        JobDefinition definition = MohsJobs.toDefinition(JobKey.of("cron-job"), annotationOf("cronMethod"));

        assertThat(definition.schedule()).isEqualTo(new CronSpec("0 0 2 * * *", ZoneId.of("UTC")));
        assertThat(definition.source()).isEqualTo(DefinitionSource.ANNOTATION);
        assertThat(definition.executableKey()).isEqualTo(definition.key());
    }

    @Test
    void translatesEveryTrigger() {
        JobDefinition definition = MohsJobs.toDefinition(JobKey.of("every-job"), annotationOf("everyMethod"));

        assertThat(definition.schedule()).isEqualTo(new IntervalSpec(Duration.ofSeconds(30), false));
    }

    @Test
    void translatesEveryAfterFinishTrigger() {
        JobDefinition definition = MohsJobs.toDefinition(
                JobKey.of("every-after-finish-job"),
                annotationOf("everyAfterFinishMethod")
        );

        assertThat(definition.schedule()).isEqualTo(new IntervalSpec(Duration.ofMinutes(1), true));
    }

    @Test
    void noTriggerFieldsMeanOnDemand() {
        JobDefinition definition = MohsJobs.toDefinition(JobKey.of("on-demand-job"), annotationOf("onDemandMethod"));

        assertThat(definition.schedule()).isEqualTo(new OnDemandSpec());
    }

    @Test
    void anAnnotationWithoutRetriesIsBornWithRetryBudget() {
        JobDefinition definition = MohsJobs.toDefinition(JobKey.of("on-demand-job"), annotationOf("onDemandMethod"));

        assertThat(definition.retries())
                .as("the declarative path has to be born with the same budget as the builder: without it, reclaiming "
                        + "lost ownership (a dead node, an expired lease) becomes a terminal FAILED and the "
                        + "at-least-once contract stops holding under the defaults")
                .isEqualTo(1);
    }

    @Test
    void rejectsMutuallyExclusiveTriggers() {
        assertThatThrownBy(() -> MohsJobs.toDefinition(
                JobKey.of("conflicting-job"),
                annotationOf("conflictingTriggersMethod")
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("mutually exclusive");
    }

    @Test
    void rejectsCronWithoutZone() {
        assertThatThrownBy(() -> MohsJobs.toDefinition(
                JobKey.of("cron-no-zone-job"),
                annotationOf("cronWithoutZoneMethod")
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("zone");
    }

    @Test
    void blankNameBecomesNull() {
        JobDefinition definition = MohsJobs.toDefinition(JobKey.of("unnamed-job"), annotationOf("unnamedMethod"));

        assertThat(definition.name()).isNull();
    }

    @Test
    void nonBlankNameIsKept() {
        JobDefinition definition = MohsJobs.toDefinition(JobKey.of("named-job"), annotationOf("namedMethod"));

        assertThat(definition.name()).isEqualTo("Friendly Name");
    }

    @Test
    void mapsExplicitConcurrencyCap() {
        JobDefinition definition = MohsJobs.toDefinition(JobKey.of("exclusive-job"), annotationOf("exclusiveMethod"));

        assertThat(definition.maxConcurrentExecutions()).isEqualTo(3);
    }

    /**
     * maxConcurrentExecutions left at the annotation's default (0) — JobDefinition's compact constructor rejects it, and its message already teaches.
     */
    @Test
    void rejectsNegativeConcurrencyCap() {
        assertThatThrownBy(() -> MohsJobs.toDefinition(
                JobKey.of("invalid-exclusive-job"),
                annotationOf("invalidExclusiveMethod")
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxConcurrentExecutions");
    }

    // ---- diff ----

    @Test
    void diffReportsOnlyChangedFields() {
        JobDefinition original = new JobDefinition(
                JobKey.of("job"),
                null,
                JobKey.of("job"),
                new OnDemandSpec(),
                null,
                null,
                null,
                Misfire.IGNORE,
                false,
                0,
                0,
                null,
                null,
                DefinitionSource.ANNOTATION,
                JobKey.of("job").value()
        );
        JobDefinition changed = new JobDefinition(
                JobKey.of("job"),
                null,
                JobKey.of("job"),
                new OnDemandSpec(),
                null,
                null,
                null,
                Misfire.IGNORE,
                false,
                0,
                5,
                null,
                null,
                DefinitionSource.ANNOTATION,
                JobKey.of("job").value()
        );

        String diff = MohsJobs.diff(original, changed);

        assertThat(diff).contains("retries").doesNotContain("misfire:");
    }
}
