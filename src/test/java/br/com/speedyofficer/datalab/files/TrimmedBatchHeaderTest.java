package br.com.speedyofficer.datalab.files;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.PositionalVariants;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;
import br.com.speedyofficer.datalab.support.ZipFixture;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class TrimmedBatchHeaderTest {

    @Test
    void trimmedFillerAndBlankLinesArePreservedLiterally() throws Exception {
        var catalog = new Catalog();
        String header = "01" + " ".repeat(109);
        String source = header + "\r\n" + "20" + " ".repeat(298) + "\r\n\r\n\r\n";
        byte[] bytes = source.getBytes(StandardCharsets.UTF_8);
        var helper = new ZipFixture();
        var entry = helper.tool.inspect(new ZipSanitizer.InspectRequest(helper.zip(Map.of("entrada.txt", bytes))))
                .entries()
                .get(0);
        assertEquals("BATCH", entry.format());
        assertEquals("santander-emissao-propostas", entry.layout());
        var result = new Sanitizer(catalog).sanitize(new Sanitizer.Request(List.of(new Sanitizer.Input("BATCH", null,
                entry.layout(), entry.encoding(), Base64.getEncoder().encodeToString(bytes))), null));
        assertArrayEquals(bytes, Base64.getDecoder().decode(result.files().get(0).contentBase64()));
        assertEquals(2, result.report().stream().filter(c -> c.reason().equals("BLANK_BATCH_LINE")).count());
    }

    @Test
    void missingRealHeaderFieldsRemainRejected() {
        var catalog = new Catalog();
        var records = catalog.layout("santander-emissao-propostas").path("registros");
        com.fasterxml.jackson.databind.JsonNode header = null;
        for (var r : records) {
            if (r.path("codigo").asText().equals("01")) {
                header = r;
            }
        }
        assertNotNull(header);
        assertFalse(PositionalVariants.matchesWidth("santander-emissao-propostas", header, "01" + " ".repeat(107)));
        assertTrue(PositionalVariants.matchesWidth("santander-emissao-propostas", header, "01" + " ".repeat(108)));
    }
}
