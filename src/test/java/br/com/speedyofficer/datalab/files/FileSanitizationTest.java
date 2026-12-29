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

    Artifact artifact(String produto, String canal, String formato) {
        var item = new MovementSpec("emit", "EMISSAO", canal, produto.equals("SA") ? "RCF" : "PADRAO", null, Map.of(),
                Map.of(), List.of());
        return new Generator(catalog)
                .generate(new ScenarioSpec(produto, canal, item.profile(), List.of("EMISSAO"), 1589,
                        LocalDate.of(2026, 10, 7), false, Map.of(), Map.of(), List.of(), List.of(item)))
                .artifacts()
                .stream()
                .filter(artefato -> artefato.format().equals(formato))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void singleXmlAndJsonPreserveUploadedBasenameWithoutAddingItToReport() {
        for (var artefato : List.of(artifact("SA", "XML", "XML"), artifact("ACSA", "JSON", "JSON"))) {
            String nome = "Minha emissão." + artefato.format().toLowerCase();
            var requisicao = new FileSanitization.Request("C:\\massas\\" + nome, artefato.contentBase64(), null, null);
            assertEquals(artefato.format(), service.inspect(requisicao).format());
            var resultado = service.sanitize(requisicao);
            assertEquals(1, resultado.files().size());
            assertEquals(nome, resultado.files().get(0).name());
            assertFalse(resultado.report().isEmpty());
            assertFalse(resultado.report().toString().contains(nome));
            assertFalse(resultado.warnings().toString().contains(nome));
        }
    }

    @Test
    void positionalAliasesRequireSelectionInsideDetectedCandidates() {
        var artefato = artifact("SA", "XML", "BATCH");
        var requisicao = new FileSanitization.Request("doc.txt", artefato.contentBase64(), null, null);
        var inspecionado = service.inspect(requisicao);
        assertEquals("BATCH", inspecionado.format());
        assertTrue(inspecionado.candidates().contains("SA-TProcessamentoTipado1589Apolice"));
        assertThrows(IllegalArgumentException.class, () -> service
                .sanitize(new FileSanitization.Request("doc.txt", artefato.contentBase64(), null, "SA-TProcesso")));
        var resultado = service.sanitize(
                new FileSanitization.Request("doc.txt", artefato.contentBase64(), null,
                        "SA-TProcessamentoTipado1589Apolice"));
        assertEquals("SA-TProcessamentoTipado1589Apolice", resultado.files().get(0).layout());
        assertEquals("doc.txt", resultado.files().get(0).name());
    }
}
