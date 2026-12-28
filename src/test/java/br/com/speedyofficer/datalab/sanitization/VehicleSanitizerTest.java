package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.identity.TaxDocument;
import br.com.speedyofficer.datalab.identity.VehicleIdentifiers;
import br.com.speedyofficer.datalab.identity.VinChecks;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class VehicleSanitizerTest {

    final Catalog catalog = new Catalog();
    final Sanitizer tool = new Sanitizer(catalog);

    Sanitizer.Input in(String format, String contract, String layout, String text) {
        return new Sanitizer.Input(format, contract, layout, "UTF-8",
                Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
    }

    String out(Sanitizer.Output file) {
        return new String(Base64.getDecoder().decode(file.contentBase64()), StandardCharsets.UTF_8);
    }

    @Test
    void coherentVehicleMessageAndXmlAndValidVin() {
        String vin = "1M8GDM9AXKP042788", plate = "ABC1D23";
        String message = "Chassi: - Item 000001 - Existe um documento com a mesma Placa/Chassi:" + plate + "/" + vin
                + " na mesma vigência. (04.007.904.P.000123.000000 : 000001) [AJP016]";
        var result = tool.sanitize(new Sanitizer.Request(List.of(in("TEXT", ObservationPolicy.CONTRACT, null, message),
                in("XML", null, null, "<xmlEntrada><NumeroPlacaAuto20>" + plate + "</NumeroPlacaAuto20><NumeroChassi20>"
                        + vin
                        + "</NumeroChassi20><IndicadorChassiRemarcado20>S</IndicadorChassiRemarcado20></xmlEntrada>")),
                null));
        var matcher = PartnerMessagePolicy.vehicle(out(result.files().get(0)));
        assertNotNull(matcher);
        String newPlate = matcher.group(1), newVin = matcher.group(2);
        assertNotEquals(plate, newPlate);
        assertNotEquals(vin, newVin);
        assertEquals(vin.substring(0, 8), newVin.substring(0, 8));
        assertEquals(vin.substring(9, 11), newVin.substring(9, 11));
        assertEquals(VinChecks.checkDigit(newVin), newVin.charAt(8));
        assertTrue(out(result.files().get(1)).contains(newPlate));
        assertTrue(out(result.files().get(1)).contains(newVin));
        assertTrue(out(result.files().get(1)).contains(">S<"));
        assertEquals("PRESERVE", FieldPolicies.policy("UFPlaca"));
        assertFalse(result.report().toString().contains(vin));
    }

    @Test
    void plateFormatsAndCollisions() {
        for (int n = 0; n < 100; n++) {
            String source = "ABC" + String.format("%04d", n);
            String result = VehicleIdentifiers.plate(source, new Synthetic(n), 0);
            assertTrue(result.matches("ABC[0-9]{4}"));
        }
        var result = tool.sanitize(new Sanitizer.Request(List.of(in("XML", null, null,
                "<xmlEntrada><a><NumeroPlacaAuto20>ABC-1234</NumeroPlacaAuto20></a><b><NumeroPlacaAuto20>ABC1234</NumeroPlacaAuto20></b><c><NumeroPlacaAuto20>ABC5678</NumeroPlacaAuto20></c></xmlEntrada>")),
                null));
        String xml = out(result.files().get(0));
        var m = java.util.regex.Pattern.compile("<NumeroPlacaAuto20>(.*?)</NumeroPlacaAuto20>").matcher(xml);
        assertTrue(m.find());
        String first = m.group(1);
        assertTrue(m.find());
        assertEquals(first.replace("-", ""), m.group(1));
        assertTrue(m.find());
        assertNotEquals(first.replace("-", ""), m.group(1));
    }

    @Test
    void unsupportedVinBlocksAndUnplatedIsPreserved() {
        assertThrows(IllegalArgumentException.class, () -> tool.sanitize(new Sanitizer.Request(
                List.of(in("XML", null, null, "<xmlEntrada><NumeroChassi20>LEGADO123</NumeroChassi20></xmlEntrada>")),
                null)));
        assertTrue(out(tool.sanitize(new Sanitizer.Request(List
                .of(in("XML", null, null, "<xmlEntrada><NumeroPlacaAuto20>S/PLACA</NumeroPlacaAuto20></xmlEntrada>")),
                null)).files().get(0)).contains("S/PLACA"));
        assertEquals('X', VinChecks.checkDigit("1M8GDM9AXKP042788"));
        String descriptor = "9BWZZZ37MVT004251";
        String changed = VehicleIdentifiers.vin(descriptor, new Synthetic(1), 0);
        assertEquals(descriptor.substring(0, 11), changed.substring(0, 11));
        assertNotEquals(descriptor, changed);
    }

    String record(String code, String proposal, String type) {
        var layout = catalog.layout("ACSA-TProcesso");
        com.fasterxml.jackson.databind.JsonNode r = null;
        for (var node : layout.path("registros")) {
            if (node.path("codigo").asText().equals(code)) {
                r = node;
            }
        }
        int width = 0;
        for (var f : r.path("campos")) {
            width = Math.max(width, f.path("fim").asInt());
        }
        char[] data = new char[width];
        Arrays.fill(data, ' ');
        code.getChars(0, 2, data, 0);
        proposal.getChars(0, 12, data, 2);
        if (code.equals("05")) {
            data[251] = type.charAt(0);
        }
        return new String(data);
    }

    @Test
    void record13UsesOriginalTypeRegardlessOfFileOrderAndPreservesBusiness() {
        String proposal = "000123456789";
        char[] pf = record("13", proposal, "1").toCharArray();
        "123456789".getChars(0, 9, pf, 16);
        String line = new String(pf);
        String observation = "Erro ao ler seção \"13\". Mensagem: CPF/CNPJ do segurado nao informado.. Conteudo Linha: \""
                + line + "\"";
        var result = tool
                .sanitize(new Sanitizer.Request(
                        List.of(in("TEXT", ObservationPolicy.CONTRACT, "ACSA-TProcesso", observation),
                                in("BATCH", null, "ACSA-TProcesso", record("05", proposal, "1") + "\r\n" + line)),
                        null));
        String batch = out(result.files().get(1));
        String sanitized = batch.substring(batch.indexOf("\r\n") + 2);
        assertEquals(sanitized, ObservationPolicy.embedded(out(result.files().get(0))).line());
        assertEquals(proposal, sanitized.substring(2, 14));
        assertNotEquals("123456789", sanitized.substring(16, 36).trim());
        assertEquals('1', batch.charAt(251));
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new Sanitizer.Request(List.of(in("BATCH", null, "ACSA-TProcesso", line)), null)));
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new Sanitizer.Request(
                        List.of(in("BATCH", null, "ACSA-TProcesso",
                                record("05", proposal, "1") + "\n" + record("05", proposal, "2") + "\n" + line)),
                        null)));
    }

    @Test
    void record13CompanyDoesNotChangeTypeAndReplacesPartnerDocumentAndName() {
        String proposal = "000123456789";
        char[] pj = record("13", proposal, "2").toCharArray();
        "52998224725".getChars(0, 11, pj, 75);
        "Socio Original".getChars(0, 14, pj, 90);
        pj[145] = 'F';
        var result = tool.sanitize(new Sanitizer.Request(
                List.of(in("BATCH", null, "ACSA-TProcesso", record("05", proposal, "2") + "\n" + new String(pj))),
                null));
        String batch = out(result.files().get(0));
        String line = batch.substring(batch.indexOf('\n') + 1);
        assertEquals('2', batch.charAt(251));
        assertEquals('F', line.charAt(145));
        assertTrue(TaxDocument.validCpf(line.substring(75, 90).trim()));
        assertFalse(line.contains("Socio Original"));
    }

    @Test
    void businessReferenceMessageDoesNotPreserveExtraProse() {
        String message = "Número de Proposta do Corretor atualizado de 123 para 456 com SUCESSO!";
        var result = tool
                .sanitize(new Sanitizer.Request(List.of(in("TEXT", ObservationPolicy.CONTRACT, null, message)), null));
        assertEquals(message, out(result.files().get(0)));
        assertThrows(IllegalArgumentException.class, () -> tool.sanitize(new Sanitizer.Request(
                List.of(in("TEXT", ObservationPolicy.CONTRACT, null, message + " segredo")), null)));
    }

    @Test
    void responsePreservesOnlyRecognizedMessagesAndUsesSameVehicleMapping() throws Exception {
        String message = "Chassi: - Item 000001 - Existe um documento com a mesma Placa/Chassi:ABC1D23/1M8GDM9AXKP042788 na mesma vigência. (04.007.904.P.000123.000000 : 000001) [AJP016]";
        String json = "{\"propostas\":{\"Documento\":{\"ErroMsg\":[{\"MsgDescricao\":"
                + Catalog.JSON.writeValueAsString(message)
                + "},{\"MsgDescricao\":\"As alterações foram realizadas!\"}]}}}";
        var result = tool.sanitize(new Sanitizer.Request(List.of(in("JSON", "SA-HDI-PropostaResponse", null, json),
                in("TEXT", ObservationPolicy.CONTRACT, null, message)), null));
        var messages = Catalog.JSON.readTree(out(result.files().get(0)))
                .path("propostas")
                .path("Documento")
                .path("ErroMsg");
        assertEquals(out(result.files().get(1)), messages.get(0).path("MsgDescricao").asText());
        assertEquals("As alterações foram realizadas!", messages.get(1).path("MsgDescricao").asText());
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new Sanitizer.Request(
                        List.of(in("JSON", "SA-HDI-PropostaResponse", null,
                                json.replace("As alterações foram realizadas!", "texto pessoal sem contrato"))),
                        null)));
    }

    @Test
    void brokerReferenceMessageHasClosedGrammar() {
        String message = "NUMERO DE CORRETOR (123) ALTERADO DO ORIGINAL NO DIA 02/10/26 às 10:20:30. POR SOLICITACAO DA HDI, UMA NOVA VERSÃO DA PROPOSTA DEVE SER EMITIDA";
        assertTrue(ObservationPolicy.technical(message));
        assertFalse(ObservationPolicy.technical(message + " CPF 52998224725"));
    }

    @Test
    void vehicleDescriptorsAndPlatePrefixKeepLiteralCase() {
        String plate = VehicleIdentifiers.plate("AbC-1d23", new Synthetic(5), 0);
        assertTrue(plate.matches("AbC-[0-9][a-z][0-9]{2}"));
        String source = "1m8Gdm9AxKP042788", vin = VehicleIdentifiers.vin(source, new Synthetic(3), 0);
        assertEquals(source.substring(0, 11), vin.substring(0, 11));
        assertThrows(IllegalArgumentException.class, () -> VehicleIdentifiers.formatPlate("A-BC1234", "ABC5678"));
    }
}
