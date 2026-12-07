package io.mohs.autoconfigure;

import com.jayway.jsonpath.JsonPath;
import io.mohs.core.Mohs;
import io.mohs.core.definition.OnDemandJob;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.sql.DataSource;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RespondingNodeIntegrationTest {
    @Configuration(proxyBeanMethods = false)
    static class Worker {
        private final boolean fail;

        Worker(@Value("${test.fail}") boolean fail) {
            this.fail = fail;
        }

        @OnDemandJob(id = "node-probe", retries = 0)
        void execute() {
            if (fail) {
                throw new IllegalStateException("first node failure");
            }
        }
    }

    @Test
    void retryOnAnotherNodePreservesExecutionIdentityAndAttributesTheNewAttempt() {
        DataSource database = ProgrammaticJobsTest.database();
        var worker = new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class,
                        MohsAutoConfiguration.class, MohsRestAutoConfiguration.class
                ))
                .withUserConfiguration(Worker.class).withBean(DataSource.class, () -> database)
                .withPropertyValues(
                        "mohs.jdbc.dialect=h2", "mohs.api.enabled=true", "mohs.api.base-path=/ops",
                        "mohs.lifecycle.start-mode=manual", "mohs.runners.io.description=Local IO",
                        "mohs.engine.poll-interval=20ms", "mohs.engine.max-poll-interval=100ms"
                );
        var execution = new AtomicReference<String>();
        var firstNode = new AtomicReference<String>();
        worker.withPropertyValues("test.fail=true").run(context -> {
            var mohs = context.getBean(Mohs.class);
            mohs.lifecycle().start();
            var mvc = MockMvcBuilders.webAppContextSetup(context).build();
            firstNode.set(mohs.nodeCapacity().nodeId());
            mvc.perform(get("/ops/runners/capacity")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.nodeId").value(firstNode.get()))
                    .andExpect(jsonPath("$.runners[?(@.name == 'io')].description").value(Matchers.contains(
                            "Local IO")));
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    mvc.perform(get("/ops/cluster/capacity")).andExpect(status().isOk())
                            .andExpect(jsonPath("$[0].nodeId").value(firstNode.get()))
                            .andExpect(jsonPath("$[0].capacity.dispatchLimit").value(64))
                            .andExpect(jsonPath("$[0].capacity.runners[?(@.name == 'io')].description")
                                    .value(Matchers.contains("Local IO"))));
            String body = mvc.perform(post("/ops/jobs/node-probe/schedule").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"payload\":{}}")).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
            execution.set(JsonPath.read(body, "$.executionId"));
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    mvc.perform(get("/ops/executions/" + execution.get())).andExpect(jsonPath("$.state").value("FAILED"))
                            .andExpect(jsonPath("$.context.startedNodeId").value(firstNode.get()))
                            .andExpect(jsonPath("$.lastAttempt.number").value(1)));
        });
        worker.withPropertyValues("test.fail=false").run(context -> {
            var mohs = context.getBean(Mohs.class);
            mohs.lifecycle().start();
            String second = mohs.nodeCapacity().nodeId();
            assertThat(second).isNotBlank().isNotEqualTo(firstNode.get());
            var mvc = MockMvcBuilders.webAppContextSetup(context).build();
            String path = "/ops/executions/" + execution.get();
            mvc.perform(post(path + "/retry")).andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.executionId").value(execution.get()));
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    mvc.perform(get(path)).andExpect(jsonPath("$.state").value("SUCCEEDED"))
                            .andExpect(jsonPath("$.context.startedRunner").value("io"))
                            .andExpect(jsonPath("$.context.startedNodeId").value(second))
                            .andExpect(jsonPath("$.lastAttempt.number").value(2)));
        });
    }
}
