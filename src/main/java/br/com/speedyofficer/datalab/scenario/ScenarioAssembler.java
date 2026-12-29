package br.com.speedyofficer.datalab.scenario;

import br.com.speedyofficer.datalab.scenario.ScenarioPayloadParser.Item;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static br.com.speedyofficer.datalab.model.Model.MovementSpec;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;
import static br.com.speedyofficer.datalab.scenario.ScenarioErrors.erroDeValidacao;

/** Links the decoded requests and returns into an ordered journey. */
final class ScenarioAssembler {

    private ScenarioAssembler() {
    }

    static ScenarioSpec montarCenario(List<Item> itens, long semente, LocalDate referencia, LocalDate dataPadrao) {
        if (itens.isEmpty()) {
            throw erroDeValidacao("Nenhum movimento identificado");
        }

        String produto = itens.get(0).product();
        var jornada = new ArrayList<MovementSpec>();
        var politicas = new HashMap<String, String>();
        var requisicoes = new HashMap<String, Integer>();
        String ativo = null;

        for (Item item : itens) {
            if (!produto.equals(item.product())) {
                throw erroDeValidacao("Massa mistura produtos");
            }

            var opcoes = new LinkedHashMap<>(item.options());
            var personalizacoes = new LinkedHashMap<>(item.overrides());
            String proposta = String.valueOf(opcoes.getOrDefault("proposal", "")).replaceFirst("^0+(?!$)", "");
            Integer correspondente = requisicoes.get(proposta);

            // Quando não há proposta no retorno, os campos centrais precisam apontar para um único pedido.
            if (item.returned() && item.movement().equals("EMISSAO") && correspondente == null) {
                var candidatos = new HashSet<Integer>();
                for (int candidato : requisicoes.values()) {
                    if (temDadosCentraisCompativeis(jornada.get(candidato).options(), opcoes)) {
                        candidatos.add(candidato);
                    }
                }
                if (candidatos.size() > 1) {
                    throw erroDeValidacao("DOC sem proposta inequivoca entre os pedidos anteriores");
                }
                if (candidatos.size() == 1) {
                    correspondente = candidatos.iterator().next();
                }
            }

            // O DOC complementa a ocorrência de emissão já inserida na jornada.
            if (item.returned() && item.movement().equals("EMISSAO") && correspondente != null) {
                int indiceCorrespondente = correspondente;
                MovementSpec anterior = jornada.get(indiceCorrespondente);
                if (Boolean.TRUE.equals(anterior.options().get("includePolicyReturn"))) {
                    throw erroDeValidacao("Mais de um DOC para a mesma proposta");
                }

                for (String chave : List.of("premiumCents", "installments", "personType", "document", "startDate",
                        "endDate", "plate", "chassis")) {
                    if (opcoes.containsKey(chave) && anterior.options().containsKey(chave)
                            && !opcoes.get(chave).toString().equals(anterior.options().get(chave).toString())) {
                        throw erroDeValidacao("Proposta e DOC contradizem o campo " + chave);
                    }
                }

                var arquivosOrigem = new ArrayList<Object>();
                arquivosOrigem.addAll((List<?>) anterior.options().get("__sourceArtifacts"));
                arquivosOrigem.addAll((List<?>) opcoes.get("__sourceArtifacts"));
                var mesclado = new LinkedHashMap<>(anterior.options());
                mesclado.putAll(opcoes);
                mesclado.put("__sourceArtifacts", arquivosOrigem);
                mesclado.remove("__referenceDate");
                if (anterior.options().containsKey("proposal")) {
                    mesclado.put("proposal", anterior.options().get("proposal"));
                }
                mesclado.put("includePolicyReturn", true);
                var todos = new LinkedHashMap<>(anterior.overrides());
                todos.putAll(personalizacoes);
                requisicoes.values().removeIf(valor -> valor == indiceCorrespondente);
                jornada.set(indiceCorrespondente, new MovementSpec(anterior.id(), anterior.movement(),
                        anterior.channel(), anterior.profile(),
                        anterior.referenceStep(), mesclado, todos, List.of()));
                politicas.put(obterApolice(mesclado), anterior.id());
                ativo = anterior.id();
                continue;
            }

            String identificador = item.step() != null && item.step().matches("[A-Za-z][A-Za-z0-9_-]{0,39}")
                    ? item.step().replaceFirst("-0[12]$", "")
                    : "importado-" + (jornada.size() + 1);
            if (jornada.stream().anyMatch(passo -> passo.id().equals(identificador))) {
                throw erroDeValidacao("Passos repetidos sem identificacao de ocorrencia independente");
            }

            String origem = null;
            if (!List.of("EMISSAO", "COTACAO", "CRIVO", "VISTORIA", "RECUSA").contains(item.movement())) {
                String apoliceAnterior = item.movement().equals("RENOVACAO") ? item.previousPolicy()
                        : obterApolice(opcoes);
                origem = politicas.get(apoliceAnterior);
                if (origem == null) {
                    if (apoliceAnterior.isBlank()) {
                        throw erroDeValidacao("Movimento sem apolice de referencia");
                    }
                    opcoes.put("existingPolicy", apoliceAnterior);
                }
            }
            if (item.movement().equals("EMISSAO") && !item.returned()) {
                opcoes.put("includePolicyReturn", false);
                if (!proposta.isBlank() && requisicoes.put(proposta, jornada.size()) != null) {
                    throw erroDeValidacao("Propostas repetidas sem vinculo inequivoco com os DOCs");
                }
            }

            Object dataTransporte = opcoes.remove("__referenceDate");
            if (referencia == null && dataTransporte != null) {
                referencia = LocalDate.parse(dataTransporte.toString());
            }
            if (referencia == null && opcoes.containsKey("startDate")) {
                referencia = LocalDate.parse(opcoes.get("startDate").toString());
            }
            if (referencia == null) {
                referencia = dataPadrao;
            }
            if (referencia == null) {
                throw erroDeValidacao("Massa sem data de referencia identificavel");
            }

            var ocorrencia = new MovementSpec(identificador, item.movement(), item.channel(), item.profile(), origem,
                    opcoes,
                    personalizacoes, List.of());
            jornada.add(ocorrencia);
            if (List.of("EMISSAO", "RENOVACAO", "ENDOSSO").contains(item.movement()) && !obterApolice(opcoes).isBlank()) {
                politicas.put(obterApolice(opcoes), identificador);
                ativo = identificador;
            }
        }

        // Registre as opções importadas para distinguir edições posteriores dos valores de origem.
        for (int indice = 0; indice < jornada.size(); indice++) {
            var item = jornada.get(indice);
            var opcoes = new LinkedHashMap<>(item.options());
            var opcoesDeReferencia = new LinkedHashMap<>(opcoes);
            opcoesDeReferencia.keySet().removeIf(chave -> chave.startsWith("__"));
            opcoes.put("__sourceOptions", opcoesDeReferencia);
            opcoes.put("__sourceOverrides", new LinkedHashMap<>(item.overrides()));
            opcoes.put("__sourceChannel", item.channel());
            opcoes.put("__sourceProfile", item.profile());
            opcoes.put("__sourceMovement", item.movement());
            jornada.set(indice, new MovementSpec(item.id(), item.movement(), item.channel(), item.profile(),
                    item.referenceStep(), opcoes, item.overrides(), item.mutations()));
        }

        var primeiro = jornada.get(0);
        return new ScenarioSpec(produto, primeiro.channel(), primeiro.profile(),
                jornada.stream().map(MovementSpec::movement).toList(), semente, referencia, false, Map.of(), Map.of(),
                List.of(), jornada);
    }

    private static boolean temDadosCentraisCompativeis(Map<String, Object> requisicao, Map<String, Object> retornado) {
        if (!requisicao.containsKey("premiumCents") || !retornado.containsKey("premiumCents")
                || !requisicao.get("premiumCents").toString().equals(retornado.get("premiumCents").toString())) {
            return false;
        }

        for (String chave : List.of("installments", "personType", "document", "startDate", "endDate", "plate",
                "chassis")) {
            if (requisicao.containsKey(chave) && retornado.containsKey(chave)
                    && !requisicao.get(chave).toString().equals(retornado.get(chave).toString())) {
                return false;
            }
        }

        return true;
    }

    private static String obterApolice(Map<String, Object> opcoes) {
        return opcoes.containsKey("policyNumber")
                ? "04." + opcoes.getOrDefault("branch", "001") + "." + opcoes.getOrDefault("portfolio", "904") + "."
                        + opcoes.get("policyNumber")
                : "";
    }
}
