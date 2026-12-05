package io.mohs.autoconfigure;

import javax.sql.DataSource;

import io.mohs.engine.RateLimitStore;
import io.mohs.store.jdbc.JdbcRateLimitStore;
import io.mohs.store.jdbc.delegate.H2JdbcDelegate;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.spy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RateLimitAdjustmentIntegrationTest {

    @Test
    void committedSettingsRemainVisibleWhenThePatchResponseReadTimesOut() {
        DataSource database = ProgrammaticJobsTest.database();
        var store = spy(new JdbcRateLimitStore(database, new H2JdbcDelegate()));
        var configuration = AutoConfigurations.of(
                WebMvcAutoConfiguration.class,
                JacksonAutoConfiguration.class,
                MohsAutoConfiguration.class,
                MohsRestAutoConfiguration.class
        );
        var runner = new WebApplicationContextRunner()
                .withConfiguration(configuration)
                .withBean(DataSource.class, () -> database)
                .withBean("testRateLimitStore", RateLimitStore.class, () -> store, bean -> bean.setPrimary(true))
                .withPropertyValues(
                        "mohs.jdbc.dialect=h2",
                        "mohs.api.enabled=true",
                        "mohs.api.base-path=/ops",
                        "mohs.lifecycle.start-mode=manual",
                        "mohs.rate-limits.smtp.max=10",
                        "mohs.rate-limits.smtp.window=1m"
                );

        runner.run(context -> {
            var mvc = MockMvcBuilders.webAppContextSetup(context).build();
            mvc.perform(get("/ops/rate-limits"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].name").value("smtp"))
                    .andExpect(jsonPath("$[0].max").value(10));

            // Allow the existence check and the real JDBC write. Fail only the response snapshot.
            doCallRealMethod()
                    .doThrow(new QueryTimeoutException("Timed out reading the updated limit"))
                    .when(store).find("smtp");

            var adjustment = patch("/ops/rate-limits/smtp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"max": 25, "window": "PT30S"}
                            """);
            mvc.perform(adjustment)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.detail").value(containsString("check the resource")));

            mvc.perform(get("/ops/rate-limits"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].name").value("smtp"))
                    .andExpect(jsonPath("$[0].max").value(25))
                    .andExpect(jsonPath("$[0].window").value("PT30S"));
        });
    }
}
