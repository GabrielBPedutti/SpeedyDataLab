package br.com.speedyofficer.datalab.server;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.generation.Generator;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.storage.BundleStore;
import br.com.speedyofficer.datalab.storage.ExecutionHistory;
import br.com.speedyofficer.datalab.validation.Validator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.nio.charset.*;
import java.time.*;
import java.util.*;
import static br.com.speedyofficer.datalab.model.Model.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class ImportedApiTest {

    @TempDir
    Path root;
    final Catalog catalog = new Catalog();

    @Test
    void preservesInvalidSourceAndExportsValidationInsteadOfRejectingRegressionCase() throws Exception {
        var original = new Generator(catalog).generate(new ScenarioSpec("SA", "XML", "RCF", List.of("EMISSAO"), 1589,
                LocalDate.of(2026, 10, 6), false, Map.of(), Map.of(), List.of(),
                List.of(new MovementSpec("original", "EMISSAO", "XML", "RCF", null, Map.of(), Map.of(), List.of()))));
        var doc = original.artifacts().stream().filter(a -> a.format().equals("BATCH")).findFirst().orElseThrow();
        var charset = Charset.forName(doc.encoding());
        String text = new String(Base64.getDecoder().decode(doc.contentBase64()), charset);
        var record = catalog.layout("SA-TProcessamentoTipado1589Apolice").path("registros");
        int from = 0, to = 0;
        for (var r : record) {
            if (r.path("codigo").asText().equals("CL")) {
                for (var f : r.path("campos")) {
                    if (f.path("nome").asText().equals("dataDeNascimentoDoClienteDDMMAAAA")) {
                        from = f.path("inicio").asInt() - 1;
                        to = f.path("fim").asInt();
                    }
                }
            }
        }
        assertEquals(8, to - from);
        var lines = new ArrayList<>(text.lines().toList());
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith("CL")) {
                String line = lines.get(i);
                lines.set(i, line.substring(0, from) + "00000000" + line.substring(to));
            }
        }
        String bytes = Base64.getEncoder().encodeToString((String.join("\r\n", lines) + "\r\n").getBytes(charset));
        var options = new LinkedHashMap<String, Object>();
        options.put("__sourceOptions", Map.of());
        options.put("__sourceArtifacts", List.of(Map.of("format", "BATCH", "encoding", doc.encoding(), "layout",
                "SA-TProcessamentoTipado1589Apolice", "direction", "VOLTA", "contentBase64", bytes)));
        var movement = new MovementSpec("legado", "EMISSAO", "XML", "RCF", null, options, Map.of(), List.of());
        var spec = new ScenarioSpec("SA", "XML", "RCF", List.of("EMISSAO"), 1589, LocalDate.of(2026, 10, 6), false,
                Map.of(), Map.of(), List.of(), List.of(movement));
        var store = new BundleStore(root);
        var api = new GenerationController(catalog, store, mock(ExecutionHistory.class));
        var generated = api.generate(spec);
        assertEquals(bytes, generated.artifacts().get(0).contentBase64());
        assertFalse(new Validator(catalog).validate(generated, false).valid());
        assertTrue(Files.exists(store.directory(generated.id()).resolve("validation.json")));
    }

    @Test
    void acceptsRawProposalXmlWithoutRequiringSoapEnvelope() {
        var spec = new ScenarioSpec("SA", "XML", "RCF", List.of("EMISSAO"), 1589, LocalDate.of(2026, 10, 6), true,
                Map.of(), Map.of(), List.of());
        String bytes = Base64.getEncoder().encodeToString("<xmlEntrada/>".getBytes(StandardCharsets.UTF_8));
        var artifact = new Artifact("proposta.xml", "EMISSAO", "SOAP", "XML", "UTF-8",
                Synthetic.hash(Base64.getDecoder().decode(bytes)), Synthetic.hash(Base64.getDecoder().decode(bytes)),
                bytes, bytes, List.of());
        var bundle = new ScenarioBundle("id", spec, Map.of(), List.of(), List.of(artifact), List.of(), catalog.hash());
        assertTrue(new Validator(catalog).validate(bundle, false).valid());
    }
}
