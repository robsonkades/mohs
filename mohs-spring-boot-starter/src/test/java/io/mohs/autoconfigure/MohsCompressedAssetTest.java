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

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MohsCompressedAssetTest {
    private static final String ASSET = "/mohs-ui/assets/compressible-test.js";
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withUserConfiguration(MohsUiAutoConfigurationTest.PropertiesConfiguration.class)
            .withConfiguration(AutoConfigurations.of(WebMvcAutoConfiguration.class, MohsUiAutoConfiguration.class));

    static Stream<Arguments> encodings() {
        return Stream.of(
                Arguments.of(null, false, 200), Arguments.of("", false, 200),
                Arguments.of("identity", false, 200), Arguments.of("br", false, 200),
                Arguments.of("gzip", true, 200), Arguments.of("GZip", true, 200),
                Arguments.of("x-gzip", true, 200), Arguments.of("*", true, 200),
                Arguments.of("gzip;q=0", false, 200), Arguments.of("gzip;q=0.000", false, 200),
                Arguments.of("gzip;q=0, *;q=1", false, 200),
                Arguments.of("br, gzip;q=0.5", true, 200),
                Arguments.of("identity;q=1, gzip;q=0.5", false, 200),
                Arguments.of("identity;q=0.1, gzip;q=0.5", true, 200),
                Arguments.of("*;q=0, identity;q=1", false, 200),
                Arguments.of("gzip;q=0, identity;q=0", false, 406),
                Arguments.of("*;q=0", false, 406),
                Arguments.of("gzip;q=bogus", false, 200), Arguments.of("gzip;q=2", false, 200)
        );
    }

    @ParameterizedTest
    @MethodSource("encodings")
    void negotiatesWithoutChangingTheDecodedAsset(String acceptEncoding, boolean gzip, int expectedStatus) {
        runner.run(context -> {
            var mvc = MockMvcBuilders.webAppContextSetup(context).build();
            var request = get(ASSET);
            if (acceptEncoding != null) {
                request.header("Accept-Encoding", acceptEncoding);
            }
            var response = mvc.perform(request).andExpect(status().is(expectedStatus))
                    .andExpect(header().string("Vary", containsString("Accept-Encoding"))).andReturn().getResponse();
            if (expectedStatus != 200) {
                return;
            }
            assertThat(response.getContentType()).contains("javascript");
            assertThat(response.getHeader("Cache-Control")).contains("max-age=31536000", "immutable").doesNotContain(
                    "public");
            byte[] bytes = response.getContentAsByteArray();
            assertThat(response.getContentLength()).isEqualTo(bytes.length);
            assertThat(response.getHeader("Content-Encoding")).isEqualTo(gzip ? "gzip" : null);
            if (gzip) {
                try (var input = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
                    bytes = input.readAllBytes();
                }
            }
            assertThat(bytes).isEqualTo(new ClassPathResource("mohs-ui-webapp/assets/compressible-test.js").getContentAsByteArray());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/host"})
    void supportsHeadRangesAndConditionalCachingUnderEitherContext(String mount) {
        runner.run(context -> {
            var mvc = MockMvcBuilders.webAppContextSetup(context).build();
            byte[] encoded = new ClassPathResource("mohs-ui-webapp/assets/compressible-test.js.gz").getContentAsByteArray();
            mvc.perform(head(mount + ASSET).contextPath(mount).header("Accept-Encoding", "gzip"))
                    .andExpect(status().isOk()).andExpect(header().string("Content-Encoding", "gzip"))
                    .andExpect(header().longValue(
                            "Content-Length",
                            encoded.length
                    )).andExpect(content().bytes(new byte[0]));
            mvc.perform(get(mount + ASSET).contextPath(mount).header("Accept-Encoding", "gzip").header(
                            "Range",
                            "bytes=0-9"
                    ))
                    .andExpect(status().isPartialContent()).andExpect(header().string("Content-Encoding", "gzip"))
                    .andExpect(content().bytes(Arrays.copyOf(encoded, 10)));
            for (String encoding : new String[]{"gzip", "identity"}) {
                var response = mvc.perform(get(mount + ASSET).contextPath(mount).header("Accept-Encoding", encoding))
                        .andExpect(status().isOk()).andReturn().getResponse();
                String lastModified = response.getHeader("Last-Modified");
                assertThat(lastModified).isNotBlank();
                mvc.perform(get(mount + ASSET).contextPath(mount).header("Accept-Encoding", encoding)
                                .header("If-Modified-Since", lastModified))
                        .andExpect(status().isNotModified())
                        .andExpect(header().string("Vary", containsString("Accept-Encoding")));
            }
        });
    }

    @Test
    void multipleHeaderLinesAndExistingVaryArePreserved() {
        runner.run(context -> {
            var mvc = MockMvcBuilders.webAppContextSetup(context).addFilter((request, response, chain) -> {
                ((HttpServletResponse) response).addHeader("Vary", "Origin");
                chain.doFilter(request, response);
            }).build();
            var response = mvc.perform(get(ASSET).header("Accept-Encoding", "br", "gzip;q=0.8"))
                    .andExpect(status().isOk()).andExpect(header().string(
                            "Content-Encoding",
                            "gzip"
                    )).andReturn().getResponse();
            assertThat(String.join(",", response.getHeaders("Vary"))).contains("Origin", "Accept-Encoding");
        });
    }

    @Test
    void identityFallbackAndMissingResourcesDoNotBecomeCompressedHtml() {
        runner.withPropertyValues("mohs.api.enabled=true", "mohs.api.base-path=/operations/jobs").run(context -> {
            var mvc = MockMvcBuilders.webAppContextSetup(context).build();
            mvc.perform(get("/mohs-ui/assets/app-test.js").header("Accept-Encoding", "gzip"))
                    .andExpect(status().isOk()).andExpect(header().doesNotExist("Content-Encoding"));
            mvc.perform(get("/mohs-ui/assets/app-test.js").header("Accept-Encoding", "gzip, identity;q=0"))
                    .andExpect(status().isNotAcceptable());
            for (String path : new String[]{"app-gone.js", "../index.html"}) {
                mvc.perform(get("/mohs-ui/assets/" + path).header("Accept-Encoding", "gzip"))
                        .andExpect(status().isNotFound());
            }
            mvc.perform(get("/host/mohs-ui/jobs/welcome.email").contextPath("/host").header("Accept-Encoding", "gzip"))
                    .andExpect(status().isOk()).andExpect(header().doesNotExist("Content-Encoding"))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(content().string(containsString("\"apiBase\":\"/host/operations/jobs\"")));
        });
    }
}
