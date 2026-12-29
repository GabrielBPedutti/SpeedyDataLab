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
        var catalogo = new Catalog();
        String cabecalho = "01" + " ".repeat(109);
        String origem = cabecalho + "\r\n" + "20" + " ".repeat(298) + "\r\n\r\n\r\n";
        byte[] bytes = origem.getBytes(StandardCharsets.UTF_8);
        var auxiliar = new ZipFixture();
        var entrada = auxiliar.tool.inspect(new ZipSanitizer.InspectRequest(auxiliar.zip(Map.of("entrada.txt", bytes))))
                .entries()
                .get(0);
        assertEquals("BATCH", entrada.format());
        assertEquals("santander-emissao-propostas", entrada.layout());
        var resultado = new Sanitizer(catalogo).sanitize(new Sanitizer.Request(List.of(new Sanitizer.Input("BATCH", null,
                entrada.layout(), entrada.encoding(), Base64.getEncoder().encodeToString(bytes))), null));
        assertArrayEquals(bytes, Base64.getDecoder().decode(resultado.files().get(0).contentBase64()));
        assertEquals(2, resultado.report().stream().filter(alteracao ->
                alteracao.reason().equals("BLANK_BATCH_LINE")).count());
    }

    @Test
    void missingRealHeaderFieldsRemainRejected() {
        var catalogo = new Catalog();
        var registros = catalogo.layout("santander-emissao-propostas").path("registros");
        com.fasterxml.jackson.databind.JsonNode cabecalho = null;

        for (var registroCatalogo : registros) {
            if (registroCatalogo.path("codigo").asText().equals("01")) {
                cabecalho = registroCatalogo;
            }
        }
        assertNotNull(cabecalho);
        assertFalse(PositionalVariants.matchesWidth("santander-emissao-propostas", cabecalho, "01" + " ".repeat(107)));
        assertTrue(PositionalVariants.matchesWidth("santander-emissao-propostas", cabecalho, "01" + " ".repeat(108)));
    }
}
