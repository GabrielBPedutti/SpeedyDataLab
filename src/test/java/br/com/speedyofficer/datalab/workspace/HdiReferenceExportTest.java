package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.files.MassaImporter;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HdiReferenceExportTest {

    @Test
    void editsBothJsonRequestsAndPreservesSoapInFullWorkspaceExport() {
        var catalog = new Catalog();
        var service = new MassaWorkspace(catalog);
        String quote = "\uFEFF{\r\n"
                + "  \"nomeSeguradora\":\"HDI\", \"CodigoSeguradora\":46,\r\n"
                + "  \"PostBackUrl\":\"https://example.invalid/cotacao\",\r\n"
                + "  \"NumeroCalculo\" : 120001, \"NumeroCotacaoAutocompara\":\"grupo-cotacao\",\r\n"
                + "  \"DanosMateriais\":1.000e5\r\n"
                + "}\r\n";
        String proposal = "{\r\n"
                + "  \"CodigoSeguradora\":\"0046\", \"TipoContrato05\":\"01\",\r\n"
                + "  \"ListaCoberturas\": [], \"NumeroCPFCGC10\":\"52998224725\",\r\n"
                + "  \"NumeroCalculoAutocompara21\":220002,\r\n"
                + "  \"NumeroCotacaoAutocompara21\" : \"grupo-proposta\",\r\n"
                + "  \"NumeroProposta05\":\"001234567890\", \"NumeroPropostaAutoCompara22\":901002\r\n"
                + "}\r\n";
        String soap = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\r\n"
                + "<Envelope><Body><CalcularCotacaoSantanderResponse><dsSaida><Documento>\r\n"
                + "  <NumCotacaoExterno>330003</NumCotacaoExterno>\r\n"
                + "  <NumeroDocumento>440004</NumeroDocumento>\r\n"
                + "</Documento></dsSaida></CalcularCotacaoSantanderResponse></Body></Envelope>\r\n";
        var inputs = List.of(input("cotacao/requisicao.json", quote), input("proposta/requisicao.json", proposal),
                input("cotacao/calculo.xml", soap));
        var contracts = List.of("ACHDI-CotacaoRequest", "AC-PropostaRequest",
                "ACHDI-SOAP-CalcularCotacaoSantanderResponse");
        var choices = List.of(
                new ZipSanitizer.Choice(1, "JSON", "UTF-8", contracts.get(0), null, false),
                new ZipSanitizer.Choice(2, "JSON", "UTF-8", contracts.get(1), null, false),
                new ZipSanitizer.Choice(3, "XML", "UTF-8", contracts.get(2), null, false));

        var workspace = service.load(new ScenarioImport.Request(inputs, null, null, null, null, null,
                false, true, choices));
        assertEquals(catalog.hash(), workspace.catalogHash());
        assertEquals(3, workspace.files().size());
        assertTrue(workspace.cases().size() > 1);
        assertTrue(workspace.cases().stream().allMatch(c -> "ACHDI".equals(c.product())));
        assertArrayEquals(quote.getBytes(StandardCharsets.UTF_8), bytes(workspace.files().get(0)));
        assertArrayEquals(soap.getBytes(StandardCharsets.UTF_8), bytes(workspace.files().get(2)));

        var edits = List.of(
                edit(workspace, "arquivo-1", "NumeroCalculo", "120001", "510005"),
                edit(workspace, "arquivo-1", "NumeroCotacaoAutocompara", "grupo-cotacao", "grupo-ficticio"),
                edit(workspace, "arquivo-2", "NumeroCalculoAutocompara21", "220002", "510005"),
                edit(workspace, "arquivo-2", "NumeroCotacaoAutocompara21", "grupo-proposta", "grupo-ficticio"),
                edit(workspace, "arquivo-2", "NumeroProposta05", "001234567890", "009876543210"));
        var exported = service.export(new MassaWorkspace.ExportRequest(workspace, null, edits));

        assertEquals("massa.zip", exported.name());
        assertTrue(exported.warnings().isEmpty());
        assertEquals(3, exported.files().size());
        Map<String, byte[]> zip = ZipSanitizer.readEntries(exported.contentBase64());
        assertEquals(inputs.stream().map(MassaImporter.FileInput::name).toList(), List.copyOf(zip.keySet()));

        // A carga já sanitizou o documento obrigatório. A exportação parte desses bytes.
        String loadedProposal = new String(bytes(workspace.files().get(1)), StandardCharsets.UTF_8);
        List<String> expected = List.of(
                quote.replace("120001", "510005").replace("grupo-cotacao", "grupo-ficticio"),
                loadedProposal.replace("220002", "510005").replace("grupo-proposta", "grupo-ficticio")
                        .replace("001234567890", "009876543210"),
                soap);
        for (int i = 0; i < expected.size(); i++) {
            var file = exported.files().get(i);
            byte[] expectedBytes = expected.get(i).getBytes(StandardCharsets.UTF_8);
            assertEquals("arquivo-" + (i + 1), file.id());
            assertEquals(inputs.get(i).name(), file.name());
            assertEquals(i == 2 ? "XML" : "JSON", file.format());
            assertEquals("UTF-8", file.encoding());
            assertEquals(contracts.get(i), file.contract());
            assertNull(file.layout());
            assertArrayEquals(expectedBytes, bytes(file), file.name());
            assertArrayEquals(expectedBytes, zip.get(file.name()), file.name());
        }
    }

    private static MassaWorkspace.Edit edit(MassaWorkspace.Workspace workspace, String fileId, String name,
            String original, String replacement) {
        String pointer = "/" + name;
        String id = fileId + ":" + pointer;
        var field = workspace.cases().stream().flatMap(c -> c.movements().stream())
                .flatMap(m -> m.groups().stream()).flatMap(g -> g.fields().stream())
                .filter(f -> id.equals(f.id())).findFirst().orElseThrow(() -> new AssertionError(id));
        assertEquals(pointer, field.path());
        assertEquals(name, field.name());
        assertEquals(original, field.value());
        assertTrue(field.editable(), id);
        assertEquals(1, field.fileCount());
        return new MassaWorkspace.Edit(field.id(), replacement);
    }

    private static MassaImporter.FileInput input(String name, String text) {
        return new MassaImporter.FileInput(name, Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] bytes(MassaWorkspace.File file) {
        return Base64.getDecoder().decode(file.contentBase64());
    }
}
