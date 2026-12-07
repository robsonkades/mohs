package io.mohs.autoconfigure;

import io.mohs.core.resource.RateLimit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.sql.DataSource;
import java.time.Duration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RateLimitReadOnlyIntegrationTest {

    @Test
    void rejectsRuntimeChangesAndAppliesTheNewCodeDeclarationOnRedeploy() {
        DataSource database = ProgrammaticJobsTest.database();
        var configuration = AutoConfigurations.of(
                WebMvcAutoConfiguration.class,
                JacksonAutoConfiguration.class,
                MohsAutoConfiguration.class,
                MohsRestAutoConfiguration.class
        );
        var runner = new WebApplicationContextRunner()
                .withConfiguration(configuration)
                .withBean(DataSource.class, () -> database)
                .withPropertyValues(
                        "mohs.jdbc.dialect=h2",
                        "mohs.api.enabled=true",
                        "mohs.api.base-path=/ops",
                        "mohs.lifecycle.start-mode=manual"
                );

        var firstDeployment = runner.withBean(RateLimit.class, () -> new RateLimit("smtp", 10, Duration.ofMinutes(1)));
        firstDeployment.run(context -> {
            var mvc = MockMvcBuilders.webAppContextSetup(context).build();
            mvc.perform(get("/ops/rate-limits"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].name").value("smtp"))
                    .andExpect(jsonPath("$[0].max").value(10));

            var adjustment = patch("/ops/rate-limits/smtp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"max": 25, "window": "PT30S"}
                            """);
            mvc.perform(adjustment).andExpect(status().isNotFound());

            mvc.perform(get("/ops/rate-limits"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].name").value("smtp"))
                    .andExpect(jsonPath("$[0].max").value(10))
                    .andExpect(jsonPath("$[0].window").value("PT1M"));
        });

        var nextDeployment = runner.withBean(RateLimit.class, () -> new RateLimit("smtp", 25, Duration.ofSeconds(30)));
        nextDeployment.run(context -> {
            var mvc = MockMvcBuilders.webAppContextSetup(context).build();
            mvc.perform(get("/ops/rate-limits"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].name").value("smtp"))
                    .andExpect(jsonPath("$[0].max").value(25))
                    .andExpect(jsonPath("$[0].window").value("PT30S"));
        });
    }
}
