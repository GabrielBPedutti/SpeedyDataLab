package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.files.MassaImporter;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;

import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.util.*;
import static br.com.speedyofficer.datalab.model.Model.*;
import static org.junit.jupiter.api.Assertions.*;

class QuotationBusinessFieldsTest {

    final Catalog catalog = new Catalog();

    ScenarioSpec spec(String product, String movement, String channel, Map<String, Object> options,
            Map<String, Object> overrides) {
        var item = new MovementSpec("caso", movement, channel, product.equals("SA") ? "RCF" : "PADRAO", null, options,
                overrides, List.of());
        return new ScenarioSpec(product, channel, item.profile(), List.of(movement), 1589, LocalDate.of(2026, 10, 5),
                false, Map.of(), Map.of(), List.of(), List.of(item));
    }

    @Test
    void quoteControlsReachJsonWithSourceScalesForEveryJavaProduct() throws Exception {
        for (String product : List.of("ACHDI", "ACSA", "ACAllianz", "ACZurich")) {
            String reserve = catalog.fields("CotacaoRequest")
                    .stream()
                    .filter(f -> f.path("name").asText().equals("CoberturaCarroReserva"))
                    .findFirst()
                    .orElseThrow()
                    .path("allowedValues")
                    .get(0)
                    .asText();
            var overrides = Map.<String, Object>of("request.CotacaoRequest.CoberturaCarroReserva", reserve,
                    "request.CotacaoRequest.DiasCarroReserva", 7, "request.CotacaoRequest.DanosMorais", 123456,
                    "request.CotacaoRequest.ValorAppMorte", 78900, "request.CotacaoRequest.PercentualFipe", "110");
            var bundle = new Generator(catalog).generate(spec(product, "COTACAO", "JSON",
                    Map.of("commissionBasisPoints", 2000, "materialLimitCents", 25000000, "bodilyLimitCents", 35000000),
                    overrides));
            var json = Catalog.JSON.readTree(Base64.getDecoder().decode(bundle.artifacts().get(0).contentBase64()));
            assertEquals(2000, json.path("PercentualComissao").asLong());
            assertEquals(25000000, json.path("DanosMateriais").asLong());
            assertEquals(35000000, json.path("DanosCorporais").asLong());
            assertEquals(reserve, json.path("CoberturaCarroReserva").asText());
            assertEquals(7, json.path("DiasCarroReserva").asInt());
            assertEquals(123456, json.path("DanosMorais").asLong());
            assertEquals(78900, json.path("ValorAppMorte").asLong());
            assertEquals("110", json.path("PercentualFipe").asText());
            assertFalse(json.has("codCorretorSusepDemais28"));
        }
    }

    @Test
    void importedQuotationHydratesAndEditsCommissionAndLimitsLiterally() throws Exception {
        var generated = new Generator(catalog)
                .generate(
                        spec("ACHDI", "COTACAO", "JSON",
                                Map.of("commissionBasisPoints", 2000, "materialLimitCents", 25000000,
                                        "bodilyLimitCents", 35000000),
                                Map.of()))
                .artifacts()
                .get(0);
        var loaded = new ScenarioImport(catalog)
                .load(new ScenarioImport.Request(
                        List.of(new MassaImporter.FileInput("cotacao.json", generated.contentBase64())), null, "ACHDI"))
                .spec();
        var old = loaded.journey().get(0);
        assertEquals(2000L, Long.parseLong(old.options().get("commissionBasisPoints").toString()));
        assertEquals(25000000L, Long.parseLong(old.options().get("materialLimitCents").toString()));
        var options = new LinkedHashMap<>(old.options());
        options.put("commissionBasisPoints", 2500);
        options.put("materialLimitCents", 26000000);
        var edited = new MovementSpec(old.id(), old.movement(), old.channel(), old.profile(), old.referenceStep(),
                options, old.overrides(), List.of());
        var changed = new ScenarioSpec(loaded.product(), loaded.channel(), loaded.profile(), loaded.movements(),
                loaded.seed(), loaded.referenceDate(), false, Map.of(), Map.of(), List.of(), List.of(edited));
        String before = new String(Base64.getDecoder()
                .decode(((Map<?, ?>) ((List<?>) old.options().get("__sourceArtifacts")).get(0)).get("contentBase64")
                        .toString()),
                java.nio.charset.StandardCharsets.UTF_8);
        String after = new String(
                Base64.getDecoder().decode(new Generator(catalog).generate(changed).artifacts().get(0).contentBase64()),
                java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(before.replace("\"PercentualComissao\":2000", "\"PercentualComissao\":2500")
                .replace("\"DanosMateriais\":25000000", "\"DanosMateriais\":26000000"), after);
    }

    @Test
    void xmlOverridesDoNotDuplicateDtoAliasTags() throws Exception {
        var artifact = new Generator(catalog).generate(
                spec("SA", "EMISSAO", "XML", Map.of("includePolicyReturn", false, "commissionBasisPoints", 2000),
                        Map.of("xml.nomeRazaoSocial10", "Pessoa Teste Alterada")))
                .artifacts()
                .get(0);
        var soap = ExportContracts.parse(new String(Base64.getDecoder().decode(artifact.contentBase64()),
                java.nio.charset.StandardCharsets.UTF_8));
        var xml = ExportContracts.parse(soap.getElementsByTagName("xmlEntrada").item(0).getTextContent());
        assertEquals(1, xml.getElementsByTagName("nomeRazaoSocial10").getLength());
        assertEquals("Pessoa Teste Alterada", xml.getElementsByTagName("nomeRazaoSocial10").item(0).getTextContent());
        assertEquals("2000000000",
                xml.getElementsByTagName("percentualComissaoCalculoPremio06").item(0).getTextContent());
    }
}
