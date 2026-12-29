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
        var documento = original.artifacts().stream().filter(artefato -> artefato.format().equals("BATCH"))
                .findFirst().orElseThrow();
        var codificacao = Charset.forName(documento.encoding());
        String texto = new String(Base64.getDecoder().decode(documento.contentBase64()), codificacao);
        var registro = catalog.layout("SA-TProcessamentoTipado1589Apolice").path("registros");
        int quantidadeOrigens = 0, quantidadeResultados = 0;

        for (var registroCatalogo : registro) {
            if (registroCatalogo.path("codigo").asText().equals("CL")) {
                for (var campoCatalogo : registroCatalogo.path("campos")) {
                    if (campoCatalogo.path("nome").asText().equals("dataDeNascimentoDoClienteDDMMAAAA")) {
                        quantidadeOrigens = campoCatalogo.path("inicio").asInt() - 1;
                        quantidadeResultados = campoCatalogo.path("fim").asInt();
                    }
                }
            }
        }
        assertEquals(8, quantidadeResultados - quantidadeOrigens);
        var linhas = new ArrayList<>(texto.lines().toList());

        for (int indice = 0; indice < linhas.size(); indice++) {
            if (linhas.get(indice).startsWith("CL")) {
                String linha = linhas.get(indice);
                linhas.set(indice, linha.substring(0, quantidadeOrigens) + "00000000"
                        + linha.substring(quantidadeResultados));
            }
        }

        String bytes = Base64.getEncoder().encodeToString((String.join("\r\n", linhas) + "\r\n").getBytes(codificacao));
        var opcoes = new LinkedHashMap<String, Object>();
        opcoes.put("__sourceOptions", Map.of());
        opcoes.put("__sourceArtifacts", List.of(Map.of("format", "BATCH", "encoding", documento.encoding(), "layout",
                "SA-TProcessamentoTipado1589Apolice", "direction", "VOLTA", "contentBase64", bytes)));
        var movimento = new MovementSpec("legado", "EMISSAO", "XML", "RCF", null, opcoes, Map.of(), List.of());
        var especificacao = new ScenarioSpec("SA", "XML", "RCF", List.of("EMISSAO"), 1589, LocalDate.of(2026, 10,
                6), false,
                Map.of(), Map.of(), List.of(), List.of(movimento));
        var armazenamento = new BundleStore(root);
        var controladorGeracao = new GenerationController(catalog, armazenamento, mock(ExecutionHistory.class));
        var gerado = controladorGeracao.generate(especificacao);
        assertEquals(bytes, gerado.artifacts().get(0).contentBase64());
        assertFalse(new Validator(catalog).validate(gerado, false).valid());
        assertTrue(Files.exists(armazenamento.directory(gerado.id()).resolve("validation.json")));
    }

    @Test
    void acceptsRawProposalXmlWithoutRequiringSoapEnvelope() {
        var especificacao = new ScenarioSpec("SA", "XML", "RCF", List.of("EMISSAO"), 1589, LocalDate.of(2026, 10, 6), true,
                Map.of(), Map.of(), List.of());
        String bytes = Base64.getEncoder().encodeToString("<xmlEntrada/>".getBytes(StandardCharsets.UTF_8));
        var artefato = new Artifact("proposta.xml", "EMISSAO", "SOAP", "XML", "UTF-8",
                Synthetic.hash(Base64.getDecoder().decode(bytes)), Synthetic.hash(Base64.getDecoder().decode(bytes)),
                bytes, bytes, List.of());
        var pacote = new ScenarioBundle("id", especificacao, Map.of(), List.of(), List.of(artefato), List.of(),
                catalog.hash());
        assertTrue(new Validator(catalog).validate(pacote, false).valid());
    }
}
