package io.mohs.autoconfigure;

import io.mohs.core.Mohs;
import io.mohs.core.NoInput;
import io.mohs.core.definition.JobOptions;
import io.mohs.core.definition.JobRegistration;
import io.mohs.core.definition.MohsJob;
import io.mohs.core.definition.OnDemandJob;
import io.mohs.core.definition.RecurringJob;
import io.mohs.core.execution.ExecutionState;
import io.mohs.core.job.JobKey;
import io.mohs.core.job.JobRef;
import io.mohs.core.schedule.IntervalSpec;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.sql.DataSource;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real declaration, JDBC, REST and worker paths; no mocked Mohs facade.
 */
class JobMetadataIntegrationTest {
    private static final JobRef<NoInput> JOB = JobRef.of("metadata-handler", NoInput.class);
    private static final AtomicInteger CALLS = new AtomicInteger();

    @Configuration(proxyBeanMethods = false)
    static class Jobs {
        @Bean
        JobRegistration<NoInput> registration() {
            return JobRegistration.of(JOB, (_, _) -> CALLS.incrementAndGet()).withOptions(JobOptions.defaults()
                    .withDescription("Conciliação de pagamentos").withOwner("Operações"));
        }

        @MohsJob(id = "general", description = "Geral", owner = "Plataforma")
        void general() {
        }

        @OnDemandJob(id = "on-demand", description = "Sob demanda", owner = "Financeiro")
        void onDemand() {
        }

        @RecurringJob(id = "recurring", every = "PT1H", description = "Recorrente", owner = "Comércio")
        void recurring() {
        }

        @OnDemandJob("legacy")
        void legacy() {
        }
    }

    @Test
    void metadataReachesRestAndSurvivesRestartAndManualExecutionOfPausedJob() {
        DataSource database = ProgrammaticJobsTest.database();
        var runner = new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class,
                        MohsAutoConfiguration.class, MohsRestAutoConfiguration.class
                ))
                .withUserConfiguration(Jobs.class).withBean(DataSource.class, () -> database)
                .withPropertyValues(
                        "mohs.jdbc.dialect=h2", "mohs.lifecycle.start-mode=manual",
                        "mohs.api.enabled=true", "mohs.api.base-path=/ops/scheduler",
                        "mohs.engine.poll-interval=20ms", "mohs.engine.max-poll-interval=100ms"
                );
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            var mohs = context.getBean(Mohs.class);
            for (String key : new String[]{"metadata-handler", "general", "on-demand", "recurring"}) {
                assertThat(mohs.findJob(JobKey.of(key)).orElseThrow().definition().owner()).isNotBlank();
            }
            assertThat(mohs.findJob(JobKey.of("legacy")).orElseThrow().definition().description()).isNull();
            mohs.scheduleRecurring("named", JOB, NoInput.INSTANCE, new IntervalSpec(Duration.ofDays(1), false));
            assertThat(mohs.findJob(JobKey.of("named")).orElseThrow().definition().owner()).isEqualTo("Operações");
            var mvc = MockMvcBuilders.webAppContextSetup(context).build();
            mvc.perform(get("/ops/scheduler/jobs/metadata-handler")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.description").value("Conciliação de pagamentos"))
                    .andExpect(jsonPath("$.owner").value("Operações"))
                    .andExpect(jsonPath("$.lastExecution").doesNotExist());
            mvc.perform(get("/ops/scheduler/jobs")).andExpect(status().isOk())
                    .andExpect(jsonPath("$[?(@.jobKey == 'metadata-handler')].owner").value("Operações"));
            mvc.perform(post("/ops/scheduler/jobs/metadata-handler/pause")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.paused").value(true))
                    .andExpect(jsonPath("$.owner").value("Operações"));
            int previous = CALLS.get();
            var receipt = mohs.enqueue(JOB, NoInput.INSTANCE);
            mohs.lifecycle().start();
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                assertThat(mohs.findExecution(receipt.executionId()).orElseThrow().state()).isEqualTo(ExecutionState.SUCCEEDED);
                assertThat(CALLS.get()).isEqualTo(previous + 1);
            });
            mvc.perform(get("/ops/scheduler/jobs/metadata-handler")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.lastExecution.executionId").value(receipt.executionId().value()))
                    .andExpect(jsonPath("$.lastExecution.attemptNumber").value(1))
                    .andExpect(jsonPath("$.lastExecution.startedAt").isString());
            mvc.perform(get("/ops/scheduler/jobs")).andExpect(status().isOk())
                    .andExpect(jsonPath("$[?(@.jobKey == 'metadata-handler')].lastExecution.executionId").value(receipt.executionId().value()));
            mvc.perform(get("/ops/scheduler/executions/" + receipt.executionId().value())).andExpect(status().isOk())
                    .andExpect(jsonPath("$.lastStartedAttempt.number").value(1))
                    .andExpect(jsonPath("$.lastStartedAttempt.startedAt").isString());
            mvc.perform(get("/ops/scheduler/executions")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].lastStartedAttempt.number").value(1));
        });
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            var job = context.getBean(Mohs.class).findJob(JOB.key()).orElseThrow();
            assertThat(job.paused()).isTrue();
            assertThat(job.definition().description()).isEqualTo("Conciliação de pagamentos");
            assertThat(job.definition().owner()).isEqualTo("Operações");
            assertThat(job.lastExecution()).isNotNull();
        });
    }
}
