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

import io.mohs.core.Mohs;
import io.mohs.core.execution.Execution;
import io.mohs.core.execution.ExecutionId;
import io.mohs.core.execution.ExecutionState;
import io.mohs.core.job.JobKey;
import io.mohs.rest.error.RestExceptionHandler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Exercises the documented host-owned security boundary around the actual auto-configured routes.
 */
class MohsHostSecurityIntegrationTest {

    private static final String CONTEXT = "/host";
    private static final ExecutionId EXECUTION_ID = ExecutionId.of("01991337-0000-7000-8000-00000000001c");

    private final WebApplicationContextRunner host = new WebApplicationContextRunner()
            .withUserConfiguration(HostConfiguration.class)
            .withConfiguration(AutoConfigurations.of(
                    WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class,
                    MohsRestAutoConfiguration.class, MohsUiAutoConfiguration.class
            ));
    private final WebApplicationContextRunner runner = host.withPropertyValues("mohs.api.enabled=true");

    @ParameterizedTest
    @ValueSource(strings = {"", "mohs.api.enabled=false", "mohs.enabled=false"})
    void componentScanningRespectsBothApiGates(String property) {
        var contextRunner = switch (property) {
            case "" -> host;
            case "mohs.enabled=false" -> runner.withPropertyValues(property);
            default -> host.withPropertyValues(property);
        };
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(RestExceptionHandler.class);
            var mapping = context.getBean(RequestMappingHandlerMapping.class);
            assertThat(mapping.getHandlerMethods().values())
                    .noneMatch(handler -> handler.getBeanType().getPackageName().startsWith("io.mohs.rest."));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/mohs/v1", "/operations/jobs"})
    void anonymousRequestsCannotReachTheApiOrAnyDashboardMount(String api) {
        runner.withPropertyValues("mohs.api.base-path=" + api).run(context -> {
            assertThat(context).hasNotFailed();
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
            for (String path : List.of(
                    api + "/jobs", "/mohs-ui", "/mohs-ui/",
                    "/mohs-ui/index.html", "/mohs-ui/jobs", "/mohs-ui/assets/app-test.js",
                    "/mohs-ui/assets/compressible-test.js"
            )) {
                mvc.perform(get(CONTEXT + path).contextPath(CONTEXT).header("Accept-Encoding", "gzip"))
                        .andExpect(status().isForbidden());
            }
            verifyNoInteractions(context.getBean(Mohs.class));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/mohs/v1", "/operations/jobs"})
    void viewersAndOperatorsCanReadProtectedApiAndDashboardWithFrameProtection(String api) {
        runner.withPropertyValues("mohs.api.base-path=" + api).run(context -> {
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
            for (String role : List.of("MOHS_VIEWER", "MOHS_OPERATOR")) {
                for (String path : List.of(
                        api + "/jobs", "/mohs-ui", "/mohs-ui/",
                        "/mohs-ui/index.html", "/mohs-ui/jobs", "/mohs-ui/assets/app-test.js",
                        "/mohs-ui/assets/compressible-test.js"
                )) {
                    mvc.perform(get(CONTEXT + path).contextPath(CONTEXT).with(user("reader").roles(role))
                                    .header("Accept-Encoding", "gzip"))
                            .andExpect(status().isOk())
                            .andExpect(header().string("X-Frame-Options", "DENY"));
                }
            }
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/mohs/v1", "/operations/jobs"})
    void bodylessMutationsRequireBothOperatorAuthorityAndAValidCsrfToken(String api) {
        runner.withPropertyValues("mohs.api.base-path=" + api).run(context -> {
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
            for (String suffix : List.of(
                    "/executions/" + EXECUTION_ID.value() + "/cancel",
                    "/executions/" + EXECUTION_ID.value() + "/retry", "/jobs/email/pause", "/jobs/email/resume"
            )) {
                String path = CONTEXT + api + suffix;
                mvc.perform(post(path).contextPath(CONTEXT).with(user("operator").roles("MOHS_OPERATOR")))
                        .andExpect(status().isForbidden());
                mvc.perform(post(path).contextPath(CONTEXT).with(user("operator").roles("MOHS_OPERATOR"))
                                .with(csrf().asHeader().useInvalidToken()))
                        .andExpect(status().isForbidden());
                mvc.perform(post(path).contextPath(CONTEXT).with(user("viewer").roles("MOHS_VIEWER"))
                                .with(csrf().asHeader()).header("X-Mohs-Actor", "scheduler"))
                        .andExpect(status().isForbidden());
            }
            verifyNoInteractions(context.getBean(Mohs.class));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/mohs/v1", "/operations/jobs"})
    void dashboardBootstrapTokenAuthorizesTheSameSessionMutation(String api) {
        runner.withPropertyValues("mohs.api.base-path=" + api).run(context -> {
            Mohs mohs = context.getBean(Mohs.class);
            Execution cancelled = new Execution(
                    EXECUTION_ID, JobKey.of("email"), ExecutionState.CANCELLED,
                    Instant.parse("2026-08-15T12:00:00Z"), null, Optional.empty(), "submitter"
            );
            when(mohs.cancel(EXECUTION_ID)).thenReturn(Optional.of(cancelled));
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
            var page = mvc.perform(get(CONTEXT + "/mohs-ui/index.html").contextPath(CONTEXT)
                            .with(user("operator").roles("MOHS_OPERATOR")).header("Accept-Encoding", "gzip"))
                    .andExpect(status().isOk())
                    .andExpect(header().doesNotExist("Content-Encoding"))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andReturn();
            var bootstrap = Pattern.compile("<script type=\"application/json\" id=\"mohs-config\">(.*?)</script>")
                    .matcher(page.getResponse().getContentAsString());
            assertThat(bootstrap.find()).isTrue();
            var config = JsonMapper.builder().build().readTree(bootstrap.group(1));
            String token = config.get("csrfToken").asString();
            String headerName = config.get("csrfHeaderName").asString();
            assertThat(token).isNotBlank();
            assertThat(config.get("apiBase").asString()).isEqualTo(CONTEXT + api);
            MockHttpSession session = (MockHttpSession) page.getRequest().getSession(false);
            assertThat(session).isNotNull();
            // The bootstrap token is tied to the page's session, not a bearer credential of its own.
            mvc.perform(post(CONTEXT + api + "/executions/" + EXECUTION_ID.value() + "/cancel")
                            .contextPath(CONTEXT).with(user("operator").roles("MOHS_OPERATOR"))
                            .header(headerName, token))
                    .andExpect(status().isForbidden());
            mvc.perform(post(CONTEXT + api + "/executions/" + EXECUTION_ID.value() + "/cancel")
                            .contextPath(CONTEXT).session(session).with(user("operator").roles("MOHS_OPERATOR"))
                            .header(headerName, token))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.state").value("CANCELLED"));
            verify(mohs).cancel(EXECUTION_ID);
        });
    }

    @Configuration(proxyBeanMethods = false)
    @ComponentScan(basePackages = "io.mohs.rest", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter({RestController.class, RestControllerAdvice.class}))
    @EnableWebSecurity
    @EnableConfigurationProperties(MohsProperties.class)
    static class HostConfiguration {
        @Bean
        Mohs mohs() {
            Mohs mohs = mock(Mohs.class);
            when(mohs.jobs()).thenReturn(List.of());
            return mohs;
        }

        @Bean
        Clock mohsClock() {
            return Clock.systemUTC();
        }

        @Bean
        SecurityFilterChain mohsOperations(HttpSecurity http, MohsProperties properties) throws Exception {
            String api = properties.api().basePath();
            return http.securityMatcher(api, api + "/**", "/mohs-ui", "/mohs-ui/**")
                    .authorizeHttpRequests(auth -> auth
                            .requestMatchers(HttpMethod.GET, api, api + "/**", "/mohs-ui", "/mohs-ui/**")
                            .hasAnyRole("MOHS_VIEWER", "MOHS_OPERATOR")
                            .anyRequest().hasRole("MOHS_OPERATOR"))
                    .headers(headers -> headers.frameOptions(frame -> frame.deny()))
                    .build();
        }
    }
}
