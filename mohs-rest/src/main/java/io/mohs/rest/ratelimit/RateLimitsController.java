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
import io.mohs.rest.ApiPaths;
import io.mohs.rest.ExplicitRestRegistration;
import org.springframework.context.annotation.Conditional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Reads cluster-wide throughput limits and token balances.
 */
@Conditional(ExplicitRestRegistration.class)
@RestController
@RequestMapping("${mohs.api.base-path:" + ApiPaths.V1 + "}/rate-limits")
public class RateLimitsController {

    private final Mohs mohs;
    private final Map<String, String> descriptions;

    /**
     * Exposes rate-limit readings with descriptions from configuration.
     *
     * @param mohs          the scheduling and operations facade
     * @param descriptions  configured descriptions indexed by resource name
     */
    public RateLimitsController(Mohs mohs, Map<String, String> descriptions) {
        this.descriptions = Map.copyOf(descriptions);
        this.mohs = Objects.requireNonNull(mohs, "mohs");
    }

    /**
     * Lists the declared rate limits and current balances.
     *
     * @return the rate-limit specifications and current balances
     */
    @GetMapping
    public List<RateLimitResponse> list() {
        return mohs.rateLimits().stream().map(snapshot -> RateLimitResponse.from(
                snapshot,
                descriptions.get(snapshot.rateLimit().name())
        )).toList();
    }

}
