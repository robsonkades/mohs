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

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.AbstractResourceResolver;
import org.springframework.web.servlet.resource.HttpResource;
import org.springframework.web.servlet.resource.ResourceResolverChain;

/**
 * Streams build-time gzip variants without a resource cache or runtime compression.
 */
final class PrecompressedAssetResolver extends AbstractResourceResolver {
    private static final Pattern QUALITY = Pattern.compile("(?:0(?:\\.\\d{0,3})?|1(?:\\.0{0,3})?)");

    @Override
    protected Resource resolveResourceInternal(HttpServletRequest request,
            String requestPath,
            List<? extends Resource> locations,
            ResourceResolverChain chain) {
        Resource original = chain.resolveResource(request, requestPath, locations);
        if (original == null || request == null || !(requestPath.endsWith(".js") || requestPath.endsWith(".css"))) {
            return original;
        }
        Map<String, Double> qualities = qualities(request);
        double gzip = qualities.getOrDefault("gzip", qualities.getOrDefault("*", 0d));
        // Unspecified identity remains an acceptable fallback; an explicit preference participates
        // in selection. A wildcard refusal excludes identity unless identity is explicitly allowed.
        Double identity = qualities.get("identity");
        boolean identityAllowed = identity != null ? identity > 0 : qualities.getOrDefault("*", 1d) > 0;
        if (gzip > 0 && (identity == null || gzip >= identity)) {
            // Both paths pass through the same PathResourceResolver confinement checks.
            Resource encoded = chain.resolveResource(request, requestPath + ".gz", locations);
            if (encoded != null) {
                return new GzipResource(original, encoded);
            }
        }
        if (!identityAllowed) {
            throw new ResponseStatusException(HttpStatus.NOT_ACCEPTABLE);
        }
        return original;
    }

    private static Map<String, Double> qualities(HttpServletRequest request) {
        Map<String, Double> values = new HashMap<>();
        var headers = request.getHeaders(HttpHeaders.ACCEPT_ENCODING);
        while (headers.hasMoreElements()) {
            for (String token : headers.nextElement().split(",")) {
                String[] parts = token.trim().toLowerCase(Locale.ROOT).split(";", -1);
                String coding = parts[0].trim();
                if (coding.equals("x-gzip")) {
                    coding = "gzip";
                }
                if (!coding.equals("gzip") && !coding.equals("identity") && !coding.equals("*")) {
                    continue;
                }
                double quality = 1;
                if (parts.length > 1) {
                    String parameter = parts[1].trim();
                    String value = parameter.startsWith("q=") ? parameter.substring(2).trim() : "";
                    quality = parts.length == 2 && QUALITY.matcher(value).matches() ? Double.parseDouble(value) : 0;
                }
                // Conflicting duplicate preferences must not erase an explicit refusal.
                values.merge(coding, quality, Math::min);
            }
        }
        return values;
    }

    @Override
    protected @Nullable String resolveUrlPathInternal(String resourceUrlPath,
            List<? extends Resource> locations,
            ResourceResolverChain chain) {
        return chain.resolveUrlPath(resourceUrlPath, locations);
    }

    /**
     * Keeps the original filename for MIME detection while streaming the selected representation.
     */
    private static final class GzipResource extends AbstractResource implements HttpResource {
        private final Resource original;
        private final Resource encoded;

        private GzipResource(Resource original, Resource encoded) {
            this.original = original;
            this.encoded = encoded;
        }

        @Override
        public InputStream getInputStream() throws IOException {
            return encoded.getInputStream();
        }

        @Override
        public long contentLength() throws IOException {
            return encoded.contentLength();
        }

        @Override
        public long lastModified() throws IOException {
            return encoded.lastModified();
        }

        @Override
        public String getFilename() {
            return original.getFilename();
        }

        @Override
        public String getDescription() {
            return encoded.getDescription();
        }

        @Override
        public HttpHeaders getResponseHeaders() {
            HttpHeaders headers = new HttpHeaders();
            if (original instanceof HttpResource httpResource) {
                headers.addAll(httpResource.getResponseHeaders());
            }
            headers.set(HttpHeaders.CONTENT_ENCODING, "gzip");
            return headers;
        }
    }
}
