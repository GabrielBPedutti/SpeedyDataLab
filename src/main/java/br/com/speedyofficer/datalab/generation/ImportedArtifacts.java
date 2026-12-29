package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.Synthetic;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static br.com.speedyofficer.datalab.generation.ImportedValues.erroDeValidacao;
import static br.com.speedyofficer.datalab.generation.ImportedValues.map;
import static br.com.speedyofficer.datalab.generation.ImportedValues.normalizarValorImportado;
import static br.com.speedyofficer.datalab.generation.ImportedValues.obterTexto;
import static br.com.speedyofficer.datalab.generation.ImportedValues.unirChaves;
import static br.com.speedyofficer.datalab.model.Model.Artifact;
import static br.com.speedyofficer.datalab.model.Model.MovementSpec;
import static br.com.speedyofficer.datalab.model.Model.Mutation;
import static br.com.speedyofficer.datalab.model.Model.ScenarioBundle;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;
import static br.com.speedyofficer.datalab.model.Model.Step;

/** Regenerates reviewed imports by changing approved literal intervals only. */
public final class ImportedArtifacts {

    private final Catalog catalogoDeContratos;
    private static final String ORIGENS_DE_ARTEFATOS = "__sourceArtifacts", OPCOES_ORIGINAIS = "__sourceOptions";
    private static final Set<String> CAMPOS_EDITAVEIS = Set.of("plate", "chassis", "personType", "document",
            "policyNumber",
            "branch", "portfolio", "premiumCents", "installments", "paymentCode", "startDate", "endDate", "effectDate",
            "proposal", "materialLimitCents", "bodilyLimitCents", "commissionBasisPoints");

