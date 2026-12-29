package br.com.speedyofficer.datalab.files;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.generation.Generator;
import br.com.speedyofficer.datalab.model.Model;

import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.charset.*;
import java.time.LocalDate;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class MassaImporterTest {

    final Catalog catalog = new Catalog();
    final MassaImporter importer = new MassaImporter(catalog);

    String base64(String texto) {
        return Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8));
    }

    MassaImporter.Request file(String nome, String texto) {
        return new MassaImporter.Request(List.of(new MassaImporter.FileInput(nome, base64(texto))), null);
    }

    String decoded(MassaImporter.FileOutput arquivo) {
        return new String(Base64.getDecoder().decode(arquivo.contentBase64()), Charset.forName(arquivo.encoding()));
    }

    Model.Artifact generated(String produto, String canal) {
        var especificacao = new Model.ScenarioSpec(produto, canal, produto.equals("SA") ? "RCF" : "PADRAO",
                List.of("EMISSAO"),
                1589, LocalDate.of(2026, 10, 5), false, Map.of("installments", 3), Map.of(), List.of());
        return new Generator(catalog).generate(especificacao).artifacts().get(0);
    }

    @Test
    void generatedJsonAndSoapAreRecognizedAndSanitizedBeforeReturning() throws Exception {
        for (var artefato : List.of(generated("ACZurich", "JSON"), generated("SA", "XML"))) {
            String original = new String(Base64.getDecoder().decode(artefato.contentBase64()),
                    Charset.forName(artefato.encoding()));
            var requisicao = new MassaImporter.Request(
                    List.of(new MassaImporter.FileInput("Pessoa Original/request.txt", artefato.contentBase64())),
                    null);
            var resultado = importer.load(requisicao);
            assertEquals(1, resultado.files().size());
            var carregado = resultado.files().get(0);
            assertEquals(artefato.format(), carregado.format());
            assertEquals(artefato.encoding(), carregado.encoding());
            assertNotEquals(original, decoded(carregado));
            assertFalse(resultado.report().isEmpty());
            assertFalse(carregado.name().contains("Pessoa Original"));
            String resposta = Catalog.JSON.writeValueAsString(resultado);
            assertFalse(resposta.contains(artefato.contentBase64()));
            assertFalse(resposta.contains("Pessoa Original"));
            if (carregado.format().equals("JSON")) {
                assertNotNull(Catalog.JSON.readTree(decoded(carregado)));
            }
        }
    }

    @Test
    void unknownContentAndUnknownXmlPolicyAreRejectedWithoutEchoingOriginal() {
        for (String texto : List.of("Pessoa Original senha=segredo", "{\"secret\":\"Pessoa Original\"}",
                "<secret>Pessoa Original</secret>")) {
            var erro = assertThrows(IllegalArgumentException.class,
                    () -> importer.load(file("Pessoa Original.txt", texto)));
            assertFalse(erro.getMessage().contains("Pessoa Original"));
            assertFalse(erro.getMessage().contains("segredo"));
        }
    }

    @Test
    void ambiguousJsonRequiresExplicitContractInsteadOfGuessing() {
        var erro = assertThrows(IllegalArgumentException.class,
                () -> importer.load(file("request.json", "{\"NumeroCalculo\":\"1\"}")));
        assertTrue(erro.getMessage().contains("3 contratos"));
        assertTrue(erro.getMessage().contains("Selecione"));
    }

    @Test
    void unknownEncodingIsRejectedInsteadOfNormalizingBytes() {
        byte[] ansi = "{\"NomeSegurado\":\"João Original\"}".getBytes(Charset.forName("windows-1252"));
        var requisicao = new MassaImporter.Request(
                List.of(new MassaImporter.FileInput("request.json", Base64.getEncoder().encodeToString(ansi))), null);
        assertThrows(IllegalArgumentException.class, () -> importer.load(requisicao));
    }

    @Test
    void mixedZipFailsClosedRatherThanReturningRecognizedSubset() throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("valid.xml"));
            zip.write(Base64.getDecoder().decode(generated("SA", "XML").contentBase64()));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("secret.log"));
            zip.write("Pessoa Original segredo".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        var requisicao = new MassaImporter.Request(null, Base64.getEncoder().encodeToString(bytes.toByteArray()));
        var erro = assertThrows(IllegalArgumentException.class, () -> importer.load(requisicao));
        assertFalse(erro.getMessage().contains("Pessoa Original"));
    }

    @Test
    void exclusiveInputAndFileCountAreRequired() {
        assertThrows(IllegalArgumentException.class, () -> importer.load(null));
        assertThrows(IllegalArgumentException.class, () -> importer.load(new MassaImporter.Request(null, null)));
        assertThrows(IllegalArgumentException.class, () -> importer.load(new MassaImporter.Request(List.of(), "ZIP")));
        assertThrows(IllegalArgumentException.class, () -> importer.load(new MassaImporter.Request(List.of(), null)));
    }
}
