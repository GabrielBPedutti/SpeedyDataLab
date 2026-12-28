package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.generation.Generator;
import br.com.speedyofficer.datalab.model.Model;

import org.junit.jupiter.api.Test;
import java.nio.charset.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.policy;
import static br.com.speedyofficer.datalab.sanitization.Sanitizer.*;

class SanitizerTest {

    Catalog catalog = new Catalog();
    Sanitizer tool = new Sanitizer(catalog);

    Input input(String format, String contract, String layout, String text) {
        return new Input(format, contract, layout, "UTF-8",
                Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
    }

    String text(Output out) {
        return new String(Base64.getDecoder().decode(out.contentBase64()), Charset.forName(out.encoding()));
    }

    @Test
    void sameInstanceKeepsOverridesAndReportsInsideTheirOwnRequest() throws Exception {
        var source = input("JSON", "CotacaoRequest", null, "{\"NomeSegurado\":\"Pessoa Exemplo\"}");
        var first = tool.sanitize(new Request(List.of(source, source), List.of("NomeSegurado")));
        assertTrue(first.report().stream().anyMatch(change -> change.reason().equals("OPERATOR_OVERRIDE")));

        var next = tool.sanitize(new Request(List.of(source), null));
        assertEquals(1, next.files().size());
        assertFalse(text(next.files().get(0)).contains("Pessoa Exemplo"));
        assertTrue(next.report().stream().allMatch(change -> change.file() == 1));
        assertFalse(next.report().stream().anyMatch(change -> change.reason().equals("OPERATOR_OVERRIDE")));
    }

    @Test
    void batchAndJsonShareSubstitutionAndPreserveBusinessBytes() throws Exception {
        var spec = new Model.ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 1, null, false, null, null, null);
        var bundle = new Generator(catalog).generate(spec);
        var a = bundle.artifacts().get(0);
        String batch = new String(Base64.getDecoder().decode(a.contentBase64()), StandardCharsets.UTF_8);
        String cpf = bundle.resolved().get("cpf").toString();
        var result = tool.sanitize(new Request(List.of(
                input("JSON", "CotacaoRequest", null,
                        "{\"NumeroDocumento\":\"" + cpf
                                + "\",\"NomeSegurado\":\"Pessoa Original\",\"CodigoSeguradora\":\"0142\"}"),
                input("BATCH", null, "SA-TProcesso", batch)), List.of()));
        String newCpf = Catalog.JSON.readTree(text(result.files().get(0))).path("NumeroDocumento").asText();
        assertNotEquals(cpf, newCpf);
        assertTrue(text(result.files().get(1)).contains(newCpf));
        assertEquals(batch.length(), text(result.files().get(1)).length());
        assertEquals("0142", Catalog.JSON.readTree(text(result.files().get(0))).path("CodigoSeguradora").asText());
        String[] before = batch.split("\r\n"), after = text(result.files().get(1)).split("\r\n");
        var layout = catalog.layout("SA-TProcesso");
        for (int i = 0; i < before.length; i++) {
            for (var r : layout.path("registros")) {
                if (r.path("codigo").asText().equals(before[i].substring(0, 2))) {
                    for (var f : r.path("campos")) {
                        String name = f.path("nome").asText();
                        if (policy(name).equals("DOCUMENT")) {
                            int start = f.path("inicio").asInt() - 1, end = f.path("fim").asInt();
                            assertFalse(after[i].substring(start, end).contains(cpf), name);
                        }
                        if (policy(name).equals("PRESERVE") && !name.equals("filler")) {
                            int start = f.path("inicio").asInt() - 1, end = f.path("fim").asInt();
                            assertEquals(before[i].substring(start, end), after[i].substring(start, end), name);
                        }
                    }
                }
            }
        }
        assertFalse(Catalog.JSON.writeValueAsString(result.report()).contains(cpf));
    }