    public ImportedArtifacts(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    public static boolean hasSources(ScenarioSpec spec) {
        return spec.journey().stream().anyMatch(passo -> passo.options().containsKey(ORIGENS_DE_ARTEFATOS));
    }

    public ScenarioBundle generate(ScenarioSpec spec) {
        var editor = new ImportedArtifactEditor(catalogoDeContratos);
        // Gere a jornada de apoio com as opções necessárias para resolver referências.
        var itensLimpos = new ArrayList<MovementSpec>();
        for (MovementSpec item : spec.journey()) {
            var opcoes = new LinkedHashMap<>(item.options());
            opcoes.keySet().removeIf(chave -> chave.startsWith("__"));
            if (item.options().containsKey(ORIGENS_DE_ARTEFATOS)) {
                editor.obterAlteracoesDeCorretagem(item);
                if (item.options().containsKey("__sourceChannel")
                        && !item.channel().equals(item.options().get("__sourceChannel"))
                        || item.options().containsKey("__sourceProfile")
                                && !item.profile().equals(item.options().get("__sourceProfile"))
                        || item.options().containsKey("__sourceMovement")
                                && !item.movement().equals(item.options().get("__sourceMovement"))) {
                    throw erroDeValidacao("Alteracao de canal, cobertura ou movimento exige nova massa");
                }
                opcoes.keySet()
                        .retainAll(Set.of("branch", "portfolio", "policyNumber", "proposal", "existingPolicy",
                                "includePolicyReturn", "personType", "document"));
            }
            itensLimpos.add(
                    new MovementSpec(item.id(), item.movement(), item.channel(), item.profile(), item.referenceStep(),
                            opcoes, item.options().containsKey(ORIGENS_DE_ARTEFATOS) ? Map.of() : item.overrides(),
                                    List.of()));
        }

        var limpo = new ScenarioSpec(spec.product(), spec.channel(), spec.profile(), spec.movements(), spec.seed(),
                spec.referenceDate(), spec.isolated(), spec.options(), spec.overrides(), List.of(), itensLimpos);
        var payloads = new BasePayloads(catalogoDeContratos);
        ScenarioBundle base = limpo.journey().isEmpty() ? new LegacyScenarioGenerator(catalogoDeContratos,
                payloads).gerarCenario(limpo)
                : new JourneyGenerator(catalogoDeContratos, payloads).gerarCenario(limpo);
        var artefatos = new ArrayList<Artifact>();
        var passos = new ArrayList<Step>();
        var terminal = new HashMap<String, String>();
        String anterior = null;

        for (MovementSpec item : spec.journey()) {
            List<Map<String, Object>> modelos = obterModelos(item);
            var dependencias = new ArrayList<String>();
            if (anterior != null) {
                dependencias.add(anterior);
            }
            if (item.referenceStep() != null && terminal.containsKey(item.referenceStep())
                    && !dependencias.contains(terminal.get(item.referenceStep()))) {
                dependencias.add(terminal.get(item.referenceStep()));
            }
            if (modelos.isEmpty()) {
                for (Step passo : base.steps()) {
                    if (passo.id().startsWith(item.id() + "-")) {
                        for (String nome : passo.artifacts()) {
                            artefatos.add(base.artifacts()
                                    .stream()
                                    .filter(artefato -> artefato.name().equals(nome))
                                    .findFirst()
                                    .orElseThrow());
                        }
                        passos.add(new Step(passo.id(), passo.movement(), List.copyOf(dependencias), passo.artifacts(),
                                passo.expectation()));
                        dependencias = new ArrayList<>(List.of(passo.id()));
                        anterior = passo.id();
                    }
                }
            } else {
                Map<String, Object> referencia = map(item.options().get(OPCOES_ORIGINAIS));
                var alterado = new HashSet<String>();
                Map<String, Object> edicoesCorretora = editor.obterAlteracoesDeCorretagem(item);
                var camposCorretoraTratados = new HashSet<String>();

                for (String chave : unirChaves(item.options().keySet(), referencia.keySet())) {
                    if (!chave.startsWith("__")
                            && !Objects.equals(normalizarValorImportado(item.options().get(chave)),
                                normalizarValorImportado(referencia.get(chave)))) {
                        alterado.add(chave);
                    }
                }

                for (String chave : alterado) {
                    if (!CAMPOS_EDITAVEIS.contains(chave)) {
                        throw erroDeValidacao("Alteracao importada sem mapeamento: " + chave);
                    }
                }

                int indice = 0;
                var tratados = new HashSet<String>();

                for (var modelo : modelos) {
                    String formato = obterTexto(modelo, "format"), codificacao = obterTexto(modelo, "encoding"),
                            direcao = obterTexto(modelo, "direction");
                    Charset charsetArtefato = Charset.forName(codificacao);
                    byte[] bytes = Base64.getDecoder().decode(obterTexto(modelo, "contentBase64"));
                    var opcoesEdicao = new LinkedHashMap<>(item.options());
                    opcoesEdicao.put("__coBrokerEdits", edicoesCorretora);
                    if (!alterado.isEmpty() || !edicoesCorretora.isEmpty()) {
                        bytes = editor.editarArtefato(bytes, charsetArtefato, formato, modelo, opcoesEdicao, referencia,
                                alterado, tratados);
                    }
                    if (formato.equals("XML")) {
                        camposCorretoraTratados.addAll(edicoesCorretora.keySet());
                    }

                    String identificador = item.id() + "-" + String.format("%02d", ++indice), nome = identificador
                            + "-importado."
                            + (formato.equals("XML") ? "xml" : formato.equals("JSON") ? "json" : "txt");
                    byte[] mutado = bytes;
                    var aplicado = new ArrayList<Mutation>();

                    for (Mutation mutacao : concatenarMutacoes(spec.mutations(), item.mutations())) {
                        if (MutationEngine.definition(mutacao.id()).formats().contains("JOURNEY")) {
                            throw erroDeValidacao("Mutacao de jornada importada exige mapeamento explicito");
                        }
                        if (MutationEngine.definition(mutacao.id()).formats().contains(formato)
                                && (mutacao.artifact() == null || mutacao.artifact().equals(item.id())
                                        || mutacao.artifact().equals(nome))) {
                            mutado = new MutationEngine().apply(mutado, formato, charsetArtefato, mutacao);
                            aplicado.add(mutacao);
                        }
                    }
                    artefatos.add(new Artifact(nome, item.movement(), direcao, formato, codificacao,
                            Synthetic.hash(mutado), Synthetic.hash(bytes), Base64.getEncoder().encodeToString(mutado),
                            Base64.getEncoder().encodeToString(bytes), List.copyOf(aplicado)));
                    passos.add(
                            new Step(identificador, item.movement(), List.copyOf(dependencias), List.of(nome),
                                    "VERIFY_PERSISTED_STATE"));
                    dependencias = new ArrayList<>(List.of(identificador));
                    anterior = identificador;
                }
                validarCamposTratados(alterado, tratados);
                if (!camposCorretoraTratados.containsAll(edicoesCorretora.keySet())) {
                    throw erroDeValidacao("Co-corretor importado exige proposta XML");
                }
            }
            if (anterior != null) {
                terminal.put(item.id(), anterior);
            }
        }

        try {
            return new ScenarioBundle(
                    Synthetic.hash(Catalog.JSON.writeValueAsBytes(Map.of("spec", spec, "catalog",
                            catalogoDeContratos.hash())))
                            .substring(0, 24),
                    spec, base.resolved(), List.copyOf(passos), List.copyOf(artefatos), base.warnings(),
                            catalogoDeContratos.hash());
        } catch (Exception excecao) {
            throw erroDeValidacao("Falha montando cenario importado");
        }
    }

    private static void validarCamposTratados(Set<String> alterado, Set<String> tratados) {
        for (String chave : alterado) {
            if (!tratados.contains(chave)) {
                throw erroDeValidacao("Campo alterado ausente ou sem mapeamento no artefato: " + chave);
            }
        }
    }

    private static List<Map<String, Object>> obterModelos(MovementSpec item) {
        Object valor = item.options().get(ORIGENS_DE_ARTEFATOS);
        if (valor == null) {
            return List.of();
        }
        if (!(valor instanceof List<?> lista) || lista.isEmpty()) {
            throw erroDeValidacao("Artefatos de origem invalidos");
        }

        return lista.stream().map(ImportedValues::map).toList();
    }

    private static List<Mutation> concatenarMutacoes(List<Mutation> primeirasMutacoes, List<Mutation> outrasMutacoes) {
        var resultado = new ArrayList<>(primeirasMutacoes);
        resultado.addAll(outrasMutacoes);
        return resultado;
    }

}
