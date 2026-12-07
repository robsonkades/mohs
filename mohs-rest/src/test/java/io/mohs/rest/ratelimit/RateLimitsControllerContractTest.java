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
package io.mohs.rest.ratelimit;

import io.mohs.core.Mohs;
import io.mohs.core.RateLimitSnapshot;
import io.mohs.core.resource.RateLimit;
import io.mohs.rest.ApiPaths;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(properties = "mohs.enabled=false")
class RateLimitsControllerContractTest {

    @TestConfiguration
    static class ControllerConfig {

        @Bean
        RateLimitsController rateLimitsController(Mohs mohs) {
            return new RateLimitsController(mohs, Map.of("smtp", "Email delivery"));
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private Mohs mohs;

    @Test
    void listExposesTheSpecAndTheCurrentBucketBalance() throws Exception {
        when(mohs.rateLimits()).thenReturn(List.of(
                new RateLimitSnapshot(new RateLimit("smtp", 100, Duration.ofMinutes(1)), 42)));

        mockMvc.perform(get(ApiPaths.V1 + "/rate-limits"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("smtp"))
                .andExpect(jsonPath("$[0].max").value(100))
                .andExpect(jsonPath("$[0].window").value("PT1M"))
                .andExpect(jsonPath("$[0].available").value(42))
                .andExpect(jsonPath("$[0].description").value("Email delivery"));
    }
}