    @Test
    void documentFormatsPreserveEqualityAndCheckDigits() throws Exception {
        String cpf = "52998224725";
        var result = tool
                .sanitize(
                        new Request(
                                List.of(input("JSON", "CotacaoRequest", null,
                                        "{\"NumeroDocumento\":\"529.982.247-25\",\"CPFCondutor\":\"00052998224725\"}")),
                                null));
        var json = Catalog.JSON.readTree(text(result.files().get(0)));
        String replacement = json.path("NumeroDocumento").asText().replaceAll("\\D", "");
        assertEquals("000" + replacement, json.path("CPFCondutor").asText());
        for (int count = 9; count <= 10; count++) {
            int sum = 0;
            for (int i = 0; i < count; i++) {
                sum += (replacement.charAt(i) - '0') * (count + 1 - i);
            }
            int digit = 11 - sum % 11;
            assertEquals(digit >= 10 ? 0 : digit, replacement.charAt(count) - '0');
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
        var result = tool.sanitize(new Request(
                List.of(input("JSON", "CotacaoRequest", null,
                        "{\"NomeSegurado\":\"Pessoa Original\",\"NomeCondutor\":\"Pessoa Original\"}")),
                List.of("NomeSegurado")));
        assertEquals("Pessoa Original",
                Catalog.JSON.readTree(text(result.files().get(0))).path("NomeSegurado").asText());
        assertNotEquals("Pessoa Original",
                Catalog.JSON.readTree(text(result.files().get(0))).path("NomeCondutor").asText());
        assertTrue(result.report().stream().anyMatch(c -> c.reason().equals("OPERATOR_OVERRIDE")));
        assertFalse(Catalog.JSON.writeValueAsString(result.report()).contains("Pessoa Original"));
    }

    @Test
    void escapedSoapIsSanitizedAndExternalEntitiesRejected() {
        String soap = "<Envelope><Body><xmlEntrada>&lt;xmlEntrada&gt;&lt;nomeRazaoSocial10&gt;Pessoa Original&lt;/nomeRazaoSocial10&gt;&lt;/xmlEntrada&gt;</xmlEntrada></Body></Envelope>";
        var result = tool.sanitize(new Request(List.of(input("XML", null, null, soap)), null));
        assertFalse(text(result.files().get(0)).contains("Pessoa Original"));
        assertEquals(soap,
                text(result.files().get(0)).replaceFirst("[A-Z][a-z]+ Teste [A-Z][a-z]+", "Pessoa Original"));
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new Request(
                        List.of(input("XML", null, null,
                                "<!DOCTYPE x [<!ENTITY p SYSTEM 'file:///c:/secret'>]><NomeContato>&p;</NomeContato>")),
                        null)));
    }

    @Test
    void preservesEncodingAndLineEndingsAndRejectsMalformedInput() {
        var spec = new Model.ScenarioSpec("ACSA", "BATCH", "PADRAO", List.of("EMISSAO"), 2, null, false, null, null,
                null);
        var a = new Generator(catalog).generate(spec).artifacts().get(0);
        String original = new String(Base64.getDecoder().decode(a.contentBase64()), Charset.forName(a.encoding()))
                .replace("\r\n", "\n");
        var in = new Input("BATCH", null, "ACSA-TProcesso", a.encoding(),
                Base64.getEncoder().encodeToString(original.getBytes(Charset.forName(a.encoding()))));
        var result = tool.sanitize(new Request(List.of(in), null));
        assertEquals(a.encoding(), result.files().get(0).encoding());
        assertEquals(original.split("\n", -1).length, text(result.files().get(0)).split("\n", -1).length);
        assertFalse(text(result.files().get(0)).contains("\r"));
        assertThrows(IllegalArgumentException.class, () -> tool
                .sanitize(new Request(List.of(new Input("JSON", "CotacaoRequest", null, "UTF-8", "wyg=")), null)));
    }

    @Test
    void independentBatchesUseIndependentRandomness() {
        var request = new Request(
                List.of(input("JSON", "CotacaoRequest", null, "{\"NumeroDocumento\":\"52998224725\"}")), null);
        assertNotEquals(text(tool.sanitize(request).files().get(0)), text(tool.sanitize(request).files().get(0)));
    }

    @Test
    void acceptsLegacyDelphiXmlNamesAndExplainsUnknownFields() {
        var result = tool.sanitize(new Request(List.of(input("XML", null, null,
                "<proposta><numeroProposta>12345</numeroProposta><nomeDoCliente>Pessoa Original</nomeDoCliente><cpfCNPJDoCliente>52998224725</cpfCNPJDoCliente></proposta>")),
                null));
        assertTrue(text(result.files().get(0)).contains("<numeroProposta>12345</numeroProposta>"));
        assertFalse(text(result.files().get(0)).contains("Pessoa Original"));
        assertFalse(text(result.files().get(0)).contains("52998224725"));
        var error = assertThrows(IllegalArgumentException.class,
                () -> tool
                        .sanitize(new Request(
                                List.of(input("XML", null, null,
                                        "<proposta><campoSemContrato>CONTEUDO_PRIVADO</campoSemContrato></proposta>")),
                                null)));
        assertTrue(error.getMessage().contains("proposta.campoSemContrato"));
        assertFalse(error.getMessage().contains("CONTEUDO_PRIVADO"));
    }

    @Test
    void preservesBrokerQuotationReferenceReadBySaXmlRuntime() {
        var result = tool.sanitize(new Request(List.of(input("XML", null, null,
                "<xmlEntrada><registro21AutoII><numeroCotacaoCorretora21>000123456</numeroCotacaoCorretora21></registro21AutoII></xmlEntrada>")),
                null));
        assertTrue(
                text(result.files().get(0)).contains("<numeroCotacaoCorretora21>000123456</numeroCotacaoCorretora21>"));
    }

    @Test
    void sanitizesBrokerCnpjAndPreservesCommissionLinks() {
        var result = tool.sanitize(new Request(List.of(input("XML", null, null,
                "<xmlEntrada><registro28CoCorretorAssemelhado><CNPJCorretorDemais28>12345678000195</CNPJCorretorDemais28><CNPJCorretorSantander28>12345678000195</CNPJCorretorSantander28><codCorretorSusepDemais28>12345</codCorretorSusepDemais28><percentualComissaoDemais28>10</percentualComissaoDemais28></registro28CoCorretorAssemelhado></xmlEntrada>")),
                null));
        String xml = text(result.files().get(0));
        assertFalse(xml.contains("12345678000195"));
        assertTrue(xml.contains("<codCorretorSusepDemais28>12345</codCorretorSusepDemais28>"));
        assertTrue(xml.contains("<percentualComissaoDemais28>10</percentualComissaoDemais28>"));
        assertEquals(2, result.report().stream().filter(c -> c.reason().equals("DOCUMENT")).count());
    }

    @Test
    void reportsAllUnknownXmlElementsInOneAttempt() {
        var error = assertThrows(IllegalArgumentException.class, () -> tool.sanitize(new Request(List.of(input("XML",
                null, null,
                "<xmlEntrada><semPoliticaA>SEGREDO_A</semPoliticaA><semPoliticaB>SEGREDO_B</semPoliticaB></xmlEntrada>")),
                null)));
        assertTrue(error.getMessage().contains("semPoliticaA"));
        assertTrue(error.getMessage().contains("semPoliticaB"));
        assertFalse(error.getMessage().contains("SEGREDO"));
    }

    @Test
    void preservesPrincipalBrokerFlagWhileReplacingBrokerDocument() {
        var result = tool.sanitize(new Request(List.of(input("XML", null, null,
                "<xmlEntrada><registro28CoCorretorAssemelhado><indicadorCorretorPrincipal28>S</indicadorCorretorPrincipal28><CNPJCorretorDemais28>12345678000195</CNPJCorretorDemais28></registro28CoCorretorAssemelhado></xmlEntrada>")),
                null));
        String xml = text(result.files().get(0));
        assertTrue(xml.contains("<indicadorCorretorPrincipal28>S</indicadorCorretorPrincipal28>"));
        assertFalse(xml.contains("12345678000195"));
    }
}
