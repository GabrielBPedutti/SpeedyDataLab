package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.files.FileSanitization;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SensitiveRulesTest {

    @TempDir
    Path temp;
    private final Catalog catalog = new Catalog();
    private static final String LAYOUT = "ACHDI-TProcessamentoTipado6572Apolice";
    private static final String JSON_RULE = """
            {"project":"AC","format":"JSON","layout":"CotacaoRequest","field":"NumeroCotacaoAutocompara","action":"DIGITS"}
            """
            .trim();
    private static final String XML_RULE = """
            {"project":"SA","format":"XML","layout":"SOAP-SA","field":"nomeMarcaVeiculo21","action":"NAME"}
            """.trim();
    private static final String BATCH_RULE = """
            {"project":"ACHDI","format":"BATCH","layout":"ACHDI-TProcessamentoTipado6572Apolice","record":"CT","field":"nomeDoConjugeValidoParaVida","start":411,"action":"NAME"}
            """
            .trim();

    private Path gravarRegras(String... regras) throws Exception {
        Path arquivo = temp.resolve("rules.json");
        Files.writeString(arquivo, "{\"version\":1,\"rules\":[" + String.join(",", regras) + "]}", StandardCharsets.UTF_8);
        return arquivo;
    }

    private Sanitizer.Input montarEntrada(String formato, String contrato, String layout, String texto) {
        return new Sanitizer.Input(formato, contrato, layout, "UTF-8",
                Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)));
    }

    private String sanitizarConteudo(Sanitizer sanitizador, Sanitizer.Input entrada, List<String> preservar) {
        var resultado = sanitizador.sanitize(new Sanitizer.Request(List.of(entrada), preservar));
        return new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()), StandardCharsets.UTF_8);
    }

    private Sanitizer.Input montarCotacao(String contrato) {
        return montarEntrada("JSON", contrato, null, "{\"NumeroCotacaoAutocompara\":\"123456789\"}");
    }

    @Test
    void reloadsAndIsolatesJsonRulesByContract() throws Exception {
        Path arquivo = gravarRegras();
        var sanitizador = new Sanitizer(catalog, arquivo);
        var cotacao = montarCotacao("CotacaoRequest");
        assertTrue(sanitizarConteudo(sanitizador, cotacao, null).contains("123456789"));
        gravarRegras(JSON_RULE);
        assertFalse(sanitizarConteudo(sanitizador, cotacao, null).contains("123456789"));
        assertTrue(sanitizarConteudo(sanitizador, montarCotacao("CrivoRequest"), null).contains("123456789"));
        gravarRegras();
        assertTrue(sanitizarConteudo(sanitizador, cotacao, null).contains("123456789"));
    }

    @Test
    void appliesXmlAndBatchRulesToPreviouslyPreservedFields() throws Exception {
        var sanitizador = new Sanitizer(catalog, gravarRegras(XML_RULE, BATCH_RULE));
        String xml = "<xmlEntrada><nomeMarcaVeiculo21>MARCA ORIGINAL</nomeMarcaVeiculo21></xmlEntrada>";
        assertFalse(sanitizarConteudo(sanitizador, montarEntrada("XML", null, null, xml), null)
                .contains("MARCA ORIGINAL"));

        var registro = java.util.stream.StreamSupport
                .stream(catalog.layout(LAYOUT).path("registros").spliterator(), false)
                .filter(registroCatalogo -> registroCatalogo.path("codigo").asText().equals("CT"))
                .findFirst()
                .orElseThrow();
        int largura = java.util.stream.StreamSupport.stream(registro.path("campos").spliterator(), false)
                .mapToInt(campoCatalogo -> campoCatalogo.path("fim").asInt())
                .max()
                .orElseThrow();
        char[] caracteres = " ".repeat(largura).toCharArray();
        caracteres[0] = 'C';
        caracteres[1] = 'T';
        "PESSOA ORIGINAL".getChars(0, 15, caracteres, 410);
        String batch = new String(caracteres);
        String resultado = sanitizarConteudo(sanitizador, montarEntrada("BATCH", null, LAYOUT, batch), null);
        assertEquals(batch.length(), resultado.length());
        assertFalse(resultado.contains("PESSOA ORIGINAL"));
        assertEquals(batch.substring(0, 410), resultado.substring(0, 410));
        assertEquals(batch.substring(440), resultado.substring(440));
    }

    @Test
    void rejectsConflictingManualPreservation() throws Exception {
        var sanitizador = new Sanitizer(catalog, gravarRegras(JSON_RULE));
        assertThrows(IllegalArgumentException.class,
                () -> sanitizarConteudo(sanitizador, montarCotacao("CotacaoRequest"),
                        List.of("NumeroCotacaoAutocompara")));
    }

    @Test
    void rejectsWrongProjectDuplicateAndInvalidCoordinates() {
        assertThrows(IllegalArgumentException.class,
                () -> SensitiveRules.load(catalog, gravarRegras(BATCH_RULE.replace("\"ACHDI\"", "\"SA\""))));
        assertThrows(IllegalArgumentException.class, () -> SensitiveRules.load(catalog, gravarRegras(JSON_RULE,
                JSON_RULE)));
        assertThrows(IllegalArgumentException.class,
                () -> SensitiveRules.load(catalog, gravarRegras(BATCH_RULE.replace(",\"start\":411", ""))));
        assertThrows(IllegalArgumentException.class,
                () -> SensitiveRules.load(catalog, gravarRegras(BATCH_RULE.replace("\"start\":411", "\"start\":412"))));
        assertThrows(IllegalArgumentException.class, () -> SensitiveRules.load(catalog,
                gravarRegras(JSON_RULE.replace("NumeroCotacaoAutocompara", "numeroCotacaoAutocompara"))));
    }

    @Test
    void rejectsInvalidOrMissingExternalJsonAndFailsClosedOnReload() throws Exception {
        Path arquivo = temp.resolve("rules.json");
        assertThrows(RuntimeException.class, () -> SensitiveRules.load(catalog, arquivo));
        gravarRegras(JSON_RULE);
        var sanitizador = new Sanitizer(catalog, arquivo);
        Files.writeString(arquivo, "{invalid", StandardCharsets.UTF_8);
        assertThrows(RuntimeException.class, () -> sanitizarConteudo(sanitizador, montarCotacao("CotacaoRequest"), null));
    }

    @Test
    void newFieldIsExplicitAndProjectSpecific() throws Exception {
        String regra = """
                {"project":"ACAllianz","format":"JSON","layout":"CotacaoRequest","field":"ApelidoSegurado","newField":true,"action":"NAME"}
                """;
        var sanitizador = new Sanitizer(catalog, gravarRegras(regra));
        var requisicaoDto = montarEntrada("JSON", "CotacaoRequest", null, "{\"ApelidoSegurado\":\"EXEMPLO TESTE\"}");
        assertThrows(IllegalArgumentException.class, () -> sanitizarConteudo(sanitizador, requisicaoDto, null));

        for (String projeto : List.of("ACHDI", "ACSA", "ACZurich", "erro")) {
            var outro = new Sanitizer.Input("JSON", requisicaoDto.contract(), null, "UTF-8",
                    requisicaoDto.contentBase64(), projeto);
            assertThrows(IllegalArgumentException.class, () -> sanitizarConteudo(sanitizador, outro, null));
        }

        var correto = new Sanitizer.Input("JSON", requisicaoDto.contract(), null, "UTF-8",
                requisicaoDto.contentBase64(), "ACAllianz");
        assertFalse(sanitizarConteudo(sanitizador, correto, null).contains("EXEMPLO TESTE"));
        var anterior = System.getProperty("speedy.sensitiveRules");

        try {
            System.setProperty("speedy.sensitiveRules", temp.resolve("rules.json").toString());
            var servico = new FileSanitization(catalog);
            var arquivo = new FileSanitization.Request("sample.json", requisicaoDto.contentBase64(), null, null,
                    "ACAllianz");
            assertEquals("CotacaoRequest", servico.inspect(arquivo).contract());
            var saida = servico.sanitize(arquivo).files().get(0);
            assertFalse(new String(Base64.getDecoder().decode(saida.contentBase64()), StandardCharsets.UTF_8)
                    .contains("EXEMPLO TESTE"));
        } finally {
            if (anterior == null) {
                System.clearProperty("speedy.sensitiveRules");
            } else {
                System.setProperty("speedy.sensitiveRules", anterior);
            }
        }
    }

    @Test
    void exportProfilesUseExactSchemaAndRefreshDescription() throws Exception {
        var sanitizador = new Sanitizer(catalog, gravarRegras(
                """
                        {"project":"ACHDI","format":"JSON","layout":"ACHDI-CotacaoRequest","field":"CepPernoite","action":"DIGITS"}
                        """,
                """
                        {"project":"SA","format":"XML","layout":"SA-RetornoProposta","field":"Retorno.Voucher","action":"NAME"}
                        """));
        var json = montarEntrada("JSON", "ACHDI-CotacaoRequest", null, "{\"CepPernoite\":\"12345678\"}");
        assertFalse(sanitizarConteudo(sanitizador, json, null).contains("12345678"));
        var xml = montarEntrada("XML", "SA-RetornoProposta", null, "<Retorno><Voucher>TESTE EXEMPLO</Voucher></Retorno>");
        assertFalse(sanitizarConteudo(sanitizador, xml, null).contains("TESTE EXEMPLO"));
        var visualizacaoCatalogo = (com.fasterxml.jackson.databind.JsonNode) sanitizador.description();
        assertEquals(2, visualizacaoCatalogo.at("/sensitiveRules/rules").size());
        assertThrows(IllegalArgumentException.class, () -> sanitizador.sanitize(
                new Sanitizer.Request(List.of(json), null, null, List.of("ACHDI-CotacaoRequest:CepPernoite"))));
        gravarRegras();
        assertTrue(sanitizarConteudo(sanitizador, json, null).contains("12345678"));
    }

    @Test
    void cannotWeakenDefaultPoliciesOrSkipUnknownFields() throws Exception {
        for (String invalido : List.of(JSON_RULE.replace("DIGITS", "PRESERVE"), JSON_RULE.replace("DIGITS", "INVALID"),
                BATCH_RULE.replace("NAME", "DIGITS"),
                JSON_RULE.replace("\"action\":", "\"action\":\"NAME\",\"action\":"))) {
            assertThrows(IllegalArgumentException.class, () -> SensitiveRules.load(catalog, gravarRegras(invalido)));
        }

        var sanitizador = new Sanitizer(catalog, gravarRegras(JSON_RULE));
        assertThrows(IllegalArgumentException.class, () -> sanitizarConteudo(sanitizador,
                montarEntrada("JSON", "CotacaoRequest", null, "{\"CampoSemContrato\":\"teste\"}"), null));
        gravarRegras(JSON_RULE.replace("DIGITS", "REVIEW"));
        assertThrows(IllegalArgumentException.class, () -> sanitizarConteudo(sanitizador,
                montarCotacao("CotacaoRequest"), null));
    }

    @Test
    void batchRuleTargetsOnlyOneExactRangeAndLayout() throws Exception {
        String regra = """
                {"project":"ACHDI","format":"BATCH","layout":"ACHDI-TProcessamentoTipado6572Apolice","record":"IT","field":"cepDoLocalDeTrafego","start":72,"action":"DIGITS"}
                """;
        var sanitizador = new Sanitizer(catalog, gravarRegras(regra));
        String registroIt = "IT06572" + " ".repeat(64) + "12345678" + " ".repeat(819) + "\r\n";
        String alterado = sanitizarConteudo(sanitizador, montarEntrada("BATCH", null, LAYOUT, registroIt), null);
        assertNotEquals(registroIt.substring(71, 79), alterado.substring(71, 79));
        assertEquals(registroIt.substring(0, 71), alterado.substring(0, 71));
        assertEquals(registroIt.substring(79), alterado.substring(79));
        String arquivoSa = registroIt.replace("06572", "01589");
        assertEquals(arquivoSa, sanitizarConteudo(sanitizador, montarEntrada("BATCH", null,
                "SA-TProcessamentoTipado1589Apolice", arquivoSa), null));
    }

    @Test
    void knownJsonFieldIsIsolatedByProject() throws Exception {
        var sanitizador = new Sanitizer(catalog, gravarRegras(JSON_RULE.replace("\"AC\"", "\"ACHDI\"")));
        var consulta = montarCotacao("CotacaoRequest");
        assertThrows(IllegalArgumentException.class, () -> sanitizarConteudo(sanitizador, consulta, null));
        var entrada = new Sanitizer.Input("JSON", consulta.contract(), null, consulta.encoding(),
                consulta.contentBase64(), "ACHDI");
        var acsa = new Sanitizer.Input("JSON", consulta.contract(), null, consulta.encoding(),
                consulta.contentBase64(), "ACSA");
        assertFalse(sanitizarConteudo(sanitizador, entrada, null).contains("123456789"));
        assertTrue(sanitizarConteudo(sanitizador, acsa, null).contains("123456789"));
    }
}
