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
        var catalogo = new Catalog();
        var servico = new MassaWorkspace(catalogo);
        String delimitador = "\uFEFF{\r\n"
                + "  \"nomeSeguradora\":\"HDI\", \"CodigoSeguradora\":46,\r\n"
                + "  \"PostBackUrl\":\"https://example.invalid/cotacao\",\r\n"
                + "  \"NumeroCalculo\" : 120001, \"NumeroCotacaoAutocompara\":\"grupo-cotacao\",\r\n"
                + "  \"DanosMateriais\":1.000e5\r\n"
                + "}\r\n";
        String proposta = "{\r\n"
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
        var entradas = List.of(montarEntrada("cotacao/requisicao.json", delimitador),
                montarEntrada("proposta/requisicao.json", proposta),
                montarEntrada("cotacao/calculo.xml", soap));
        var contratos = List.of("ACHDI-CotacaoRequest", "AC-PropostaRequest",
                "ACHDI-SOAP-CalcularCotacaoSantanderResponse");
        var escolhas = List.of(
                new ZipSanitizer.Choice(1, "JSON", "UTF-8", contratos.get(0), null, false),
                new ZipSanitizer.Choice(2, "JSON", "UTF-8", contratos.get(1), null, false),
                new ZipSanitizer.Choice(3, "XML", "UTF-8", contratos.get(2), null, false));

        var massa = servico.load(new ScenarioImport.Request(entradas, null, null, null, null, null,
                false, true, escolhas));
        assertEquals(catalogo.hash(), massa.catalogHash());
        assertEquals(3, massa.files().size());
        assertTrue(massa.cases().size() > 1);
        assertTrue(massa.cases().stream().allMatch(caso -> "ACHDI".equals(caso.product())));
        assertArrayEquals(delimitador.getBytes(StandardCharsets.UTF_8), obterBytes(massa.files().get(0)));
        assertArrayEquals(soap.getBytes(StandardCharsets.UTF_8), obterBytes(massa.files().get(2)));

        var edicoes = List.of(
                montarEdicao(massa, "arquivo-1", "NumeroCalculo", "120001", "510005"),
                montarEdicao(massa, "arquivo-1", "NumeroCotacaoAutocompara", "grupo-cotacao", "grupo-ficticio"),
                montarEdicao(massa, "arquivo-2", "NumeroCalculoAutocompara21", "220002", "510005"),
                montarEdicao(massa, "arquivo-2", "NumeroCotacaoAutocompara21", "grupo-proposta", "grupo-ficticio"),
                montarEdicao(massa, "arquivo-2", "NumeroProposta05", "001234567890", "009876543210"));
        var exportado = servico.export(new MassaWorkspace.ExportRequest(massa, null, edicoes));

        assertEquals("massa.zip", exportado.name());
        assertTrue(exportado.warnings().isEmpty());
        assertEquals(3, exportado.files().size());
        Map<String, byte[]> zip = ZipSanitizer.readEntries(exportado.contentBase64());
        assertEquals(entradas.stream().map(MassaImporter.FileInput::name).toList(), List.copyOf(zip.keySet()));

        // A carga já sanitizou o documento obrigatório. A exportação parte desses bytes.
        String propostaCarregada = new String(obterBytes(massa.files().get(1)), StandardCharsets.UTF_8);
        List<String> esperado = List.of(
                delimitador.replace("120001", "510005").replace("grupo-cotacao", "grupo-ficticio"),
                propostaCarregada.replace("220002", "510005").replace("grupo-proposta", "grupo-ficticio")
                        .replace("001234567890", "009876543210"),
                soap);
        for (int indice = 0; indice < esperado.size(); indice++) {
            var arquivo = exportado.files().get(indice);
            byte[] bytesEsperados = esperado.get(indice).getBytes(StandardCharsets.UTF_8);
            assertEquals("arquivo-" + (indice + 1), arquivo.id());
            assertEquals(entradas.get(indice).name(), arquivo.name());
            assertEquals(indice == 2 ? "XML" : "JSON", arquivo.format());
            assertEquals("UTF-8", arquivo.encoding());
            assertEquals(contratos.get(indice), arquivo.contract());
            assertNull(arquivo.layout());
            assertArrayEquals(bytesEsperados, obterBytes(arquivo), arquivo.name());
            assertArrayEquals(bytesEsperados, zip.get(arquivo.name()), arquivo.name());
        }
    }

    private static MassaWorkspace.Edit montarEdicao(MassaWorkspace.Workspace massa, String identificadorArquivo,
            String nome,
            String original, String substituicao) {
        String ponteiro = "/" + nome;
        String identificador = identificadorArquivo + ":" + ponteiro;
        var campoSelecionado = massa.cases().stream().flatMap(caso -> caso.movements().stream())
                .flatMap(movimento -> movimento.groups().stream()).flatMap(grupo -> grupo.fields().stream())
                .filter(campo -> identificador.equals(campo.id())).findFirst().orElseThrow(() ->
                    new AssertionError(identificador));
        assertEquals(ponteiro, campoSelecionado.path());
        assertEquals(nome, campoSelecionado.name());
        assertEquals(original, campoSelecionado.value());
        assertTrue(campoSelecionado.editable(), identificador);
        assertEquals(1, campoSelecionado.fileCount());
        return new MassaWorkspace.Edit(campoSelecionado.id(), substituicao);
    }

    private static MassaImporter.FileInput montarEntrada(String nome, String texto) {
        return new MassaImporter.FileInput(nome, Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] obterBytes(MassaWorkspace.File arquivo) {
        return Base64.getDecoder().decode(arquivo.contentBase64());
    }
}
