/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.demo.examples;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ExportRequestTest {
    @Test
    void filtersMayBeOmittedNullOrIncludedInTheExportPayload() {
        var mapper = JsonMapper.builder().build();
        var unfiltered = mapper.readValue(
                """
                        {"table":"invoices","rowCount":10}
                        """, HandlerSignatureExample.ExportRequest.class
        );
        var filtered = mapper.readValue(
                """
                        {"table":"invoices","rowCount":10,"filters":{"region":"south"}}
                        """, HandlerSignatureExample.ExportRequest.class
        );
        var explicitNull = mapper.readValue(
                """
                        {"table":"invoices","rowCount":10,"filters":null}
                        """, HandlerSignatureExample.ExportRequest.class
        );

        assertThat(unfiltered.filters()).isNull();
        assertThat(explicitNull.filters()).isNull();
        assertThat(filtered.filters()).containsEntry("region", "south");
    }
}
