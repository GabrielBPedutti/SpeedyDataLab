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
        var catalogo = new Catalog();
        mvc = standaloneSetup(new CatalogController(catalogo), new SanitizationController(catalogo),
                new WorkspaceController(catalogo))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void catalogRouteReturnsJson() throws Exception {
        var resposta = mvc.perform(get("/api/catalog")).andReturn().getResponse();
        assertEquals(200, resposta.getStatus());
        var corpo = Catalog.JSON.readTree(resposta.getContentAsString());
        assertTrue(corpo.isObject());
        assertTrue(corpo.has("mutations"));
    }

    @Test
    void conflictingXmlEncodingIsDiagnosedBeforeFileExport() throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Envelope>Teste de cotação</Envelope>";
        String payload = Catalog.JSON.createObjectNode().put("name", "teste.xml")
                .put("contentBase64", Base64.getEncoder().encodeToString(xml.getBytes(StandardCharsets.ISO_8859_1)))
                .toString();
        var inspecao = mvc.perform(post("/api/sanitize/file/inspect").contentType(MediaType.APPLICATION_JSON)
                .content(payload)).andReturn().getResponse();
        assertEquals(200, inspecao.getStatus());
        var corpo = Catalog.JSON.readTree(inspecao.getContentAsByteArray());
        assertTrue(corpo.path("encoding").isNull());
        assertTrue(corpo.path("diagnostic").asText().contains("codificação declarada"));
        var exportacao = mvc.perform(post("/api/sanitize/file").contentType(MediaType.APPLICATION_JSON)
                .content(payload)).andReturn().getResponse();
        assertEquals(400, exportacao.getStatus());
        assertEquals(corpo.path("diagnostic"), Catalog.JSON.readTree(exportacao.getContentAsByteArray()).path("error"));
    }

    @Test
    void invalidFileJsonReturnsBadRequest() throws Exception {
        var resposta = mvc.perform(post("/api/sanitize/file")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid"))
                .andReturn().getResponse();
        assertEquals(400, resposta.getStatus());
        var corpo = Catalog.JSON.readTree(resposta.getContentAsString());
        assertEquals("Requisicao JSON invalida", corpo.path("error").asText());
    }

    @Test
    void zipReviewUsesExactSanitizedBytesAndOriginalEntryIndexes() throws Exception {
        String entrada = """
                {"nomeSeguradora":"SA","PostBackUrl":"","NomeSegurado":"Pessoa Fictícia",
                "NomeSocialSegurado":"Nome Social Fictício","DescontoContaCorrentePercentual":12,
                "DescontoContaCorrentePremio":1500}
                """;
        String arquivoCompactado = montarZipParaRevisao("lote/cotação.json", "\uFEFF" + entrada);
        var requisicao = Catalog.JSON.createObjectNode().put("contentBase64", arquivoCompactado)
                .put("preservePaths", true);
        var resposta = mvc.perform(post("/api/generation/workspace/zip-review")
                .contentType(MediaType.APPLICATION_JSON).content(requisicao.toString())).andReturn().getResponse();
        assertEquals(200, resposta.getStatus(), resposta.getContentAsString());
        var corpo = Catalog.JSON.readTree(resposta.getContentAsByteArray());
        var resultado = corpo.path("result");
        assertFalse(resultado.path("partial").asBoolean(true));
        assertEquals("EMPTY", resultado.path("entries").get(0).path("action").asText());
        assertEquals("SANITIZED", resultado.path("entries").get(1).path("action").asText());
        var massa = corpo.path("workspace");
        assertTrue(massa.path("productContext").isNull());
        assertEquals(resultado.path("report"), massa.path("report"));
        assertEquals(2, massa.path("files").size());
        var arquivosDoPacote = ZipSanitizer.readEntries(resultado.path("contentBase64").asText());

        for (int indice = 0; indice < 2; indice++) {
            var arquivo = massa.path("files").get(indice);
            String caminho = resultado.path("entries").get(indice).path("outputPath").asText();
            assertEquals("arquivo-" + (indice + 1), arquivo.path("id").asText());
            assertEquals(caminho, arquivo.path("name").asText());
            assertArrayEquals(arquivosDoPacote.get(caminho),
                    Base64.getDecoder().decode(arquivo.path("contentBase64").asText()));
        }

        var arquivo = massa.path("files").get(1);
        assertEquals("lote/cotação.json", arquivo.path("name").asText());
        assertEquals("ACHDI-CotacaoRequest", arquivo.path("contract").asText());
        String sanitizado = new String(arquivosDoPacote.get("lote/cotação.json"), StandardCharsets.UTF_8);
        assertTrue(sanitizado.startsWith("\uFEFF"));
        assertFalse(sanitizado.contains("Nome Social Fictício"));
        assertTrue(massa.path("cases").size() > 0);
    }

    @Test
    void zipReviewRejectsBlockedZipAndExclusions() throws Exception {
        String arquivoCompactado = montarZipParaRevisao("lote/arquivo.csv", "campo;valor\nficticio;0");
        var requisicao = Catalog.JSON.createObjectNode().put("contentBase64", arquivoCompactado)
                .put("preservePaths", true);
        for (boolean excluir : new boolean[] { false, true }) {
            if (excluir) {
                requisicao.putArray("entries").addObject().put("index", 2).put("exclude", true);
            }

            var resposta = mvc.perform(post("/api/generation/workspace/zip-review")
                    .contentType(MediaType.APPLICATION_JSON).content(requisicao.toString())).andReturn().getResponse();
            assertEquals(400, resposta.getStatus());
            var corpo = Catalog.JSON.readTree(resposta.getContentAsByteArray());
            assertTrue(corpo.hasNonNull("error"));
            assertFalse(corpo.has("result"));
            assertFalse(corpo.has("workspace"));
        }
    }

    private static String montarZipParaRevisao(String nome, String texto) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("lote/vazio.txt"));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(nome));
            zip.write(texto.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    @Test
    void ioExceptionReturnsInternalServerError() throws Exception {
        BundleController controlador = mock(BundleController.class);
        doThrow(new IOException("test failure")).when(controlador).bundle("test");
        MockMvc mvcComFalha = standaloneSetup(controlador)
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
        var resposta = mvcComFalha.perform(get("/api/bundles/test")).andReturn().getResponse();
        assertEquals(500, resposta.getStatus());
        var corpo = Catalog.JSON.readTree(resposta.getContentAsString());
        assertEquals("Falha ao acessar artefatos locais", corpo.path("error").asText());
    }
}
