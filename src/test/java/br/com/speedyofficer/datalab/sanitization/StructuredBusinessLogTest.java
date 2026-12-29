package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class StructuredBusinessLogTest {

    String fixture() throws Exception {
        var campos = Catalog.JSON
                .readTree(StructuredBusinessLogTest.class.getResourceAsStream("/catalog/sanitizer-business-log.json"))
                .path("fields");
        List<String> pares = new ArrayList<>();
        var itemDoMapa = campos.fields();

        while (itemDoMapa.hasNext()) {
            var fragmentoDoMapa = itemDoMapa.next();
            String valor = switch (fragmentoDoMapa.getValue().asText()) {
                case "VERSION" -> "2p0b122-3";
                case "BUSINESS_DATE" -> "2026-10-02";
                case "RISK_DATE" -> "2000-01-01";
                case "DURATION" -> "100 milliseconds";
                case "PROCESS_CODES" -> "10000, 20000";
                case "NEURAL_CLASS" -> "ALTA";
                case "PERSON_TYPE" -> "F";
                case "RISK_POSTAL_CODE" -> "80000000";
                case "FIPE" -> "001234-5";
                case "STATE" -> "SP";
                case "PROVIDER_CATEGORY" -> "G";
                case "MONEY_BRL" -> "100.00 BRL";
                case "BOOLEAN" -> "false";
                default -> "0.0";
            };
            pares.add(fragmentoDoMapa.getKey() + ":" + valor);
        }

        return "26;0.00;01:0:100.00:10.00:0.00:110.00;01:0:100.00:10.00:0.00:110.00;01:980:0.00:10.00;1:0.00:0.0;101:1000;110.00;"
                + String.join("##", pares) + ";";
    }

    List<String> chunks(String valor) {
        List<String> saida = new ArrayList<>();
        for (int indice = 0; indice < valor.length(); indice += 224) {
            saida.add(valor.substring(indice, Math.min(indice + 224, valor.length())));
        }

        return saida;
    }

    List<String> seq(List<String> trechos) {
        List<String> saida = new ArrayList<>();
        for (int indice = 1; indice <= trechos.size(); indice++) {
            saida.add(String.format("Registro90%02d", indice));
        }

        return saida;
    }

    void rejects(String valor) {
        var fragmentos = chunks(valor);
        assertThrows(IllegalArgumentException.class, () -> StructuredBusinessLog.classificar(fragmentos, seq(fragmentos)));
    }

    @Test
    void classifiesAllSubfieldsAndPreservesRiskExplicitly() throws Exception {
        var fragmentos = chunks(fixture());
        var campos = StructuredBusinessLog.classificar(fragmentos, seq(fragmentos));
        assertEquals(112, campos.size());
        assertEquals("RISK_DATE", campos.get("dtNasc"));
        assertEquals("RISK_POSTAL_CODE", campos.get("cep"));
        assertEquals("PERSON_TYPE", campos.get("tpPessoa"));
    }

    @Test
    void unknownOrPersonalFieldsAndWrongTypesNeverFallBackToCopying() throws Exception {
        rejects(fixture().replace("dtCotacao:", "NomeSegurado:"));
        rejects(fixture().replace("duration:100 milliseconds", "duration:Pessoa Sintetica"));
        rejects(fixture().replace("cep:80000000", "cep:52998224725"));
        rejects(fixture().replace("dtNasc:2000-01-01", "dtNasc:2000-02-31"));
        rejects(fixture().replace("flagUber:false", "flagUber:contato@example.invalid"));
        rejects(fixture().replace("tpPessoa:F", "tpPessoa:CPF"));
        rejects(fixture().replace("26;0.00", "Nome:52998224725;0.00"));
        rejects(fixture().replace(";01:0:100.00:10.00:0.00:110.00;", ";01:0:100.00;"));
        rejects(fixture().replace("versao:2p0b122-3", "versao:2p0b122-3##versao:2p0b122-3"));
    }

    @Test
    void duplicateMissingReorderedOrBrokenFragmentsAreRejected() throws Exception {
        var fragmentos = chunks(fixture());
        var nomes = seq(fragmentos);
        Collections.swap(nomes, 0, 1);
        assertThrows(IllegalArgumentException.class, () -> StructuredBusinessLog.classificar(fragmentos, nomes));
        var duplicado = seq(fragmentos);
        duplicado.set(1, duplicado.get(0));
        assertThrows(IllegalArgumentException.class, () -> StructuredBusinessLog.classificar(fragmentos, duplicado));
        var invalido = new ArrayList<>(fragmentos);
        invalido.set(0, invalido.get(0).substring(1));
        assertThrows(IllegalArgumentException.class, () -> StructuredBusinessLog.classificar(invalido, seq(invalido)));
    }

    String request(String rotulo, String log) throws Exception {
        var raiz = Catalog.JSON.createObjectNode();
        raiz.putObject("Documento")
                .put("NomeArquivo", rotulo)
                .putObject("Cliente")
                .put("NomeCliente", "Pessoa Sintetica");
        var logs = raiz.putArray("LogWebservice");
        var fragmentos = chunks(log);
        var nomes = seq(fragmentos);

        for (int indice = 0; indice < fragmentos.size(); indice++) {
            logs.addObject().put("NomPrograma", nomes.get(indice)).put("Observacao", fragmentos.get(indice));
        }

        return Catalog.JSON.writeValueAsString(raiz);
    }

    Sanitizer.Result sanitize(String texto) {
        return new Sanitizer(new Catalog())
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input("JSON", "SA-HDI-PropostaRequest", null, "UTF-8",
                                        Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)))),
                                null));
    }

    @Test
    void literalIntegrationReplacesPersonAndRetainsClassifiedFragmentsAndOrigin() throws Exception {
        String original = request("Cotação On-Line", fixture());
        var resultado = sanitize(original);
        String saida = new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()),
                StandardCharsets.UTF_8);
        assertFalse(saida.contains("Pessoa Sintetica"));
        assertEquals(Catalog.JSON.readTree(original).path("LogWebservice"),
                Catalog.JSON.readTree(saida).path("LogWebservice"));
        assertTrue(saida.contains("Cotação On-Line"));
        assertTrue(saida.contains("0.00"));
        assertTrue(resultado.report().stream().anyMatch(alteracao ->
                alteracao.reason().equals("REVIEWED_RISK_VALUE_PRESERVED")));
        assertFalse(resultado.report().stream().anyMatch(alteracao -> alteracao.reason().contains("OVERRIDE")));
        byte[] bytesOriginais = original.getBytes(StandardCharsets.UTF_8), bytesSanitizados =
                saida.getBytes(StandardCharsets.UTF_8);
        int anterior = 0, atual = 0;

        for (var edicao : resultado.files().get(0).edits()) {
            int intervalo = edicao.startByte() - anterior;
            assertArrayEquals(Arrays.copyOfRange(bytesOriginais, anterior, edicao.startByte()),
                    Arrays.copyOfRange(bytesSanitizados, atual, atual + intervalo));
            anterior = edicao.endByte();
            atual += intervalo + edicao.replacementBytes();
        }
        assertArrayEquals(Arrays.copyOfRange(bytesOriginais, anterior, bytesOriginais.length),
                Arrays.copyOfRange(bytesSanitizados, atual, bytesSanitizados.length));
        assertThrows(IllegalArgumentException.class, () -> sanitize(request("Pessoa Sintetica.txt", fixture())));
        assertThrows(IllegalArgumentException.class, () -> sanitize(request("Cotação On-Line",
                fixture().replace("duration:100 milliseconds", "duration:Pessoa Sintetica"))));
    }

    @Test
    void xmlFragmentsAreValidatedTogetherBeforeAnyLeafIsPreserved() throws Exception {
        String log = fixture();
        var fragmentos = chunks(log);
        StringBuilder xml = new StringBuilder(
                "<MULTICALCULO><PRODUTOS><PRODUTO><COMPLEMENTO_PROPOSTA><MENSAGENS_PROPOSTA>");
        for (int indice = 0; indice < fragmentos.size(); indice++) {
            xml.append("<MENSAGENS_PROPOSTA><SEQUENCIAL_MSG>")
                    .append(String.format("%02d", indice + 1))
                    .append("</SEQUENCIAL_MSG><CONTEUDO_MSG>")
                    .append(fragmentos.get(indice))
                    .append("</CONTEUDO_MSG></MENSAGENS_PROPOSTA>");
        }
        xml.append("</MENSAGENS_PROPOSTA></COMPLEMENTO_PROPOSTA></PRODUTO></PRODUTOS></MULTICALCULO>");
        String texto = xml.toString();
        var resultado = new Sanitizer(new Catalog())
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input("XML", "Speedy-Multicalculo", null, "UTF-8",
                                        Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)))),
                                null));
        assertArrayEquals(texto.getBytes(StandardCharsets.UTF_8),
                Base64.getDecoder().decode(resultado.files().get(0).contentBase64()));
    }

    @Test
    void addressNumberChangesCoherentlyButInsuranceReferenceIsPreserved() throws Exception {
        String xml = "<MULTICALCULO><PRODUTOS><PRODUTO><PROPOSTA><ENDERECOS><ENDERECO><PROPOSTA_NUMEROENDERECO>123</PROPOSTA_NUMEROENDERECO></ENDERECO></ENDERECOS></PROPOSTA></PRODUTO></PRODUTOS></MULTICALCULO>";
        String requisicao = "{\"Documento\":{\"Cliente\":{\"Numero\":\"123\"},\"NumeroDocumento\":\"123\"}}";
        String resposta = "{\"propostas\":{\"Documento\":{\"Cliente\":[{\"Numero\":\"123\"}],\"NumeroDocumento\":\"123\"}}}";
        List<Sanitizer.Input> entradas = new ArrayList<>();
        String[] textos = { xml, requisicao, resposta },
                contratos = { "Speedy-Multicalculo", "SA-HDI-PropostaRequest", "SA-HDI-PropostaResponse" };
        for (int indice = 0; indice < 3; indice++) {
            entradas.add(new Sanitizer.Input(indice == 0 ? "XML" : "JSON", contratos[indice], null, "UTF-8",
                    Base64.getEncoder().encodeToString(textos[indice].getBytes(StandardCharsets.UTF_8))));
        }

        var resultado = new Sanitizer(new Catalog()).sanitize(new Sanitizer.Request(entradas, null));
        String alterado = Catalog.JSON.readTree(Base64.getDecoder().decode(resultado.files().get(1).contentBase64()))
                .at("/Documento/Cliente/Numero")
                .asText();
        assertNotEquals("123", alterado);
        assertEquals(3, alterado.length());
        assertTrue(new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()), StandardCharsets.UTF_8)
                .contains(">" + alterado + "<"));
        var retornado = Catalog.JSON.readTree(Base64.getDecoder().decode(resultado.files().get(2).contentBase64()));
        assertEquals(alterado, retornado.at("/propostas/Documento/Cliente/0/Numero").asText());
        assertEquals("123", retornado.at("/propostas/Documento/NumeroDocumento").asText());
    }

    @Test
    void ordinaryInstallmentContainerIsNotMistakenForRegistro90() {
        String texto = "<MULTICALCULO><PRODUTOS><PRODUTO><COMPLEMENTO_PROPOSTA><MENSAGENS_PROPOSTA><MENSAGENS_PROPOSTA><QUANTIDADE_PARCELAS>00001</QUANTIDADE_PARCELAS><NUMERO_PARCELA>1</NUMERO_PARCELA><VALOR_ADICIONAL_FRACIONAMENTO>0,00</VALOR_ADICIONAL_FRACIONAMENTO><VALOR_PERCENTUAL_AGENCIAMENTO>0,00</VALOR_PERCENTUAL_AGENCIAMENTO></MENSAGENS_PROPOSTA></MENSAGENS_PROPOSTA></COMPLEMENTO_PROPOSTA></PRODUTO></PRODUTOS></MULTICALCULO>";
        var resultado = new Sanitizer(new Catalog())
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input("XML", "Speedy-Multicalculo", null, "UTF-8",
                                        Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)))),
                                null));
        assertArrayEquals(texto.getBytes(StandardCharsets.UTF_8),
                Base64.getDecoder().decode(resultado.files().get(0).contentBase64()));
    }

}
