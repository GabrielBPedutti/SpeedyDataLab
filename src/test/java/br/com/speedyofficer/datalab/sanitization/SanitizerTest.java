package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.generation.Generator;
import br.com.speedyofficer.datalab.model.Model;

import org.junit.jupiter.api.Test;
import java.nio.charset.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.obterPolitica;
import static br.com.speedyofficer.datalab.sanitization.Sanitizer.*;

class SanitizerTest {

    Catalog catalog = new Catalog();
    Sanitizer tool = new Sanitizer(catalog);

    Input input(String formato, String contrato, String layout, String texto) {
        return new Input(formato, contrato, layout, "UTF-8",
                Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)));
    }

    String text(Output saida) {
        return new String(Base64.getDecoder().decode(saida.contentBase64()), Charset.forName(saida.encoding()));
    }

    @Test
    void sameInstanceKeepsOverridesAndReportsInsideTheirOwnRequest() throws Exception {
        var origem = input("JSON", "CotacaoRequest", null, "{\"NomeSegurado\":\"Pessoa Exemplo\"}");
        var primeiro = tool.sanitize(new Request(List.of(origem, origem), List.of("NomeSegurado")));
        assertTrue(primeiro.report().stream().anyMatch(alteracao -> alteracao.reason().equals("OPERATOR_OVERRIDE")));

        var proximo = tool.sanitize(new Request(List.of(origem), null));
        assertEquals(1, proximo.files().size());
        assertFalse(text(proximo.files().get(0)).contains("Pessoa Exemplo"));
        assertTrue(proximo.report().stream().allMatch(alteracao -> alteracao.file() == 1));
        assertFalse(proximo.report().stream().anyMatch(alteracao -> alteracao.reason().equals("OPERATOR_OVERRIDE")));
    }

    @Test
    void batchAndJsonShareSubstitutionAndPreserveBusinessBytes() throws Exception {
        var especificacao = new Model.ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 1, null, false, null,
                null, null);
        var pacote = new Generator(catalog).generate(especificacao);
        var artefato = pacote.artifacts().get(0);
        String batch = new String(Base64.getDecoder().decode(artefato.contentBase64()), StandardCharsets.UTF_8);
        String cpf = pacote.resolved().get("cpf").toString();
        var resultado = tool.sanitize(new Request(List.of(
                input("JSON", "CotacaoRequest", null,
                        "{\"NumeroDocumento\":\"" + cpf
                                + "\",\"NomeSegurado\":\"Pessoa Original\",\"CodigoSeguradora\":\"0142\"}"),
                input("BATCH", null, "SA-TProcesso", batch)), List.of()));
        String cpfNovo = Catalog.JSON.readTree(text(resultado.files().get(0))).path("NumeroDocumento").asText();
        assertNotEquals(cpf, cpfNovo);
        assertTrue(text(resultado.files().get(1)).contains(cpfNovo));
        assertEquals(batch.length(), text(resultado.files().get(1)).length());
        assertEquals("0142", Catalog.JSON.readTree(text(resultado.files().get(0))).path("CodigoSeguradora").asText());
        String[] antes = batch.split("\r\n"), depois = text(resultado.files().get(1)).split("\r\n");
        var layout = catalog.layout("SA-TProcesso");

        for (int indice = 0; indice < antes.length; indice++) {
            for (var registroCatalogo : layout.path("registros")) {
                if (registroCatalogo.path("codigo").asText().equals(antes[indice].substring(0, 2))) {
                    for (var campoCatalogo : registroCatalogo.path("campos")) {
                        String nome = campoCatalogo.path("nome").asText();
                        if (obterPolitica(nome).equals("DOCUMENT")) {
                            int inicio = campoCatalogo.path("inicio").asInt() - 1, fim = campoCatalogo.path("fim").asInt();
                            assertFalse(depois[indice].substring(inicio, fim).contains(cpf), nome);
                        }
                        if (obterPolitica(nome).equals("PRESERVE") && !nome.equals("filler")) {
                            int inicio = campoCatalogo.path("inicio").asInt() - 1, fim = campoCatalogo.path("fim").asInt();
                            assertEquals(antes[indice].substring(inicio, fim), depois[indice].substring(inicio,
                                    fim), nome);
                        }
                    }
                }
            }
        }
        assertFalse(Catalog.JSON.writeValueAsString(resultado.report()).contains(cpf));
    }

    @Test
    void documentFormatsPreserveEqualityAndCheckDigits() throws Exception {
        String cpf = "52998224725";
        var resultado = tool
                .sanitize(
                        new Request(
                                List.of(input("JSON", "CotacaoRequest", null,
                                        "{\"NumeroDocumento\":\"529.982.247-25\",\"CPFCondutor\":\"00052998224725\"}")),
                                null));
        var json = Catalog.JSON.readTree(text(resultado.files().get(0)));
        String substituicao = json.path("NumeroDocumento").asText().replaceAll("\\D", "");
        assertEquals("000" + substituicao, json.path("CPFCondutor").asText());

        for (int quantidade = 9; quantidade <= 10; quantidade++) {
            int soma = 0;
            for (int indice = 0; indice < quantidade; indice++) {
                soma += (substituicao.charAt(indice) - '0') * (quantidade + 1 - indice);
            }

            int digito = 11 - soma % 11;
            assertEquals(digito >= 10 ? 0 : digito, substituicao.charAt(quantidade) - '0');
        }
    }

    @Test
    void unknownAndDuplicateFieldsFailClosed() {
        assertThrows(IllegalArgumentException.class, () -> tool.sanitize(
                new Request(List.of(input("JSON", "CotacaoRequest", null, "{\"textoLivre\":\"Pessoa Real\"}")), null)));
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new Request(List
                        .of(input("JSON", "CotacaoRequest", null, "{\"NomeSegurado\":\"A\",\"NomeSegurado\":\"B\"}")),
                        null)));
    }

    @Test
    void preservesRiskAndExplicitExceptionsWithoutStoringOriginals() throws Exception {
        var resultado = tool.sanitize(new Request(
                List.of(input("JSON", "CotacaoRequest", null,
                        "{\"NomeSegurado\":\"Pessoa Original\",\"NomeCondutor\":\"Pessoa Original\"}")),
                List.of("NomeSegurado")));
        assertEquals("Pessoa Original",
                Catalog.JSON.readTree(text(resultado.files().get(0))).path("NomeSegurado").asText());
        assertNotEquals("Pessoa Original",
                Catalog.JSON.readTree(text(resultado.files().get(0))).path("NomeCondutor").asText());
        assertTrue(resultado.report().stream().anyMatch(alteracao -> alteracao.reason().equals("OPERATOR_OVERRIDE")));
        assertFalse(Catalog.JSON.writeValueAsString(resultado.report()).contains("Pessoa Original"));
    }

    @Test
    void escapedSoapIsSanitizedAndExternalEntitiesRejected() {
        String soap = "<Envelope><Body><xmlEntrada>&lt;xmlEntrada&gt;&lt;nomeRazaoSocial10&gt;Pessoa Original&lt;/nomeRazaoSocial10&gt;&lt;/xmlEntrada&gt;</xmlEntrada></Body></Envelope>";
        var resultado = tool.sanitize(new Request(List.of(input("XML", null, null, soap)), null));
        assertFalse(text(resultado.files().get(0)).contains("Pessoa Original"));
        assertEquals(soap,
                text(resultado.files().get(0)).replaceFirst("[A-Z][a-z]+ Teste [A-Z][a-z]+", "Pessoa Original"));
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new Request(
                        List.of(input("XML", null, null,
                                "<!DOCTYPE x [<!ENTITY p SYSTEM 'file:///c:/secret'>]><NomeContato>&p;</NomeContato>")),
                        null)));
    }

    @Test
    void preservesEncodingAndLineEndingsAndRejectsMalformedInput() {
        var especificacao = new Model.ScenarioSpec("ACSA", "BATCH", "PADRAO", List.of("EMISSAO"), 2, null, false,
                null, null,
                null);
        var artefato = new Generator(catalog).generate(especificacao).artifacts().get(0);
        String original = new String(Base64.getDecoder().decode(artefato.contentBase64()),
                Charset.forName(artefato.encoding()))
                .replace("\r\n", "\n");
        var entrada = new Input("BATCH", null, "ACSA-TProcesso", artefato.encoding(),
                Base64.getEncoder().encodeToString(original.getBytes(Charset.forName(artefato.encoding()))));
        var resultado = tool.sanitize(new Request(List.of(entrada), null));
        assertEquals(artefato.encoding(), resultado.files().get(0).encoding());
        assertEquals(original.split("\n", -1).length, text(resultado.files().get(0)).split("\n", -1).length);
        assertFalse(text(resultado.files().get(0)).contains("\r"));
        assertThrows(IllegalArgumentException.class, () -> tool
                .sanitize(new Request(List.of(new Input("JSON", "CotacaoRequest", null, "UTF-8", "wyg=")), null)));
    }

    @Test
    void independentBatchesUseIndependentRandomness() {
        var requisicao = new Request(
                List.of(input("JSON", "CotacaoRequest", null, "{\"NumeroDocumento\":\"52998224725\"}")), null);
        assertNotEquals(text(tool.sanitize(requisicao).files().get(0)), text(tool.sanitize(requisicao).files().get(0)));
    }

    @Test
    void acceptsLegacyDelphiXmlNamesAndExplainsUnknownFields() {
        var resultado = tool.sanitize(new Request(List.of(input("XML", null, null,
                "<proposta><numeroProposta>12345</numeroProposta><nomeDoCliente>Pessoa Original</nomeDoCliente><cpfCNPJDoCliente>52998224725</cpfCNPJDoCliente></proposta>")),
                null));
        assertTrue(text(resultado.files().get(0)).contains("<numeroProposta>12345</numeroProposta>"));
        assertFalse(text(resultado.files().get(0)).contains("Pessoa Original"));
        assertFalse(text(resultado.files().get(0)).contains("52998224725"));
        var erro = assertThrows(IllegalArgumentException.class,
                () -> tool
                        .sanitize(new Request(
                                List.of(input("XML", null, null,
                                        "<proposta><campoSemContrato>CONTEUDO_PRIVADO</campoSemContrato></proposta>")),
                                null)));
        assertTrue(erro.getMessage().contains("proposta.campoSemContrato"));
        assertFalse(erro.getMessage().contains("CONTEUDO_PRIVADO"));
    }

    @Test
    void preservesBrokerQuotationReferenceReadBySaXmlRuntime() {
        var resultado = tool.sanitize(new Request(List.of(input("XML", null, null,
                "<xmlEntrada><registro21AutoII><numeroCotacaoCorretora21>000123456</numeroCotacaoCorretora21></registro21AutoII></xmlEntrada>")),
                null));
        assertTrue(
                text(resultado.files().get(0)).contains("<numeroCotacaoCorretora21>000123456</numeroCotacaoCorretora21>"));
    }

    @Test
    void sanitizesBrokerCnpjAndPreservesCommissionLinks() {
        var resultado = tool.sanitize(new Request(List.of(input("XML", null, null,
                "<xmlEntrada><registro28CoCorretorAssemelhado><CNPJCorretorDemais28>12345678000195</CNPJCorretorDemais28><CNPJCorretorSantander28>12345678000195</CNPJCorretorSantander28><codCorretorSusepDemais28>12345</codCorretorSusepDemais28><percentualComissaoDemais28>10</percentualComissaoDemais28></registro28CoCorretorAssemelhado></xmlEntrada>")),
                null));
        String xml = text(resultado.files().get(0));
        assertFalse(xml.contains("12345678000195"));
        assertTrue(xml.contains("<codCorretorSusepDemais28>12345</codCorretorSusepDemais28>"));
        assertTrue(xml.contains("<percentualComissaoDemais28>10</percentualComissaoDemais28>"));
        assertEquals(2, resultado.report().stream().filter(alteracao -> alteracao.reason().equals("DOCUMENT")).count());
    }

    @Test
    void reportsAllUnknownXmlElementsInOneAttempt() {
        var erro = assertThrows(IllegalArgumentException.class, () -> tool.sanitize(new Request(List.of(input("XML",
                null, null,
                "<xmlEntrada><semPoliticaA>SEGREDO_A</semPoliticaA><semPoliticaB>SEGREDO_B</semPoliticaB></xmlEntrada>")),
                null)));
        assertTrue(erro.getMessage().contains("semPoliticaA"));
        assertTrue(erro.getMessage().contains("semPoliticaB"));
        assertFalse(erro.getMessage().contains("SEGREDO"));
    }

    @Test
    void preservesPrincipalBrokerFlagWhileReplacingBrokerDocument() {
        var resultado = tool.sanitize(new Request(List.of(input("XML", null, null,
                "<xmlEntrada><registro28CoCorretorAssemelhado><indicadorCorretorPrincipal28>S</indicadorCorretorPrincipal28><CNPJCorretorDemais28>12345678000195</CNPJCorretorDemais28></registro28CoCorretorAssemelhado></xmlEntrada>")),
                null));
        String xml = text(resultado.files().get(0));
        assertTrue(xml.contains("<indicadorCorretorPrincipal28>S</indicadorCorretorPrincipal28>"));
        assertFalse(xml.contains("12345678000195"));
    }
}
