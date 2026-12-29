package br.com.speedyofficer.datalab.server;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class ApiMvcTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var catalog = new Catalog();
        mvc = standaloneSetup(new CatalogController(catalog), new SanitizationController(catalog),
                new WorkspaceController(catalog))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void catalogRouteReturnsJson() throws Exception {
        var response = mvc.perform(get("/api/catalog")).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        var body = Catalog.JSON.readTree(response.getContentAsString());
        assertTrue(body.isObject());
        assertTrue(body.has("mutations"));
    }

    @Test
    void conflictingXmlEncodingIsDiagnosedBeforeFileExport() throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Envelope>Teste de cotação</Envelope>";
        String payload = Catalog.JSON.createObjectNode().put("name", "teste.xml")
                .put("contentBase64", Base64.getEncoder().encodeToString(xml.getBytes(StandardCharsets.ISO_8859_1)))
                .toString();
        var inspection = mvc.perform(post("/api/sanitize/file/inspect").contentType(MediaType.APPLICATION_JSON)
                .content(payload)).andReturn().getResponse();
        assertEquals(200, inspection.getStatus());
        var body = Catalog.JSON.readTree(inspection.getContentAsByteArray());
        assertTrue(body.path("encoding").isNull());
        assertTrue(body.path("diagnostic").asText().contains("codificação declarada"));
        var export = mvc.perform(post("/api/sanitize/file").contentType(MediaType.APPLICATION_JSON)
                .content(payload)).andReturn().getResponse();
        assertEquals(400, export.getStatus());
        assertEquals(body.path("diagnostic"), Catalog.JSON.readTree(export.getContentAsByteArray()).path("error"));
    }

    @Test
    void invalidFileJsonReturnsBadRequest() throws Exception {
        var response = mvc.perform(post("/api/sanitize/file")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid"))
                .andReturn().getResponse();
        assertEquals(400, response.getStatus());
        var body = Catalog.JSON.readTree(response.getContentAsString());
        assertEquals("Requisicao JSON invalida", body.path("error").asText());
    }

    @Test
    void zipReviewUsesExactSanitizedBytesAndOriginalEntryIndexes() throws Exception {
        String input = """
                {"nomeSeguradora":"SA","PostBackUrl":"","NomeSegurado":"Pessoa Fictícia",
                "NomeSocialSegurado":"Nome Social Fictício","DescontoContaCorrentePercentual":12,
                "DescontoContaCorrentePremio":1500}
                """;
        String archive = reviewZipFixture("lote/cotação.json", "\uFEFF" + input);
        var request = Catalog.JSON.createObjectNode().put("contentBase64", archive).put("preservePaths", true);
        var response = mvc.perform(post("/api/generation/workspace/zip-review")
                .contentType(MediaType.APPLICATION_JSON).content(request.toString())).andReturn().getResponse();
        assertEquals(200, response.getStatus(), response.getContentAsString());
        var body = Catalog.JSON.readTree(response.getContentAsByteArray());
        var result = body.path("result");
        assertFalse(result.path("partial").asBoolean(true));
        assertEquals("EMPTY", result.path("entries").get(0).path("action").asText());
        assertEquals("SANITIZED", result.path("entries").get(1).path("action").asText());
        var workspace = body.path("workspace");
        assertTrue(workspace.path("productContext").isNull());
        assertEquals(result.path("report"), workspace.path("report"));
        assertEquals(2, workspace.path("files").size());
        var archiveFiles = ZipSanitizer.readEntries(result.path("contentBase64").asText());
        for (int i = 0; i < 2; i++) {
            var file = workspace.path("files").get(i);
            String path = result.path("entries").get(i).path("outputPath").asText();
            assertEquals("arquivo-" + (i + 1), file.path("id").asText());
            assertEquals(path, file.path("name").asText());
            assertArrayEquals(archiveFiles.get(path), Base64.getDecoder().decode(file.path("contentBase64").asText()));
        }
        var file = workspace.path("files").get(1);
        assertEquals("lote/cotação.json", file.path("name").asText());
        assertEquals("ACHDI-CotacaoRequest", file.path("contract").asText());
        String sanitized = new String(archiveFiles.get("lote/cotação.json"), StandardCharsets.UTF_8);
        assertTrue(sanitized.startsWith("\uFEFF"));
        assertFalse(sanitized.contains("Nome Social Fictício"));
        assertTrue(workspace.path("cases").size() > 0);
    }

    @Test
    void zipReviewRejectsBlockedZipAndExclusions() throws Exception {
        String archive = reviewZipFixture("lote/arquivo.csv", "campo;valor\nficticio;0");
        var request = Catalog.JSON.createObjectNode().put("contentBase64", archive).put("preservePaths", true);
        for (boolean exclude : new boolean[] { false, true }) {
            if (exclude) {
                request.putArray("entries").addObject().put("index", 2).put("exclude", true);
            }
            var response = mvc.perform(post("/api/generation/workspace/zip-review")
                    .contentType(MediaType.APPLICATION_JSON).content(request.toString())).andReturn().getResponse();
            assertEquals(400, response.getStatus());
            var body = Catalog.JSON.readTree(response.getContentAsByteArray());
            assertTrue(body.hasNonNull("error"));
            assertFalse(body.has("result"));
            assertFalse(body.has("workspace"));
        }
    }

    private static String reviewZipFixture(String name, String text) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("lote/vazio.txt"));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(name));
            zip.write(text.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    @Test
    void ioExceptionReturnsInternalServerError() throws Exception {
        BundleController controller = mock(BundleController.class);
        doThrow(new IOException("test failure")).when(controller).bundle("test");
        MockMvc failingMvc = standaloneSetup(controller)
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
        var response = failingMvc.perform(get("/api/bundles/test")).andReturn().getResponse();
        assertEquals(500, response.getStatus());
        var body = Catalog.JSON.readTree(response.getContentAsString());
        assertEquals("Falha ao acessar artefatos locais", body.path("error").asText());
    }
}
