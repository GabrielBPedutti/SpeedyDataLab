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

    ScenarioSpec spec(String produto, String movimento, String canal, Map<String, Object> opcoes,
            Map<String, Object> personalizacoes) {
        var item = new MovementSpec("caso", movimento, canal, produto.equals("SA") ? "RCF" : "PADRAO", null, opcoes,
                personalizacoes, List.of());
        return new ScenarioSpec(produto, canal, item.profile(), List.of(movimento), 1589, LocalDate.of(2026, 10, 5),
                false, Map.of(), Map.of(), List.of(), List.of(item));
    }

    @Test
    void quoteControlsReachJsonWithSourceScalesForEveryJavaProduct() throws Exception {
        for (String produto : List.of("ACHDI", "ACSA", "ACAllianz", "ACZurich")) {
            String reserva = catalog.fields("CotacaoRequest")
                    .stream()
                    .filter(campoCatalogo -> campoCatalogo.path("name").asText().equals("CoberturaCarroReserva"))
                    .findFirst()
                    .orElseThrow()
                    .path("allowedValues")
                    .get(0)
                    .asText();
            var personalizacoes = Map.<String, Object>of("request.CotacaoRequest.CoberturaCarroReserva", reserva,
                    "request.CotacaoRequest.DiasCarroReserva", 7, "request.CotacaoRequest.DanosMorais", 123456,
                    "request.CotacaoRequest.ValorAppMorte", 78900, "request.CotacaoRequest.PercentualFipe", "110");
            var pacote = new Generator(catalog).generate(spec(produto, "COTACAO", "JSON",
                    Map.of("commissionBasisPoints", 2000, "materialLimitCents", 25000000, "bodilyLimitCents", 35000000),
                    personalizacoes));
            var json = Catalog.JSON.readTree(Base64.getDecoder().decode(pacote.artifacts().get(0).contentBase64()));
            assertEquals(2000, json.path("PercentualComissao").asLong());
            assertEquals(25000000, json.path("DanosMateriais").asLong());
            assertEquals(35000000, json.path("DanosCorporais").asLong());
            assertEquals(reserva, json.path("CoberturaCarroReserva").asText());
            assertEquals(7, json.path("DiasCarroReserva").asInt());
            assertEquals(123456, json.path("DanosMorais").asLong());
            assertEquals(78900, json.path("ValorAppMorte").asLong());
            assertEquals("110", json.path("PercentualFipe").asText());
            assertFalse(json.has("codCorretorSusepDemais28"));
        }
    }

    @Test
    void importedQuotationHydratesAndEditsCommissionAndLimitsLiterally() throws Exception {
        var gerado = new Generator(catalog)
                .generate(
                        spec("ACHDI", "COTACAO", "JSON",
                                Map.of("commissionBasisPoints", 2000, "materialLimitCents", 25000000,
                                        "bodilyLimitCents", 35000000),
                                Map.of()))
                .artifacts()
                .get(0);
        var carregado = new ScenarioImport(catalog)
                .load(new ScenarioImport.Request(
                        List.of(new MassaImporter.FileInput("cotacao.json", gerado.contentBase64())), null, "ACHDI"))
                .spec();
        var anterior = carregado.journey().get(0);
        assertEquals(2000L, Long.parseLong(anterior.options().get("commissionBasisPoints").toString()));
        assertEquals(25000000L, Long.parseLong(anterior.options().get("materialLimitCents").toString()));
        var opcoes = new LinkedHashMap<>(anterior.options());
        opcoes.put("commissionBasisPoints", 2500);
        opcoes.put("materialLimitCents", 26000000);
        var editado = new MovementSpec(anterior.id(), anterior.movement(), anterior.channel(), anterior.profile(),
                anterior.referenceStep(),
                opcoes, anterior.overrides(), List.of());
        var alterado = new ScenarioSpec(carregado.product(), carregado.channel(), carregado.profile(),
                carregado.movements(),
                carregado.seed(), carregado.referenceDate(), false, Map.of(), Map.of(), List.of(), List.of(editado));
        String antes = new String(Base64.getDecoder()
                .decode(((Map<?, ?>) ((List<?>) anterior.options().get("__sourceArtifacts")).get(0)).get("contentBase64")
                        .toString()),
                java.nio.charset.StandardCharsets.UTF_8);
        String depois = new String(
                Base64.getDecoder().decode(new Generator(catalog).generate(alterado).artifacts().get(0).contentBase64()),
                java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(antes.replace("\"PercentualComissao\":2000", "\"PercentualComissao\":2500")
                .replace("\"DanosMateriais\":25000000", "\"DanosMateriais\":26000000"), depois);
    }

    @Test
    void xmlOverridesDoNotDuplicateDtoAliasTags() throws Exception {
        var artefato = new Generator(catalog).generate(
                spec("SA", "EMISSAO", "XML", Map.of("includePolicyReturn", false, "commissionBasisPoints", 2000),
                        Map.of("xml.nomeRazaoSocial10", "Pessoa Teste Alterada")))
                .artifacts()
                .get(0);
        var soap = ExportContracts.parse(new String(Base64.getDecoder().decode(artefato.contentBase64()),
                java.nio.charset.StandardCharsets.UTF_8));
        var xml = ExportContracts.parse(soap.getElementsByTagName("xmlEntrada").item(0).getTextContent());
        assertEquals(1, xml.getElementsByTagName("nomeRazaoSocial10").getLength());
        assertEquals("Pessoa Teste Alterada", xml.getElementsByTagName("nomeRazaoSocial10").item(0).getTextContent());
        assertEquals("2000000000",
                xml.getElementsByTagName("percentualComissaoCalculoPremio06").item(0).getTextContent());
    }
}
