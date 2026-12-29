package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.Synthetic;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static br.com.speedyofficer.datalab.model.Model.Artifact;
import static br.com.speedyofficer.datalab.model.Model.Mutation;
import static br.com.speedyofficer.datalab.model.Model.ScenarioBundle;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;
import static br.com.speedyofficer.datalab.model.Model.Step;

final class LegacyScenarioGenerator {

    private final Catalog catalogoDeContratos;
    private final BasePayloads geradorDeConteudos;

    LegacyScenarioGenerator(Catalog catalogo, BasePayloads conteudos) {
        this.catalogoDeContratos = catalogo;
        this.geradorDeConteudos = conteudos;
    }

    ScenarioBundle gerarCenario(ScenarioSpec especificacao) {
        JsonNode produto = catalogoDeContratos.product(especificacao.product());
        if (!PayloadConventions.contemOpcao(produto.path("channels"), especificacao.channel())) {
            throw new IllegalArgumentException("Canal indisponivel para " + especificacao.product());
        }
        if (!PayloadConventions.contemOpcao(produto.path("profiles"), especificacao.profile())) {
            throw new IllegalArgumentException("Perfil indisponivel");
        }

        for (String movimento : especificacao.movements()) {
            if (!PayloadConventions.contemOpcao(produto.path("movements"), movimento)) {
                throw new IllegalArgumentException("Movimento indisponivel: " + movimento);
            }
        }
        if (especificacao.channel().equals("JSON") && especificacao.movements()
                .stream()
                .anyMatch(movimento -> !List.of("COTACAO", "CRIVO", "EMISSAO", "VISTORIA").contains(movimento))) {
            throw new IllegalArgumentException("Movimento exige continuidade batch");
        }

        List<String> sequencia = new ArrayList<>();
        if (!especificacao.isolated()) {
            if (especificacao.channel().equals("JSON") && !especificacao.movements().contains("COTACAO")
                    && especificacao.movements().stream().anyMatch(movimento -> !movimento.equals("COTACAO"))) {
                sequencia.add("COTACAO");
            }
            if (!especificacao.channel().equals("JSON") && !especificacao.movements().contains("EMISSAO")
                    && especificacao.movements().stream().anyMatch(movimento -> !movimento.equals("EMISSAO")
                        && !movimento.equals("RECUSA"))) {
                sequencia.add("EMISSAO");
            }
        }

        for (String movimento : especificacao.movements()) {
            sequencia.add(movimento);
        }
        if (especificacao.isolated() && sequencia.stream().anyMatch(movimento -> !List.of("EMISSAO", "COTACAO")
                .contains(movimento))
                && !especificacao.options().containsKey("existingPolicy")) {
            throw new IllegalArgumentException("Movimento isolado exige options.existingPolicy");
        }

        for (Mutation mutacaoDoCenario : especificacao.mutations()) {
            var definicao = MutationEngine.definition(mutacaoDoCenario.id());
            if (!definicao.formats().contains("JOURNEY") && !definicao.formats().contains(especificacao.channel())) {
                throw new IllegalArgumentException("Mutacao incompativel: " + definicao.id());
            }
            if (definicao.formats().contains("JOURNEY")) {
                switch (definicao.id()) {
                    case "MOVEMENT_DUPLICATE":
                        sequencia.add(sequencia.get(sequencia.size() - 1));
                        break;
                    case "MOVEMENT_REORDER":
                        Collections.reverse(sequencia);
                        break;
                    case "PREREQUISITE_MISSING":
                        if (sequencia.size() < 2) {
                            throw new IllegalArgumentException("Jornada sem pre-condicao removivel");
                        }
                        sequencia.remove(0);
                        break;
                }
            }
        }

        Synthetic aleatorio = new Synthetic(especificacao.seed());
        Map<String, Object> resolvido = geradorDeConteudos.montarIdentidade(especificacao, aleatorio);
        List<Artifact> artefatos = new ArrayList<>();
        List<Step> passos = new ArrayList<>();
        int indice = 0;
        String anterior = null;

        for (String movimentoDeclarado : sequencia) {
            String identificadorPasso = String.format("%02d", ++indice);
            List<String> nomes = new ArrayList<>();
            if (movimentoDeclarado.equals("RENOVACAO")) {
                resolvido.put("previousPolicy", resolvido.get("policyFull"));
                resolvido.put("proposal", "8" + aleatorio.digits("renewal:" + identificadorPasso + ":proposal", 11));
                resolvido.put("policyNumber", aleatorio.digits("renewal:" + identificadorPasso + ":policy", 6));
                resolvido.put("policyFull", "04." + resolvido.get("branch") + ".904." + resolvido.get("policyNumber"));
                resolvido.put("startDate", especificacao.referenceDate().plusYears(1).toString());
                resolvido.put("endDate", especificacao.referenceDate().plusYears(2).toString());
            }
            resolvido.put(identificadorPasso + ".identity",
                    new LinkedHashMap<>(resolvido.entrySet()
                            .stream()
                            .filter(itemDoMapa -> !itemDoMapa.getKey().contains("."))
                            .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                                    (artefato, artefatoCorrespondente) -> artefato, LinkedHashMap::new))));
            if (especificacao.channel().equals("JSON")) {
                String contrato = switch (movimentoDeclarado) {
                    case "COTACAO" -> "CotacaoRequest";
                    case "CRIVO" -> "CrivoRequest";
                    case "VISTORIA" -> "VistoriaRequest";
                    default -> "PropostaRequest";
                };
                Map<String, Object> dados = geradorDeConteudos.montarCamposJson(contrato, especificacao, resolvido,
                        movimentoDeclarado);
                resolvido.put(identificadorPasso + ".payload", dados);
                nomes.add(ArtifactWriter.adicionarArtefato(artefatos, identificadorPasso + "-"
                        + movimentoDeclarado.toLowerCase(Locale.ROOT) + ".json",
                        movimentoDeclarado, "JAVA", "JSON", StandardCharsets.UTF_8, ArtifactWriter.obterBytes(dados),
                                especificacao));
            } else {
                if (movimentoDeclarado.equals("EMISSAO") && especificacao.channel().equals("XML")) {
                    Map<String, Object> dados = geradorDeConteudos.montarCamposJson("PropostaRequest", especificacao,
                            resolvido,
                            movimentoDeclarado);
                    resolvido.put(identificadorPasso + ".payload", dados);
                    nomes.add(ArtifactWriter.adicionarArtefato(artefatos, identificadorPasso + "-emissao.xml",
                            movimentoDeclarado,
                            "SOAP", "XML",
                            StandardCharsets.UTF_8, geradorDeConteudos.montarSoap(dados,
                                    especificacao).getBytes(StandardCharsets.UTF_8), especificacao));
                } else if (movimentoDeclarado.equals("EMISSAO")) {
                    nomes.add(
                            ArtifactWriter.adicionarArtefato(artefatos,
                                    "Envio_Emissao_Proposta_Std_Auto_" + resolvido.get("proposal") + "_"
                                            + identificadorPasso
                                            + ".txt",
                                    movimentoDeclarado, "IDA", "BATCH", PayloadConventions.obterCodificacao(especificacao),
                                    geradorDeConteudos.montarRegistroBatch(catalogoDeContratos.layoutFor(especificacao.product(), movimentoDeclarado,
                                            "IDA"), movimentoDeclarado, especificacao,
                                            resolvido),
                                    especificacao));
                }
                if (!movimentoDeclarado.equals("EMISSAO") || !especificacao.isolated()) {
                    String layout = catalogoDeContratos.layoutFor(especificacao.product(), movimentoDeclarado, "VOLTA");
                    String tipo = switch (movimentoDeclarado) {
                        case "PARCELA" -> "COBR_P2";
                        case "COMISSAO" -> "COMISS_C4";
                        case "RECUSA" -> "DEV";
                        default -> "DOC";
                    };
                    nomes.add(ArtifactWriter.adicionarArtefato(artefatos,
                            "hdi2std_" + tipo + "_" + resolvido.get("policyNumber") + "_" + identificadorPasso
                                    + ".txt", movimentoDeclarado,
                            "VOLTA", "BATCH", PayloadConventions.obterCodificacao(especificacao),
                            geradorDeConteudos.montarRegistroBatch(layout, movimentoDeclarado, especificacao,
                                    resolvido), especificacao));
                }
            }
            passos.add(new Step(identificadorPasso, movimentoDeclarado, anterior == null ? List.of()
                    : List.of(anterior), nomes,
                    "VERIFY_PERSISTED_STATE"));
            anterior = identificadorPasso;
        }

        for (Mutation mutacao : especificacao.mutations()) {
            if (!MutationEngine.definition(mutacao.id()).formats().contains("JOURNEY")
                    && artefatos.stream().noneMatch(artefato -> artefato.mutations().contains(mutacao))) {
                throw new IllegalArgumentException("Nenhum artefato corresponde a mutacao " + mutacao.id());
            }
        }

        try {
            String identificador = Synthetic
                    .hash(Catalog.JSON
                            .writeValueAsBytes(new TreeMap<>(Map.of("spec", especificacao, "catalog",
                                catalogoDeContratos.hash()))))
                    .substring(0, 24);
            return new ScenarioBundle(identificador, especificacao, resolvido, List.copyOf(passos),
                    List.copyOf(artefatos), List.of(
                    "Validacao estatica do contrato; aceite de negocio exige execucao e verificacao no ambiente.",
                    "Retornos simulados e bindings reais devem ser configurados no perfil de ambiente."),
                    catalogoDeContratos.hash());
        } catch (IOException excecao) {
            throw new IllegalStateException(excecao);
        }
    }
}
