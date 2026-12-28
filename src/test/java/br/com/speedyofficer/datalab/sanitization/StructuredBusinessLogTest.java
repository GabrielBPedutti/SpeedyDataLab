package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class StructuredBusinessLogTest {

    String fixture() throws Exception {
        var fields = Catalog.JSON
                .readTree(StructuredBusinessLogTest.class.getResourceAsStream("/catalog/sanitizer-business-log.json"))
                .path("fields");
        List<String> pairs = new ArrayList<>();
        var it = fields.fields();
        while (it.hasNext()) {
            var e = it.next();
            String value = switch (e.getValue().asText()) {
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
            pairs.add(e.getKey() + ":" + value);
        }
        return "26;0.00;01:0:100.00:10.00:0.00:110.00;01:0:100.00:10.00:0.00:110.00;01:980:0.00:10.00;1:0.00:0.0;101:1000;110.00;"
                + String.join("##", pairs) + ";";
    }

    List<String> chunks(String value) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < value.length(); i += 224) {
            out.add(value.substring(i, Math.min(i + 224, value.length())));
        }
        return out;
    }

    List<String> seq(List<String> chunks) {
        List<String> out = new ArrayList<>();
        for (int i = 1; i <= chunks.size(); i++) {
            out.add(String.format("Registro90%02d", i));
        }
        return out;
    }

    void rejects(String value) {
        var f = chunks(value);
        assertThrows(IllegalArgumentException.class, () -> StructuredBusinessLog.classify(f, seq(f)));
    }

    @Test
    void classifiesAllSubfieldsAndPreservesRiskExplicitly() throws Exception {
        var f = chunks(fixture());
        var fields = StructuredBusinessLog.classify(f, seq(f));
        assertEquals(112, fields.size());
        assertEquals("RISK_DATE", fields.get("dtNasc"));
        assertEquals("RISK_POSTAL_CODE", fields.get("cep"));
        assertEquals("PERSON_TYPE", fields.get("tpPessoa"));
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
        var f = chunks(fixture());
        var names = seq(f);
        Collections.swap(names, 0, 1);
        assertThrows(IllegalArgumentException.class, () -> StructuredBusinessLog.classify(f, names));
        var dup = seq(f);
        dup.set(1, dup.get(0));
        assertThrows(IllegalArgumentException.class, () -> StructuredBusinessLog.classify(f, dup));
        var broken = new ArrayList<>(f);
        broken.set(0, broken.get(0).substring(1));
        assertThrows(IllegalArgumentException.class, () -> StructuredBusinessLog.classify(broken, seq(broken)));
    }

    String request(String label, String log) throws Exception {
        var root = Catalog.JSON.createObjectNode();
        root.putObject("Documento")
                .put("NomeArquivo", label)
                .putObject("Cliente")
                .put("NomeCliente", "Pessoa Sintetica");
        var logs = root.putArray("LogWebservice");
        var f = chunks(log);
        var names = seq(f);
        for (int i = 0; i < f.size(); i++) {
            logs.addObject().put("NomPrograma", names.get(i)).put("Observacao", f.get(i));
        }
        return Catalog.JSON.writeValueAsString(root);
    }

    Sanitizer.Result sanitize(String text) {
        return new Sanitizer(new Catalog())
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input("JSON", "SA-HDI-PropostaRequest", null, "UTF-8",
                                        Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)))),
                                null));
    }

    @Test
    void literalIntegrationReplacesPersonAndRetainsClassifiedFragmentsAndOrigin() throws Exception {
        String original = request("Cotação On-Line", fixture());
        var result = sanitize(original);
        String output = new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()),
                StandardCharsets.UTF_8);
        assertFalse(output.contains("Pessoa Sintetica"));
        assertEquals(Catalog.JSON.readTree(original).path("LogWebservice"),
                Catalog.JSON.readTree(output).path("LogWebservice"));
        assertTrue(output.contains("Cotação On-Line"));
        assertTrue(output.contains("0.00"));
        assertTrue(result.report().stream().anyMatch(c -> c.reason().equals("REVIEWED_RISK_VALUE_PRESERVED")));
        assertFalse(result.report().stream().anyMatch(c -> c.reason().contains("OVERRIDE")));
        byte[] a = original.getBytes(StandardCharsets.UTF_8), b = output.getBytes(StandardCharsets.UTF_8);
        int old = 0, now = 0;
        for (var edit : result.files().get(0).edits()) {
            int gap = edit.startByte() - old;
            assertArrayEquals(Arrays.copyOfRange(a, old, edit.startByte()), Arrays.copyOfRange(b, now, now + gap));
            old = edit.endByte();
            now += gap + edit.replacementBytes();
        }
        assertArrayEquals(Arrays.copyOfRange(a, old, a.length), Arrays.copyOfRange(b, now, b.length));
        assertThrows(IllegalArgumentException.class, () -> sanitize(request("Pessoa Sintetica.txt", fixture())));
        assertThrows(IllegalArgumentException.class, () -> sanitize(request("Cotação On-Line",
                fixture().replace("duration:100 milliseconds", "duration:Pessoa Sintetica"))));
    }

    @Test
    void xmlFragmentsAreValidatedTogetherBeforeAnyLeafIsPreserved() throws Exception {
        String log = fixture();
        var f = chunks(log);
        StringBuilder xml = new StringBuilder(
                "<MULTICALCULO><PRODUTOS><PRODUTO><COMPLEMENTO_PROPOSTA><MENSAGENS_PROPOSTA>");
        for (int i = 0; i < f.size(); i++) {
            xml.append("<MENSAGENS_PROPOSTA><SEQUENCIAL_MSG>")
                    .append(String.format("%02d", i + 1))
                    .append("</SEQUENCIAL_MSG><CONTEUDO_MSG>")
                    .append(f.get(i))
                    .append("</CONTEUDO_MSG></MENSAGENS_PROPOSTA>");
        }
        xml.append("</MENSAGENS_PROPOSTA></COMPLEMENTO_PROPOSTA></PRODUTO></PRODUTOS></MULTICALCULO>");
        String text = xml.toString();
        var result = new Sanitizer(new Catalog())
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input("XML", "Speedy-Multicalculo", null, "UTF-8",
                                        Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)))),
                                null));
        assertArrayEquals(text.getBytes(StandardCharsets.UTF_8),
                Base64.getDecoder().decode(result.files().get(0).contentBase64()));
    }

    @Test
    void addressNumberChangesCoherentlyButInsuranceReferenceIsPreserved() throws Exception {
        String xml = "<MULTICALCULO><PRODUTOS><PRODUTO><PROPOSTA><ENDERECOS><ENDERECO><PROPOSTA_NUMEROENDERECO>123</PROPOSTA_NUMEROENDERECO></ENDERECO></ENDERECOS></PROPOSTA></PRODUTO></PRODUTOS></MULTICALCULO>";
        String request = "{\"Documento\":{\"Cliente\":{\"Numero\":\"123\"},\"NumeroDocumento\":\"123\"}}";
        String response = "{\"propostas\":{\"Documento\":{\"Cliente\":[{\"Numero\":\"123\"}],\"NumeroDocumento\":\"123\"}}}";
        List<Sanitizer.Input> inputs = new ArrayList<>();
        String[] texts = { xml, request, response },
                contracts = { "Speedy-Multicalculo", "SA-HDI-PropostaRequest", "SA-HDI-PropostaResponse" };
        for (int i = 0; i < 3; i++) {
            inputs.add(new Sanitizer.Input(i == 0 ? "XML" : "JSON", contracts[i], null, "UTF-8",
                    Base64.getEncoder().encodeToString(texts[i].getBytes(StandardCharsets.UTF_8))));
        }
        var result = new Sanitizer(new Catalog()).sanitize(new Sanitizer.Request(inputs, null));
        String changed = Catalog.JSON.readTree(Base64.getDecoder().decode(result.files().get(1).contentBase64()))
                .at("/Documento/Cliente/Numero")
                .asText();
        assertNotEquals("123", changed);
        assertEquals(3, changed.length());
        assertTrue(new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()), StandardCharsets.UTF_8)
                .contains(">" + changed + "<"));
        var returned = Catalog.JSON.readTree(Base64.getDecoder().decode(result.files().get(2).contentBase64()));
        assertEquals(changed, returned.at("/propostas/Documento/Cliente/0/Numero").asText());
        assertEquals("123", returned.at("/propostas/Documento/NumeroDocumento").asText());
    }

    @Test
    void ordinaryInstallmentContainerIsNotMistakenForRegistro90() {
        String text = "<MULTICALCULO><PRODUTOS><PRODUTO><COMPLEMENTO_PROPOSTA><MENSAGENS_PROPOSTA><MENSAGENS_PROPOSTA><QUANTIDADE_PARCELAS>00001</QUANTIDADE_PARCELAS><NUMERO_PARCELA>1</NUMERO_PARCELA><VALOR_ADICIONAL_FRACIONAMENTO>0,00</VALOR_ADICIONAL_FRACIONAMENTO><VALOR_PERCENTUAL_AGENCIAMENTO>0,00</VALOR_PERCENTUAL_AGENCIAMENTO></MENSAGENS_PROPOSTA></MENSAGENS_PROPOSTA></COMPLEMENTO_PROPOSTA></PRODUTO></PRODUTOS></MULTICALCULO>";
        var result = new Sanitizer(new Catalog())
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input("XML", "Speedy-Multicalculo", null, "UTF-8",
                                        Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)))),
                                null));
        assertArrayEquals(text.getBytes(StandardCharsets.UTF_8),
                Base64.getDecoder().decode(result.files().get(0).contentBase64()));
    }

}
