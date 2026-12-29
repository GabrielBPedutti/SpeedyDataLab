package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import static br.com.speedyofficer.datalab.model.Model.*;
import static org.junit.jupiter.api.Assertions.*;

class ImportedArtifactsTest {

    @Test
    void importedCoBrokerCanBeAddedAndEditedWithoutChangingEncodingOrOtherBytes() {
        String origem = "<?xml version=\"1.0\" encoding=\"windows-1252\"?>\r\n<xmlEntrada><nomeRazaoSocial10>José Teste</nomeRazaoSocial10><registro28CoCorretorAssemelhado><codCorretorSusepDemais28 >000123</codCorretorSusepDemais28 ></registro28CoCorretorAssemelhado></xmlEntrada>\r\n";
        var inicial = spec(origem, "XML", "unused", Map.of());
        var anterior = inicial.journey().get(0);
        var opcoes = new LinkedHashMap<>(anterior.options());
        var modelo = new LinkedHashMap<>((Map<String, Object>) ((List<?>) opcoes.get("__sourceArtifacts")).get(0));
        var codificacao = java.nio.charset.Charset.forName("windows-1252");
        modelo.put("encoding", "windows-1252");
        modelo.put("contentBase64", Base64.getEncoder().encodeToString(origem.getBytes(codificacao)));
        opcoes.put("__sourceArtifacts", List.of(modelo));
        var edicoes = Map.<String, Object>of("xml.codCorretorSusepDemais28", "000456", "xml.percentualComissaoDemais28",
                "2000000000");
        var item = new MovementSpec(anterior.id(), anterior.movement(), anterior.channel(), anterior.profile(), null,
                opcoes, edicoes,
                List.of());
        var alterado = new ScenarioSpec(inicial.product(), inicial.channel(), inicial.profile(), inicial.movements(),
                inicial.seed(), inicial.referenceDate(), false, Map.of(), Map.of(), List.of(), List.of(item));
        var artefato = generator.generate(alterado).artifacts().get(0);
        assertEquals("windows-1252", artefato.encoding());
        String esperado = origem.replace("000123", "000456")
                .replace("</registro28CoCorretorAssemelhado>",
                        "<percentualComissaoDemais28>2000000000</percentualComissaoDemais28></registro28CoCorretorAssemelhado>");
        assertArrayEquals(esperado.getBytes(codificacao), Base64.getDecoder().decode(artefato.contentBase64()));
        var irrepresentavel = new MovementSpec(anterior.id(), anterior.movement(), anterior.channel(),
                anterior.profile(), null, opcoes,
                Map.of("xml.codCorretorSusepDemais28", "🚀"), List.of());
        var rejeitado = new ScenarioSpec(inicial.product(), inicial.channel(), inicial.profile(), inicial.movements(),
                inicial.seed(), inicial.referenceDate(), false, Map.of(), Map.of(), List.of(),
                List.of(irrepresentavel));
        assertThrows(IllegalArgumentException.class, () -> generator.generate(rejeitado));
    }

    final Catalog catalog = new Catalog();
    final ImportedArtifacts generator = new ImportedArtifacts(catalog);
    final Map<String, Object> baseline = Map.of("premiumCents", 100001L, "installments", 2, "startDate", "2026-10-05",
            "endDate", "2027-10-05", "plate", "ABC1D23");

    ScenarioSpec spec(String origem, String formato, String layout, Map<String, Object> edicoes) {
        var opcoes = new LinkedHashMap<>(baseline);
        opcoes.putAll(edicoes);
        opcoes.put("includePolicyReturn", false);
        var antes = new LinkedHashMap<>(baseline);
        antes.put("includePolicyReturn", false);
        opcoes.put("__sourceOptions", antes);
        opcoes.put("__sourceOverrides", Map.of());
        opcoes.put("__sourceChannel", "XML");
        opcoes.put("__sourceProfile", "RCF");
        opcoes.put("__sourceMovement", "EMISSAO");
        opcoes.put("__sourceArtifacts",
                List.of(Map.of("name", "anonimo", "format", formato, "encoding", "UTF-8", "layout", layout, "contract",
                        "PropostaRequest", "direction", formato.equals("BATCH") ? "VOLTA" : "SOAP", "movement",
                        "EMISSAO", "contentBase64",
                        Base64.getEncoder().encodeToString(origem.getBytes(StandardCharsets.UTF_8)))));
        var item = new MovementSpec("importado", "EMISSAO", "XML", "RCF", null, opcoes, Map.of(), List.of());
        return new ScenarioSpec("SA", "XML", "RCF", List.of("EMISSAO"), 1589, LocalDate.of(2026, 10, 5), false,
                Map.of(), Map.of(), List.of(), List.of(item));
    }

    String content(ScenarioBundle pacote) {
        return new String(Base64.getDecoder().decode(pacote.artifacts().get(0).contentBase64()),
                StandardCharsets.UTF_8);
    }

