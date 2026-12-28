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
        String source = "<?xml version=\"1.0\" encoding=\"windows-1252\"?>\r\n<xmlEntrada><nomeRazaoSocial10>José Teste</nomeRazaoSocial10><registro28CoCorretorAssemelhado><codCorretorSusepDemais28 >000123</codCorretorSusepDemais28 ></registro28CoCorretorAssemelhado></xmlEntrada>\r\n";
        var initial = spec(source, "XML", "unused", Map.of());
        var old = initial.journey().get(0);
        var options = new LinkedHashMap<>(old.options());
        var template = new LinkedHashMap<>((Map<String, Object>) ((List<?>) options.get("__sourceArtifacts")).get(0));
        var charset = java.nio.charset.Charset.forName("windows-1252");
        template.put("encoding", "windows-1252");
        template.put("contentBase64", Base64.getEncoder().encodeToString(source.getBytes(charset)));
        options.put("__sourceArtifacts", List.of(template));
        var edits = Map.<String, Object>of("xml.codCorretorSusepDemais28", "000456", "xml.percentualComissaoDemais28",
                "2000000000");
        var item = new MovementSpec(old.id(), old.movement(), old.channel(), old.profile(), null, options, edits,
                List.of());
        var changed = new ScenarioSpec(initial.product(), initial.channel(), initial.profile(), initial.movements(),
                initial.seed(), initial.referenceDate(), false, Map.of(), Map.of(), List.of(), List.of(item));
        var artifact = generator.generate(changed).artifacts().get(0);
        assertEquals("windows-1252", artifact.encoding());
        String expected = source.replace("000123", "000456")
                .replace("</registro28CoCorretorAssemelhado>",
                        "<percentualComissaoDemais28>2000000000</percentualComissaoDemais28></registro28CoCorretorAssemelhado>");
        assertArrayEquals(expected.getBytes(charset), Base64.getDecoder().decode(artifact.contentBase64()));
        var unrepresentable = new MovementSpec(old.id(), old.movement(), old.channel(), old.profile(), null, options,
                Map.of("xml.codCorretorSusepDemais28", "🚀"), List.of());
        var rejected = new ScenarioSpec(initial.product(), initial.channel(), initial.profile(), initial.movements(),
                initial.seed(), initial.referenceDate(), false, Map.of(), Map.of(), List.of(),
                List.of(unrepresentable));
        assertThrows(IllegalArgumentException.class, () -> generator.generate(rejected));
    }

    final Catalog catalog = new Catalog();
    final ImportedArtifacts generator = new ImportedArtifacts(catalog);
    final Map<String, Object> baseline = Map.of("premiumCents", 100001L, "installments", 2, "startDate", "2026-10-05",
            "endDate", "2027-10-05", "plate", "ABC1D23");

    ScenarioSpec spec(String source, String format, String layout, Map<String, Object> edits) {
        var options = new LinkedHashMap<>(baseline);
        options.putAll(edits);
        options.put("includePolicyReturn", false);
        var before = new LinkedHashMap<>(baseline);
        before.put("includePolicyReturn", false);
        options.put("__sourceOptions", before);
        options.put("__sourceOverrides", Map.of());
        options.put("__sourceChannel", "XML");
        options.put("__sourceProfile", "RCF");
        options.put("__sourceMovement", "EMISSAO");
        options.put("__sourceArtifacts",
                List.of(Map.of("name", "anonimo", "format", format, "encoding", "UTF-8", "layout", layout, "contract",
                        "PropostaRequest", "direction", format.equals("BATCH") ? "VOLTA" : "SOAP", "movement",
                        "EMISSAO", "contentBase64",
                        Base64.getEncoder().encodeToString(source.getBytes(StandardCharsets.UTF_8)))));
        var item = new MovementSpec("importado", "EMISSAO", "XML", "RCF", null, options, Map.of(), List.of());
        return new ScenarioSpec("SA", "XML", "RCF", List.of("EMISSAO"), 1589, LocalDate.of(2026, 10, 5), false,
                Map.of(), Map.of(), List.of(), List.of(item));
    }

    String content(ScenarioBundle bundle) {
        return new String(Base64.getDecoder().decode(bundle.artifacts().get(0).contentBase64()),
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
        var bundle = generator.generate(spec(xml(), "XML", "unused", Map.of()));
        assertEquals(xml(), content(bundle));
        assertEquals(bundle.artifacts().get(0).contentBase64(), bundle.artifacts().get(0).baseContentBase64());
    }

    @Test
    void plateEditChangesOnlyApprovedLeafInterval() {
        assertEquals(xml().replace("ABC1D23", "XYZ9A87"),
                content(generator.generate(spec(xml(), "XML", "unused", Map.of("plate", "XYZ9A87")))));
    }

    @Test
    void premiumAndInstallmentsEditRetainsAncillaryCoverageRows() throws Exception {
        String output = content(
                generator.generate(spec(xml(), "XML", "unused", Map.of("premiumCents", 200002L, "installments", 3))));
        var doc = ExportContracts.parse(output.substring(1));
        assertEquals(3, doc.getElementsByTagName("registro15Parcelas").getLength());
        assertEquals(2, doc.getElementsByTagName("registro50Cobertura").getLength());
        assertTrue(output.contains("<codigoCoberturaSeguro50>205</codigoCoberturaSeguro50>"));
        assertTrue(output.contains("<codigoCoberturaSeguro50>218</codigoCoberturaSeguro50>"));
        assertTrue(output.contains("<valorSeguradoCobertura50>123456</valorSeguradoCobertura50>"));
        assertTrue(output.contains("<valorSeguradoCobertura50>654321</valorSeguradoCobertura50>"));
        assertTrue(output.contains("<valorPremioCobertura50>120000</valorPremioCobertura50>"));
        assertTrue(output.contains("2026-12-05"));
        long sum = 0;
        var values = doc.getElementsByTagName("valorPremioLiquido15");
        for (int i = 0; i < values.getLength(); i++) {
            sum += Long.parseLong(values.item(i).getTextContent());
        }
        assertEquals(200002, sum);
    }

    @Test
    void unhandledChangeFailsInsteadOfDiscardingSource() {
        assertThrows(IllegalArgumentException.class,
                () -> generator.generate(spec(xml(), "XML", "unused", Map.of("fipe", "12345678"))));
    }

    @Test
    void unchangedJsonRetainsZeroDecimalWhitespaceAndBom() {
        String source = "\uFEFF{\r\n\"CodigoSeguradora\":\"0142\",\"ValorIOF06\":0.0}\r\n";
        assertEquals(source, content(generator.generate(spec(source, "JSON", "unused", Map.of()))));
    }

    @Test
    void jsonIntegralPremiumChangesOnlyItsNumericToken() {
        String source = "\uFEFF{\r\n\"CodigoSeguradora\":\"0142\",\"ValorPremioLiquido06\":100001,\"ValorIOF06\":0.0}\r\n";
        String output = content(generator.generate(spec(source, "JSON", "unused", Map.of("premiumCents", 200002L))));
        assertEquals(source.replace("100001", "200002").replace("0.0", "14760"), output);
    }

    @Test
    void advancedOverrideEditCannotBeSilentlyIgnored() {
        var original = spec(xml(), "XML", "unused", Map.of());
        var prior = original.journey().get(0);
        var edited = new MovementSpec(prior.id(), prior.movement(), prior.channel(), prior.profile(), null,
                prior.options(), Map.of("request.PropostaRequest.CodigoBanco05", "0123"), List.of());
        var changed = new ScenarioSpec(original.product(), original.channel(), original.profile(), original.movements(),
                original.seed(), original.referenceDate(), false, Map.of(), Map.of(), List.of(), List.of(edited));
        assertThrows(IllegalArgumentException.class, () -> generator.generate(changed));
    }
}
