package br.com.speedyofficer.datalab.files;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.generation.Generator;

import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static br.com.speedyofficer.datalab.model.Model.*;
import static org.junit.jupiter.api.Assertions.*;

class FileSanitizationTest {

    final Catalog catalog = new Catalog();
    final FileSanitization service = new FileSanitization(catalog);

    Artifact artifact(String product, String channel, String format) {
        var item = new MovementSpec("emit", "EMISSAO", channel, product.equals("SA") ? "RCF" : "PADRAO", null, Map.of(),
                Map.of(), List.of());
        return new Generator(catalog)
                .generate(new ScenarioSpec(product, channel, item.profile(), List.of("EMISSAO"), 1589,
                        LocalDate.of(2026, 10, 7), false, Map.of(), Map.of(), List.of(), List.of(item)))
                .artifacts()
                .stream()
                .filter(a -> a.format().equals(format))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void singleXmlAndJsonPreserveUploadedBasenameWithoutAddingItToReport() {
        for (var a : List.of(artifact("SA", "XML", "XML"), artifact("ACSA", "JSON", "JSON"))) {
            String name = "Minha emissão." + a.format().toLowerCase();
            var request = new FileSanitization.Request("C:\\massas\\" + name, a.contentBase64(), null, null);
            assertEquals(a.format(), service.inspect(request).format());
            var result = service.sanitize(request);
            assertEquals(1, result.files().size());
            assertEquals(name, result.files().get(0).name());
            assertFalse(result.report().isEmpty());
            assertFalse(result.report().toString().contains(name));
            assertFalse(result.warnings().toString().contains(name));
        }
    }

    @Test
    void positionalAliasesRequireSelectionInsideDetectedCandidates() {
        var a = artifact("SA", "XML", "BATCH");
        var request = new FileSanitization.Request("doc.txt", a.contentBase64(), null, null);
        var inspected = service.inspect(request);
        assertEquals("BATCH", inspected.format());
        assertTrue(inspected.candidates().contains("SA-TProcessamentoTipado1589Apolice"));
        assertThrows(IllegalArgumentException.class, () -> service
                .sanitize(new FileSanitization.Request("doc.txt", a.contentBase64(), null, "SA-TProcesso")));
        var result = service.sanitize(
                new FileSanitization.Request("doc.txt", a.contentBase64(), null, "SA-TProcessamentoTipado1589Apolice"));
        assertEquals("SA-TProcessamentoTipado1589Apolice", result.files().get(0).layout());
        assertEquals("doc.txt", result.files().get(0).name());
    }
}