    String xml() {
        return "\uFEFF<?xml version=\"1.0\"?>\r\n<xmlEntrada><registro06PropostaII><valorPremioLiquido06>100001</valorPremioLiquido06><valorIOF06>7380</valorIOF06></registro06PropostaII><registro20AutoI><numeroPlacaAuto20>ABC1D23</numeroPlacaAuto20></registro20AutoI>\r\n"
                + "<registro15Parcelas><numeroParcelaProposta15>0001</numeroParcelaProposta15><dataVencimento15>2026-10-05</dataVencimento15><valorPremioLiquido15>50001</valorPremioLiquido15><valorIOF15>3690</valorIOF15><valorTotalParcela15>53691</valorTotalParcela15></registro15Parcelas>\r\n"
                + "<registro15Parcelas><numeroParcelaProposta15>0002</numeroParcelaProposta15><dataVencimento15>2026-11-05</dataVencimento15><valorPremioLiquido15>50000</valorPremioLiquido15><valorIOF15>3690</valorIOF15><valorTotalParcela15>53690</valorTotalParcela15></registro15Parcelas>\r\n"
                + "<registro50Cobertura><codigoCoberturaSeguro50>205</codigoCoberturaSeguro50><valorPremioCobertura50>60000</valorPremioCobertura50><valorSeguradoCobertura50>123456</valorSeguradoCobertura50></registro50Cobertura>\r\n"
                + "<registro50Cobertura><codigoCoberturaSeguro50>218</codigoCoberturaSeguro50><valorPremioCobertura50>40001</valorPremioCobertura50><valorSeguradoCobertura50>654321</valorSeguradoCobertura50></registro50Cobertura></xmlEntrada>\r\n";
    }

    @Test
    void unchangedXmlIsByteIdenticalIncludingBomAndExtraCoverageRows() {
        var pacote = generator.generate(spec(xml(), "XML", "unused", Map.of()));
        assertEquals(xml(), content(pacote));
        assertEquals(pacote.artifacts().get(0).contentBase64(), pacote.artifacts().get(0).baseContentBase64());
    }

    @Test
    void plateEditChangesOnlyApprovedLeafInterval() {
        assertEquals(xml().replace("ABC1D23", "XYZ9A87"),
                content(generator.generate(spec(xml(), "XML", "unused", Map.of("plate", "XYZ9A87")))));
    }

    @Test
    void premiumAndInstallmentsEditRetainsAncillaryCoverageRows() throws Exception {
        String saida = content(
                generator.generate(spec(xml(), "XML", "unused", Map.of("premiumCents", 200002L, "installments", 3))));
        var documento = ExportContracts.parse(saida.substring(1));
        assertEquals(3, documento.getElementsByTagName("registro15Parcelas").getLength());
        assertEquals(2, documento.getElementsByTagName("registro50Cobertura").getLength());
        assertTrue(saida.contains("<codigoCoberturaSeguro50>205</codigoCoberturaSeguro50>"));
        assertTrue(saida.contains("<codigoCoberturaSeguro50>218</codigoCoberturaSeguro50>"));
        assertTrue(saida.contains("<valorSeguradoCobertura50>123456</valorSeguradoCobertura50>"));
        assertTrue(saida.contains("<valorSeguradoCobertura50>654321</valorSeguradoCobertura50>"));
        assertTrue(saida.contains("<valorPremioCobertura50>120000</valorPremioCobertura50>"));
        assertTrue(saida.contains("2026-12-05"));
        long soma = 0;
        var valores = documento.getElementsByTagName("valorPremioLiquido15");

        for (int indice = 0; indice < valores.getLength(); indice++) {
            soma += Long.parseLong(valores.item(indice).getTextContent());
        }
        assertEquals(200002, soma);
    }

    @Test
    void unhandledChangeFailsInsteadOfDiscardingSource() {
        assertThrows(IllegalArgumentException.class,
                () -> generator.generate(spec(xml(), "XML", "unused", Map.of("fipe", "12345678"))));
    }

    @Test
    void unchangedJsonRetainsZeroDecimalWhitespaceAndBom() {
        String origem = "\uFEFF{\r\n\"CodigoSeguradora\":\"0142\",\"ValorIOF06\":0.0}\r\n";
        assertEquals(origem, content(generator.generate(spec(origem, "JSON", "unused", Map.of()))));
    }

    @Test
    void jsonIntegralPremiumChangesOnlyItsNumericToken() {
        String origem = "\uFEFF{\r\n\"CodigoSeguradora\":\"0142\",\"ValorPremioLiquido06\":100001,\"ValorIOF06\":0.0}\r\n";
        String saida = content(generator.generate(spec(origem, "JSON", "unused", Map.of("premiumCents", 200002L))));
        assertEquals(origem.replace("100001", "200002").replace("0.0", "14760"), saida);
    }

    @Test
    void advancedOverrideEditCannotBeSilentlyIgnored() {
        var original = spec(xml(), "XML", "unused", Map.of());
        var anterior = original.journey().get(0);
        var editado = new MovementSpec(anterior.id(), anterior.movement(), anterior.channel(), anterior.profile(), null,
                anterior.options(), Map.of("request.PropostaRequest.CodigoBanco05", "0123"), List.of());
        var alterado = new ScenarioSpec(original.product(), original.channel(), original.profile(), original.movements(),
                original.seed(), original.referenceDate(), false, Map.of(), Map.of(), List.of(), List.of(editado));
        assertThrows(IllegalArgumentException.class, () -> generator.generate(alterado));
    }
}
