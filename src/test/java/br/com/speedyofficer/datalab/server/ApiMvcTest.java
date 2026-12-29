package br.com.speedyofficer.datalab.server;

import br.com.speedyofficer.datalab.catalog.Catalog;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
        mvc = standaloneSetup(new CatalogController(new Catalog()), new SanitizationController(new Catalog()))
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
