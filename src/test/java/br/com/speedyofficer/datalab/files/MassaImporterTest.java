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

    String base64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    MassaImporter.Request file(String name, String text) {
        return new MassaImporter.Request(List.of(new MassaImporter.FileInput(name, base64(text))), null);
    }

    String decoded(MassaImporter.FileOutput file) {
        return new String(Base64.getDecoder().decode(file.contentBase64()), Charset.forName(file.encoding()));
    }

    Model.Artifact generated(String product, String channel) {
        var spec = new Model.ScenarioSpec(product, channel, product.equals("SA") ? "RCF" : "PADRAO", List.of("EMISSAO"),
                1589, LocalDate.of(2026, 10, 5), false, Map.of("installments", 3), Map.of(), List.of());
        return new Generator(catalog).generate(spec).artifacts().get(0);
    }

    @Test
    void generatedJsonAndSoapAreRecognizedAndSanitizedBeforeReturning() throws Exception {
        for (var artifact : List.of(generated("ACZurich", "JSON"), generated("SA", "XML"))) {
            String original = new String(Base64.getDecoder().decode(artifact.contentBase64()),
                    Charset.forName(artifact.encoding()));
            var request = new MassaImporter.Request(
                    List.of(new MassaImporter.FileInput("Pessoa Original/request.txt", artifact.contentBase64())),
                    null);
            var result = importer.load(request);
            assertEquals(1, result.files().size());
            var loaded = result.files().get(0);
            assertEquals(artifact.format(), loaded.format());
            assertEquals(artifact.encoding(), loaded.encoding());
            assertNotEquals(original, decoded(loaded));
            assertFalse(result.report().isEmpty());
            assertFalse(loaded.name().contains("Pessoa Original"));
            String response = Catalog.JSON.writeValueAsString(result);
            assertFalse(response.contains(artifact.contentBase64()));
            assertFalse(response.contains("Pessoa Original"));
            if (loaded.format().equals("JSON")) {
                assertNotNull(Catalog.JSON.readTree(decoded(loaded)));
            }
        }
    }

    @Test
    void unknownContentAndUnknownXmlPolicyAreRejectedWithoutEchoingOriginal() {
        for (String text : List.of("Pessoa Original senha=segredo", "{\"secret\":\"Pessoa Original\"}",
                "<secret>Pessoa Original</secret>")) {
            var error = assertThrows(IllegalArgumentException.class,
                    () -> importer.load(file("Pessoa Original.txt", text)));
            assertFalse(error.getMessage().contains("Pessoa Original"));
            assertFalse(error.getMessage().contains("segredo"));
        }
    }

    @Test
    void ambiguousJsonRequiresExplicitContractInsteadOfGuessing() {
        var error = assertThrows(IllegalArgumentException.class,
                () -> importer.load(file("request.json", "{\"NumeroCalculo\":\"1\"}")));
        assertTrue(error.getMessage().contains("3 contratos"));
        assertTrue(error.getMessage().contains("Selecione"));
    }

    @Test
    void unknownEncodingIsRejectedInsteadOfNormalizingBytes() {
        byte[] ansi = "{\"NomeSegurado\":\"João Original\"}".getBytes(Charset.forName("windows-1252"));
        var request = new MassaImporter.Request(
                List.of(new MassaImporter.FileInput("request.json", Base64.getEncoder().encodeToString(ansi))), null);
        assertThrows(IllegalArgumentException.class, () -> importer.load(request));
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
        var request = new MassaImporter.Request(null, Base64.getEncoder().encodeToString(bytes.toByteArray()));
        var error = assertThrows(IllegalArgumentException.class, () -> importer.load(request));
        assertFalse(error.getMessage().contains("Pessoa Original"));
    }

    @Test
    void exclusiveInputAndFileCountAreRequired() {
        assertThrows(IllegalArgumentException.class, () -> importer.load(null));
        assertThrows(IllegalArgumentException.class, () -> importer.load(new MassaImporter.Request(null, null)));
        assertThrows(IllegalArgumentException.class, () -> importer.load(new MassaImporter.Request(List.of(), "ZIP")));
        assertThrows(IllegalArgumentException.class, () -> importer.load(new MassaImporter.Request(List.of(), null)));
    }
}
