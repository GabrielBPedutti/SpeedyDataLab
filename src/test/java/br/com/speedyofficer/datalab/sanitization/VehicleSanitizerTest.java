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

    Sanitizer.Input in(String formato, String contrato, String layout, String texto) {
        return new Sanitizer.Input(formato, contrato, layout, "UTF-8",
                Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)));
    }

    String out(Sanitizer.Output arquivo) {
        return new String(Base64.getDecoder().decode(arquivo.contentBase64()), StandardCharsets.UTF_8);
    }

    @Test
    void coherentVehicleMessageAndXmlAndValidVin() {
        String vin = "1M8GDM9AXKP042788", placa = "ABC1D23";
        String mensagem = "Chassi: - Item 000001 - Existe um documento com a mesma Placa/Chassi:" + placa + "/" + vin
                + " na mesma vigência. (04.007.904.P.000123.000000 : 000001) [AJP016]";
        var resultado = tool.sanitize(new Sanitizer.Request(List.of(in("TEXT", ObservationPolicy.CONTRACT, null, mensagem),
                in("XML", null, null, "<xmlEntrada><NumeroPlacaAuto20>" + placa + "</NumeroPlacaAuto20><NumeroChassi20>"
                        + vin
                        + "</NumeroChassi20><IndicadorChassiRemarcado20>S</IndicadorChassiRemarcado20></xmlEntrada>")),
                null));
        var correspondencia = PartnerMessagePolicy.buscarMensagemDeVeiculo(out(resultado.files().get(0)));
        assertNotNull(correspondencia);
        String placaNova = correspondencia.group(1), chassiNovo = correspondencia.group(2);
        assertNotEquals(placa, placaNova);
        assertNotEquals(vin, chassiNovo);
        assertEquals(vin.substring(0, 8), chassiNovo.substring(0, 8));
        assertEquals(vin.substring(9, 11), chassiNovo.substring(9, 11));
        assertEquals(VinChecks.checkDigit(chassiNovo), chassiNovo.charAt(8));
        assertTrue(out(resultado.files().get(1)).contains(placaNova));
        assertTrue(out(resultado.files().get(1)).contains(chassiNovo));
        assertTrue(out(resultado.files().get(1)).contains(">S<"));
        assertEquals("PRESERVE", FieldPolicies.obterPolitica("UFPlaca"));
        assertFalse(resultado.report().toString().contains(vin));
    }

    @Test
    void plateFormatsAndCollisions() {
        for (int indicePlaca = 0; indicePlaca < 100; indicePlaca++) {
            String origem = "ABC" + String.format("%04d", indicePlaca);
            String resultado = VehicleIdentifiers.plate(origem, new Synthetic(indicePlaca), 0);
            assertTrue(resultado.matches("ABC[0-9]{4}"));
        }

        var resultado = tool.sanitize(new Sanitizer.Request(List.of(in("XML", null, null,
                "<xmlEntrada><a><NumeroPlacaAuto20>ABC-1234</NumeroPlacaAuto20></a><b><NumeroPlacaAuto20>ABC1234</NumeroPlacaAuto20></b><c><NumeroPlacaAuto20>ABC5678</NumeroPlacaAuto20></c></xmlEntrada>")),
                null));
        String xml = out(resultado.files().get(0));
        var correspondencia = java.util.regex.Pattern.compile("<NumeroPlacaAuto20>(.*?)</NumeroPlacaAuto20>").matcher(xml);
        assertTrue(correspondencia.find());
        String primeiro = correspondencia.group(1);
        assertTrue(correspondencia.find());
        assertEquals(primeiro.replace("-", ""), correspondencia.group(1));
        assertTrue(correspondencia.find());
        assertNotEquals(primeiro.replace("-", ""), correspondencia.group(1));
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
        String descritor = "9BWZZZ37MVT004251";
        String alterado = VehicleIdentifiers.vin(descritor, new Synthetic(1), 0);
        assertEquals(descritor.substring(0, 11), alterado.substring(0, 11));
        assertNotEquals(descritor, alterado);
    }

    String record(String codigo, String proposta, String tipo) {
        var layout = catalog.layout("ACSA-TProcesso");
        com.fasterxml.jackson.databind.JsonNode registroCatalogo = null;

        for (var no : layout.path("registros")) {
            if (no.path("codigo").asText().equals(codigo)) {
                registroCatalogo = no;
            }
        }

        int largura = 0;
        for (var campoCatalogo : registroCatalogo.path("campos")) {
            largura = Math.max(largura, campoCatalogo.path("fim").asInt());
        }
        char[] dados = new char[largura];
        Arrays.fill(dados, ' ');
        codigo.getChars(0, 2, dados, 0);
        proposta.getChars(0, 12, dados, 2);
        if (codigo.equals("05")) {
            dados[251] = tipo.charAt(0);
        }

        return new String(dados);
    }

    @Test
    void record13UsesOriginalTypeRegardlessOfFileOrderAndPreservesBusiness() {
        String proposta = "000123456789";
        char[] pessoaFisica = record("13", proposta, "1").toCharArray();
        "123456789".getChars(0, 9, pessoaFisica, 16);
        String linha = new String(pessoaFisica);
        String observacao = "Erro ao ler seção \"13\". Mensagem: CPF/CNPJ do segurado nao informado.. Conteudo Linha: \""
                + linha + "\"";
        var resultado = tool
                .sanitize(new Sanitizer.Request(
                        List.of(in("TEXT", ObservationPolicy.CONTRACT, "ACSA-TProcesso", observacao),
                                in("BATCH", null, "ACSA-TProcesso", record("05", proposta, "1") + "\r\n" + linha)),
                        null));
        String batch = out(resultado.files().get(1));
        String sanitizado = batch.substring(batch.indexOf("\r\n") + 2);
        assertEquals(sanitizado, ObservationPolicy.embedded(out(resultado.files().get(0))).line());
        assertEquals(proposta, sanitizado.substring(2, 14));
        assertNotEquals("123456789", sanitizado.substring(16, 36).trim());
        assertEquals('1', batch.charAt(251));
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new Sanitizer.Request(List.of(in("BATCH", null, "ACSA-TProcesso", linha)), null)));
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new Sanitizer.Request(
                        List.of(in("BATCH", null, "ACSA-TProcesso",
                                record("05", proposta, "1") + "\n" + record("05", proposta, "2") + "\n" + linha)),
                        null)));
    }

    @Test
    void record13CompanyDoesNotChangeTypeAndReplacesPartnerDocumentAndName() {
        String proposta = "000123456789";
        char[] pessoaJuridica = record("13", proposta, "2").toCharArray();
        "52998224725".getChars(0, 11, pessoaJuridica, 75);
        "Socio Original".getChars(0, 14, pessoaJuridica, 90);
        pessoaJuridica[145] = 'F';
        var resultado = tool.sanitize(new Sanitizer.Request(
                List.of(in("BATCH", null, "ACSA-TProcesso", record("05", proposta, "2") + "\n"
                        + new String(pessoaJuridica))),
                null));
        String batch = out(resultado.files().get(0));
        String linha = batch.substring(batch.indexOf('\n') + 1);
        assertEquals('2', batch.charAt(251));
        assertEquals('F', linha.charAt(145));
        assertTrue(TaxDocument.validCpf(linha.substring(75, 90).trim()));
        assertFalse(linha.contains("Socio Original"));
    }

    @Test
    void businessReferenceMessageDoesNotPreserveExtraProse() {
        String mensagem = "Número de Proposta do Corretor atualizado de 123 para 456 com SUCESSO!";
        var resultado = tool
                .sanitize(new Sanitizer.Request(List.of(in("TEXT", ObservationPolicy.CONTRACT, null, mensagem)), null));
        assertEquals(mensagem, out(resultado.files().get(0)));
        assertThrows(IllegalArgumentException.class, () -> tool.sanitize(new Sanitizer.Request(
                List.of(in("TEXT", ObservationPolicy.CONTRACT, null, mensagem + " segredo")), null)));
    }

    @Test
    void responsePreservesOnlyRecognizedMessagesAndUsesSameVehicleMapping() throws Exception {
        String mensagem = "Chassi: - Item 000001 - Existe um documento com a mesma Placa/Chassi:ABC1D23/1M8GDM9AXKP042788 na mesma vigência. (04.007.904.P.000123.000000 : 000001) [AJP016]";
        String json = "{\"propostas\":{\"Documento\":{\"ErroMsg\":[{\"MsgDescricao\":"
                + Catalog.JSON.writeValueAsString(mensagem)
                + "},{\"MsgDescricao\":\"As alterações foram realizadas!\"}]}}}";
        var resultado = tool.sanitize(new Sanitizer.Request(List.of(in("JSON", "SA-HDI-PropostaResponse", null, json),
                in("TEXT", ObservationPolicy.CONTRACT, null, mensagem)), null));
        var mensagens = Catalog.JSON.readTree(out(resultado.files().get(0)))
                .path("propostas")
                .path("Documento")
                .path("ErroMsg");
        assertEquals(out(resultado.files().get(1)), mensagens.get(0).path("MsgDescricao").asText());
        assertEquals("As alterações foram realizadas!", mensagens.get(1).path("MsgDescricao").asText());
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new Sanitizer.Request(
                        List.of(in("JSON", "SA-HDI-PropostaResponse", null,
                                json.replace("As alterações foram realizadas!", "texto pessoal sem contrato"))),
                        null)));
    }

    @Test
    void brokerReferenceMessageHasClosedGrammar() {
        String mensagem = "NUMERO DE CORRETOR (123) ALTERADO DO ORIGINAL NO DIA 02/10/26 às 10:20:30. POR SOLICITACAO DA HDI, UMA NOVA VERSÃO DA PROPOSTA DEVE SER EMITIDA";
        assertTrue(ObservationPolicy.technical(mensagem));
        assertFalse(ObservationPolicy.technical(mensagem + " CPF 52998224725"));
    }

    @Test
    void vehicleDescriptorsAndPlatePrefixKeepLiteralCase() {
        String placa = VehicleIdentifiers.plate("AbC-1d23", new Synthetic(5), 0);
        assertTrue(placa.matches("AbC-[0-9][a-z][0-9]{2}"));
        String origem = "1m8Gdm9AxKP042788", vin = VehicleIdentifiers.vin(origem, new Synthetic(3), 0);
        assertEquals(origem.substring(0, 11), vin.substring(0, 11));
        assertThrows(IllegalArgumentException.class, () -> VehicleIdentifiers.formatPlate("A-BC1234", "ABC5678"));
    }
}
