package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.catalog.Record13Layouts;
import br.com.speedyofficer.datalab.catalog.RenewalDetails;
import br.com.speedyofficer.datalab.files.MassaImporter;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;
import br.com.speedyofficer.datalab.scenario.ScenarioArchive;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;

import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;
import static org.junit.jupiter.api.Assertions.*;

class MassaLoadParityTest {

    final Catalog catalog = new Catalog();

    ScenarioImport.Result load(String texto, String formato, String contrato) {
        var arquivo = new MassaImporter.FileInput(
                "massa." + (formato.equals("XML") ? "xml" : formato.equals("BATCH") ? "txt" : "json"),
                Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)));
        return new ScenarioImport(catalog).load(new ScenarioImport.Request(List.of(arquivo), null, "SA", 1589L,
                LocalDate.of(2026, 10, 8), null, false, true, List.of(new ZipSanitizer.Choice(1, formato, "UTF-8",
                        formato.equals("BATCH") ? null : contrato, formato.equals("BATCH") ? contrato : null, false))));
    }

    @Test
    void everyBatchLayoutAcceptedBySanitizerCanLoadWithoutChangingTheFormat() {
        for (var layout : catalog.layouts()) {
            String identificador = layout.path("nome").asText();
            StringBuilder dadosFicticios = new StringBuilder();
            Map<String, JsonNode> registros = new LinkedHashMap<>();

            for (var registro : layout.path("registros")) {
                registros.put(registro.path("codigo").asText(), registro);
            }

            for (var registro : registros.values()) {
                String codigo = registro.path("codigo").asText();
                int largura = 0;

                for (var campo : registro.path("campos")) {
                    largura = Math.max(largura, campo.path("fim").asInt());
                }
                if (codigo.length() != 2 && !RenewalDetails.supports(identificador)) {
                    continue;
                }

                String linha = codigo + " ".repeat(largura - codigo.length());
                if (RenewalDetails.supports(identificador)) {
                    linha = "012345678901" + " ".repeat(74);
                }
                if (Record13Layouts.supports(identificador) && codigo.equals("05")) {
                    char[] caracteres = linha.toCharArray();
                    "012345678901".getChars(0, 12, caracteres, 2);
                    caracteres[251] = '1';
                    linha = new String(caracteres);
                }
                if (Record13Layouts.supports(identificador) && codigo.equals("13")) {
                    linha = "13" + "012345678901" + " ".repeat(286);
                }
                dadosFicticios.append(linha).append("\r\n");
            }

            String origem = RenewalDetails.automatic(identificador)
                    ? "000000000000" + " ".repeat(74) + "\r\n" + "012345678901" + " ".repeat(74) + "\r\n"
                            + "9999999999990000003" + " ".repeat(67) + "\r\n"
                    : dadosFicticios.toString();
            try {
                new Sanitizer(catalog)
                        .sanitize(
                                new Sanitizer.Request(
                                        List.of(new Sanitizer.Input("BATCH", null, identificador, "UTF-8",
                                                Base64.getEncoder()
                                                        .encodeToString(origem.getBytes(StandardCharsets.UTF_8)))),
                                        null));
            } catch (IllegalArgumentException excecao) {
                throw new AssertionError(identificador, excecao);
            }

            var resultado = load(origem, "BATCH", identificador);
            assertEquals(1, resultado.files().size(), identificador);
            assertEquals(identificador, resultado.files().get(0).layout(), identificador);
            assertEquals("BATCH", resultado.files().get(0).format(), identificador);
        }
    }

    @Test
    void everyExportContractAcceptedBySanitizerCanLoadAsSanitizedFiles() throws Exception {
        for (var perfil : new ExportContracts().profiles()) {
            String formato = perfil.path("format").asText(), identificador = perfil.path("id").asText();
            String dadosFicticios = formato.equals("JSON") ? jsonFixture(perfil) : xmlFixture(perfil);
            var sanitizado = new Sanitizer(catalog)
                    .sanitize(new Sanitizer.Request(
                            List.of(new Sanitizer.Input(formato, identificador, null, "UTF-8",
                                    Base64.getEncoder().encodeToString(dadosFicticios.getBytes(StandardCharsets.UTF_8)))),
                            null));
            assertEquals(1, sanitizado.files().size(), identificador);
            var resultado = load(dadosFicticios, formato, identificador);
            assertEquals(1, resultado.files().size(), identificador);
            assertEquals(identificador, resultado.files().get(0).contract(), identificador);
            assertEquals("UTF-8", resultado.files().get(0).encoding(), identificador);
            if (dadosFicticios.contains("Célia")) {
                assertFalse(new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()),
                        StandardCharsets.UTF_8).contains("Célia"), identificador);
            }
        }
    }

    String jsonFixture(JsonNode perfil) {
        ObjectNode raiz = Catalog.JSON.createObjectNode();
        var campos = perfil.path("fields").fields();

        while (campos.hasNext()) {
            var campo = campos.next();
            String[] partes = campo.getKey().split("\\.");
            ObjectNode atual = raiz;

            for (int indice = 0; indice < partes.length - 1; indice++) {
                String parte = partes[indice];
                if (parte.endsWith("[]")) {
                    String chave = parte.substring(0, parte.length() - 2);
                    ArrayNode vetor = atual.withArray(chave);
                    if (vetor.isEmpty()) {
                        vetor.addObject();
                    }
                    atual = (ObjectNode) vetor.get(0);
                } else {
                    atual = atual.withObject(parte);
                }
            }
            atual.put(partes[partes.length - 1],
                    campo.getValue().path("action").asText().equals("NAME") ? "Célia" : "");
        }

        return raiz.toString();
    }

    String xmlFixture(JsonNode perfil) throws Exception {
        var documento = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        var campos = perfil.path("fields").fields();

        while (campos.hasNext()) {
            var campo = campos.next();
            Element atual = null;

            for (String parte : campo.getKey().split("\\.")) {
                Element encontrado = null;
                if (atual == null) {
                    encontrado = documento.getDocumentElement();
                    if (encontrado == null) {
                        encontrado = documento.createElement(parte);
                        documento.appendChild(encontrado);
                    }
                } else {
                    for (Node filho = atual.getFirstChild(); filho != null; filho = filho.getNextSibling()) {
                        if (filho instanceof Element elemento && elemento.getTagName().equals(parte)) {
                            encontrado = elemento;
                            break;
                        }
                    }
                    if (encontrado == null) {
                        encontrado = documento.createElement(parte);
                        atual.appendChild(encontrado);
                    }
                }
                atual = encontrado;
            }
            atual.setTextContent(campo.getValue().path("action").asText().equals("NAME") ? "Célia" : "");
        }

        var transformador = javax.xml.transform.TransformerFactory.newInstance().newTransformer();
        transformador.setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION, "yes");
        var textoGerado = new java.io.StringWriter();
        transformador.transform(new javax.xml.transform.dom.DOMSource(documento),
                new javax.xml.transform.stream.StreamResult(textoGerado));
        return textoGerado.toString();
    }

    @Test
    void sanitizeFailureNeverFallsBackToLoadingOriginal() {
        assertThrows(IllegalArgumentException.class,
                () -> load("{\"Documento\":{\"NomeArquivo\":\"Pessoa Original.txt\"}}", "JSON",
                        "SA-HDI-PropostaRequest"));
    }

    @Test
    void loadedFilesKeepOriginalNameAndSanitizerBytesIncludingEncoding() {
        String conteudo = "<?xml version=\"1.0\" encoding=\"windows-1252\"?>\r\n<xmlEntrada><registro05><nomeSegurado>Célia</nomeSegurado></registro05></xmlEntrada>\r\n";
        byte[] bytes = conteudo.getBytes(java.nio.charset.Charset.forName("windows-1252"));
        var entrada = new MassaImporter.FileInput("proposta original.xml", Base64.getEncoder().encodeToString(bytes));
        var esperado = new MassaImporter(catalog).load(new MassaImporter.Request(List.of(entrada), null));
        var resultado = new ScenarioImport(catalog).load(new ScenarioImport.Request(List.of(entrada), null, "SA", 1589L,
                LocalDate.of(2026, 10, 8), null, false, true, null));
        assertEquals("proposta original.xml", resultado.files().get(0).name());
        assertEquals(esperado.files().get(0).encoding(), resultado.files().get(0).encoding());
        // The sanitizer uses a per-request seed. Structural bytes still stay literal.
        String saida = new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()),
                java.nio.charset.Charset.forName("windows-1252"));
        assertTrue(saida.startsWith("<?xml version=\"1.0\" encoding=\"windows-1252\"?>\r\n"));
        assertTrue(saida.endsWith("</xmlEntrada>\r\n"));
        assertFalse(saida.contains("Célia"));
    }

    @Test
    void zipUnknownEntriesAreNotSuggestedAndExplicitExclusionLoadsKnownFiles() throws Exception {
        var buffer = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(buffer)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("unknown.json"));
            zip.write("{\"unknown\":true}".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("observacao.txt"));
            zip.write("OK 200".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        String codificado = Base64.getEncoder().encodeToString(buffer.toByteArray());
        var inventario = new ScenarioArchive(catalog).inspect(new ScenarioArchive.Request(codificado));
        assertFalse(inventario.entries().get(0).suggested());
        assertTrue(inventario.entries().get(1).suggested());
        var resultado = new ScenarioImport(catalog).load(new ScenarioImport.Request(null, codificado, "SA", 1589L,
                LocalDate.of(2026, 10, 8), List.of(2), true, true, null));
        assertNull(resultado.spec());
        assertTrue(resultado.partial());
        assertEquals(List.of(1), resultado.excludedEntries());
        assertEquals("observacao.txt", resultado.files().get(0).name());
    }

    @Test
    void contractSelectionUsesOriginalZipIndexAfterExclusion() throws Exception {
        var buffer = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(buffer)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("unknown.json"));
            zip.write("{\"unknown\":true}".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("pedido.json"));
            zip.write("{\"Autenticacao\":{\"Origem\":\"\"}}".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        String codificado = Base64.getEncoder().encodeToString(buffer.toByteArray());
        var escolha = new ZipSanitizer.Choice(2, null, null, "SA-HDI-Request", null, false);
        var resultado = new ScenarioImport(catalog).load(new ScenarioImport.Request(null, codificado, "SA", 1589L,
                LocalDate.of(2026, 10, 8), List.of(2), true, true, List.of(escolha)));
        assertEquals("SA-HDI-Request", resultado.files().get(0).contract());
        assertEquals("pedido.json", resultado.files().get(0).name());
        assertEquals(List.of(1), resultado.excludedEntries());
    }

    @Test
    void observationsAndEmptyFilesLoadWithoutInventingAnEmission() {
        for (String texto : List.of("OK 200", "")) {
            var arquivo = new MassaImporter.FileInput("observacao.txt",
                    Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)));
            var resultado = new ScenarioImport(catalog).load(new ScenarioImport.Request(List.of(arquivo), null,
                    "SA", 1589L,
                    LocalDate.of(2026, 10, 8), null, false, true, null));
            assertNull(resultado.spec());
            assertEquals(1, resultado.files().size());
        }
    }
}
