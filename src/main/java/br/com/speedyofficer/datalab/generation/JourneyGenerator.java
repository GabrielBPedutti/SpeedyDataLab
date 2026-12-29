package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.identity.TaxDocument;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static br.com.speedyofficer.datalab.model.Model.Artifact;
import static br.com.speedyofficer.datalab.model.Model.MovementSpec;
import static br.com.speedyofficer.datalab.model.Model.Mutation;
import static br.com.speedyofficer.datalab.model.Model.ScenarioBundle;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;
import static br.com.speedyofficer.datalab.model.Model.Step;

/** Explicit occurrence order; no deduplication or implicit insertion of movements. */
final class JourneyGenerator {

    private final Catalog catalogoDeContratos;
    private final BasePayloads geradorDeConteudos;

    JourneyGenerator(Catalog catalogo, BasePayloads conteudos) {
        this.catalogoDeContratos = catalogo;
        this.geradorDeConteudos = conteudos;
    }

    ScenarioBundle gerarCenario(ScenarioSpec especificacao) {
        if (especificacao.journey().size() > 100) {
            throw new IllegalArgumentException("Jornada limitada a 100 ocorrencias");
        }

        List<Artifact> artefatos = new ArrayList<>();
        List<Step> passos = new ArrayList<>();
        Map<String, Object> resolvido = new LinkedHashMap<>();
        Map<String, Map<String, Object>> estados = new LinkedHashMap<>();
        Map<String, String> passosTerminais = new HashMap<>();
        Set<String> identificadores = new HashSet<>(), apolicesUsadas = new HashSet<>();
        Map<String, Object> identidadeAtiva = null;
        String identificadorAtivo = null, anterior = null;
        List<String> avisos = new ArrayList<>();

        for (MovementSpec ocorrencia : especificacao.journey()) {
            int inicioArtefatos = artefatos.size();
            if (!identificadores.add(ocorrencia.id())) {
                throw new IllegalArgumentException("Ocorrencia duplicada: " + ocorrencia.id());
            }

            String movimento = ocorrencia.movement();
            String canal = ocorrencia.channel() == null ? especificacao.channel() : ocorrencia.channel();
            String perfil = ocorrencia.profile() == null ? especificacao.profile() : ocorrencia.profile();
            JsonNode produto = catalogoDeContratos.product(especificacao.product());
            if (!contemValor(produto.path("movements"), movimento) || !contemValor(produto.path("channels"), canal)
                    || !contemValor(produto.path("profiles"), perfil)) {
                throw new IllegalArgumentException(ocorrencia.id() + ": movimento, canal ou perfil indisponivel");
            }

            boolean canalJson = canal.equals("JSON");
            if (canalJson && !List.of("EMISSAO", "COTACAO", "CRIVO", "VISTORIA").contains(movimento)) {
                throw new IllegalArgumentException(ocorrencia.id() + ": movimento exige BATCH");
            }
            if (!canalJson && List.of("COTACAO", "CRIVO", "VISTORIA").contains(movimento)) {
                throw new IllegalArgumentException(ocorrencia.id() + ": movimento exige JSON");
            }
            if (canal.equals("XML") && !movimento.equals("EMISSAO")) {
                throw new IllegalArgumentException(
                        ocorrencia.id() + ": XML disponivel para emissao; continuidade exige BATCH");
            }

            Map<String, Object> opcoes = new TreeMap<>(especificacao.options());
            opcoes.putAll(ocorrencia.options());
            opcoes.put("identitySeed", especificacao.seed());
            Map<String, Object> personalizacoes = new TreeMap<>(especificacao.overrides());
            personalizacoes.putAll(ocorrencia.overrides());
            aplicarPersonalizacoesCanonicas(opcoes, personalizacoes, especificacao.product());

            // A ocorrência pode herdar a apólice ativa ou indicar outra referência da jornada.
            Map<String, Object> origem = identidadeAtiva;
            String identificadorOrigem = identificadorAtivo;
            if (ocorrencia.referenceStep() != null && !ocorrencia.referenceStep().isBlank()) {
                origem = estados.get(ocorrencia.referenceStep());
                identificadorOrigem = ocorrencia.referenceStep();
                if (origem == null) {
                    throw new IllegalArgumentException(
                            ocorrencia.id() + ": referencia deve apontar para uma ocorrencia anterior existente");
                }
            }
            if (opcoes.containsKey("existingPolicy") && !opcoes.get("existingPolicy").toString().isBlank()) {
                origem = new LinkedHashMap<>(geradorDeConteudos.montarIdentidade(
                        montarEspecificacaoLocal(especificacao, canal, perfil, opcoes, Map.of(), List.of()),
                        new Synthetic(especificacao.seed())));
                String completo = opcoes.get("existingPolicy").toString();
                String[] partes = completo.split("\\.");
                if (partes.length != 4 || !partes[0].equals("04") || !partes[1].matches("\\d{3}")
                        || !partes[2].matches("\\d{3}") || !partes[3].matches("\\d{6}")) {
                    throw new IllegalArgumentException(ocorrencia.id()
                            + ": referencia completa exige 04.sucursal.carteira.apolice (3/3/6 digitos)");
                }
                origem.put("branch", partes[1]);
                origem.put("portfolio", partes[2]);
                origem.put("policyNumber", partes[3]);
                origem.put("policyFull", completo);
                origem.put("cancelled", false);
                identificadorOrigem = null;
            }

            boolean requerApolice = !canalJson && !List.of("EMISSAO", "RECUSA").contains(movimento);
            if (requerApolice && (origem == null
                    || !Boolean.TRUE.equals(origem.get("policyReady")) && !opcoes.containsKey("existingPolicy"))) {
                throw new IllegalArgumentException(ocorrencia.id()
                        + ": adicione emissao/apolice anterior ou informe referencia existente completa");
            }
            if (requerApolice && Boolean.TRUE.equals(origem.get("cancelled"))) {
                throw new IllegalArgumentException(
                        ocorrencia.id() + ": apolice cancelada; selecione outra referencia ou use mutacao de jornada");
            }

            Synthetic aleatorio = new Synthetic(especificacao.seed());
            Map<String, Object> identidade = origem == null
                    ? geradorDeConteudos.montarIdentidade(montarEspecificacaoLocal(especificacao, canal, perfil,
                        opcoes, Map.of(),
                        List.of()), aleatorio)
                    : new LinkedHashMap<>(origem);
            String apoliceOrigem = origem == null ? "" : origem.get("policyFull").toString();
            if (movimento.equals("EMISSAO") || movimento.equals("RENOVACAO")) {
                if (movimento.equals("EMISSAO") && origem != null && Boolean.TRUE.equals(origem.get("policyReady"))) {
                    identidade = geradorDeConteudos.montarIdentidade(montarEspecificacaoLocal(especificacao, canal,
                            perfil, opcoes,
                            Map.of(), List.of()), aleatorio);
                }
                identidade.put("proposal",
                        opcoes.getOrDefault("proposal",
                                (especificacao.product().equals("SA") && canal.equals("BATCH") ? "0" : "8")
                                        + aleatorio.digits(ocorrencia.id() + ":proposal", 11)));
                identidade.put("policyNumber",
                        opcoes.getOrDefault("policyNumber", aleatorio.digits(ocorrencia.id() + ":policy", 6)));
                if (movimento.equals("RENOVACAO")) {
                    identidade.put("previousPolicy", apoliceOrigem);
                    LocalDate proximo = LocalDate.parse(origem.get("endDate").toString());
                    identidade.put("startDate", proximo.toString());
                    identidade.put("endDate", proximo.plusYears(1).toString());
                } else {
                    identidade.put("previousPolicy", "");
                }
                identidade.put("cancelled", false);
                identidade.put("policyReady", !especificacao.product().equals("ACZurich")
                        && !Boolean.FALSE.equals(opcoes.get("includePolicyReturn")));
            }

            try {
                aplicarOpcoes(identidade, opcoes, perfil, especificacao.product());
            } catch (java.time.DateTimeException excecao) {
                throw new IllegalArgumentException(ocorrencia.id() + ": data invalida");
            }
            if (especificacao.product().equals("SA") && canal.equals("BATCH")) {
                identidade.putIfAbsent("paymentCode", "05");
            }
            if (especificacao.product().equals("SA") && canal.equals("BATCH") && movimento.equals("EMISSAO")) {
                identidade.put("proposal", PayloadConventions.formatarPropostaBatchSa(identidade.get("proposal").toString()));
            }
            if (!opcoes.containsKey("contractType")) {
                identidade.put("contractType", switch (movimento) {
                    case "ENDOSSO" -> "4";
                    case "CANCELAMENTO" -> "12";
                    case "RENOVACAO" -> "15";
                    default -> "1";
                });
            }
            identidade.put("endorsementNumber", opcoes.getOrDefault("endorsementNumber",
                    movimento.equals("ENDOSSO") ? String.valueOf(especificacao.journey().indexOf(ocorrencia)) : "0"));
            if (movimento.equals("EMISSAO") || movimento.equals("RENOVACAO")) {
                if (!apolicesUsadas.add(identidade.get("policyFull").toString())) {
                    throw new IllegalArgumentException(
                            ocorrencia.id() + ": colisao de apolice; altere numero ou sucursal");
                }
            }
            if (movimento.equals("CANCELAMENTO")) {
                identidade.put("cancelled", true);
            }
            identidade.put("sourcePolicy", apoliceOrigem);
            identidade.put("sourceOccurrence", identificadorOrigem == null ? "" : identificadorOrigem);
            identidade.put("profile", perfil);
            List<Mutation> aplicado = new ArrayList<>(especificacao.mutations());
            aplicado.addAll(ocorrencia.mutations());
            List<Mutation> mutacoesDeBytes = aplicado.stream()
                    .filter(mutacao -> !MutationEngine.definition(mutacao.id()).formats().contains("JOURNEY"))
                    .toList();
            for (Mutation mutacao : mutacoesDeBytes) {
                if (!MutationEngine.definition(mutacao.id())
                        .formats()
                        .stream()
                        .anyMatch(nomeCampo -> nomeCampo.equals(canal) || nomeCampo.equals("BATCH")
                                && (!canalJson || movimento.equals("EMISSAO")
                                    && !especificacao.product().equals("ACZurich")))) {
                    throw new IllegalArgumentException(ocorrencia.id() + ": mutacao incompativel " + mutacao.id());
                }
            }

            JsonNode campos = catalogoDeContratos.generationFields(especificacao.product(), movimento, canal);
            validarPersonalizacoes(personalizacoes, campos, identidade, perfil);
            if (movimento.equals("EMISSAO") && Boolean.FALSE.equals(opcoes.get("includePolicyReturn"))
                    && personalizacoes.keySet().stream().anyMatch(chave -> chave.startsWith("batch.VOLTA."))) {
                throw new IllegalArgumentException(
                        ocorrencia.id() + ": personalizacoes de retorno exigem o Passo 02 habilitado");
            }

            ScenarioSpec local = montarEspecificacaoLocal(especificacao, canal, perfil, opcoes, personalizacoes,
                    mutacoesDeBytes);
            List<String> nomes = new ArrayList<>();
            List<String> dependencias = new ArrayList<>();
            if (anterior != null) {
                dependencias.add(anterior);
            }
            if (identificadorOrigem != null && passosTerminais.containsKey(identificadorOrigem)
                    && !dependencias.contains(passosTerminais.get(identificadorOrigem))) {
                dependencias.add(passosTerminais.get(identificadorOrigem));
            }

            String primeiro = ocorrencia.id() + "-01", terminal = primeiro;
            if (canalJson) {
                String contrato = switch (movimento) {
                    case "COTACAO" -> "CotacaoRequest";
                    case "CRIVO" -> "CrivoRequest";
                    case "VISTORIA" -> "VistoriaRequest";
                    default -> "PropostaRequest";
                };
                Map<String, Object> dados = geradorDeConteudos.montarCamposJson(contrato, local, identidade, movimento);
                resolvido.put(primeiro + ".payload", dados);
                nomes.add(ArtifactWriter.adicionarArtefato(artefatos, primeiro + "-"
                        + movimento.toLowerCase(Locale.ROOT) + ".json",
                        movimento, "JAVA", "JSON", StandardCharsets.UTF_8, obterBytes(dados), local));
            } else if (movimento.equals("EMISSAO")) {
                if (canal.equals("XML")) {
                    Map<String, Object> dados = geradorDeConteudos.montarCamposJson("PropostaRequest", local,
                            identidade, movimento);
                    for (var entrada : personalizacoes.entrySet()) {
                        if (entrada.getKey().startsWith("xml.")) {
                            String nomeXml = entrada.getKey().substring(4);
                            dados.keySet().removeIf(chavePersonalizada ->
                                    chavePersonalizada.equalsIgnoreCase(nomeXml)
                                    || chavePersonalizada.equals(entrada.getKey()));
                            dados.put(entrada.getKey(), entrada.getValue());
                        }
                    }
                    resolvido.put(primeiro + ".payload", dados);
                    nomes.add(ArtifactWriter.adicionarArtefato(artefatos, primeiro + "-emissao.xml", movimento,
                            "SOAP", "XML",
                            StandardCharsets.UTF_8, geradorDeConteudos.montarSoap(dados,
                                    local).getBytes(StandardCharsets.UTF_8),
                            local));
                } else {
                    nomes.add(
                            ArtifactWriter.adicionarArtefato(artefatos,
                                    "Envio_Emissao_Proposta_Std_Auto_" + identidade.get("proposal") + "_" + primeiro
                                            + ".txt",
                                    movimento, "IDA", "BATCH", PayloadConventions.obterCodificacao(local),
                                    geradorDeConteudos.montarRegistroBatch(catalogoDeContratos.layoutFor(especificacao.product(), movimento, "IDA"),
                                            movimento, local,
                                            identidade),
                                    local));
                }
            }
            if (!nomes.isEmpty()) {
                passos.add(new Step(primeiro, movimento, List.copyOf(dependencias), List.copyOf(nomes),
                        "VERIFY_PERSISTED_STATE"));
            }
            if ((!canalJson || movimento.equals("EMISSAO") && !especificacao.product().equals("ACZurich"))
                    && (!movimento.equals("EMISSAO") || !Boolean.FALSE.equals(opcoes.get("includePolicyReturn")))) {
                terminal = movimento.equals("EMISSAO") ? ocorrencia.id() + "-02" : primeiro;
                String tipo = switch (movimento) {
                    case "PARCELA" -> "COBR_P2";
                    case "COMISSAO" -> "COMISS_C4";
                    case "RECUSA" -> "DEV";
                    default -> "DOC";
                };
                String nome = ArtifactWriter.adicionarArtefato(artefatos,
                        "hdi2std_" + tipo + "_" + identidade.get("policyNumber") + "_" + terminal + ".txt", movimento,
                        "VOLTA", "BATCH", PayloadConventions.obterCodificacao(local),
                        geradorDeConteudos.montarRegistroBatch(catalogoDeContratos.layoutFor(especificacao.product(),
                                movimento, "VOLTA"), movimento,
                                local, identidade),
                        local);
                passos.add(new Step(terminal, movimento,
                        movimento.equals("EMISSAO") ? List.of(primeiro) : List.copyOf(dependencias), List.of(nome),
                        "VERIFY_PERSISTED_STATE"));
            }

            for (Mutation mutacao : ocorrencia.mutations()) {
                if (!MutationEngine.definition(mutacao.id()).formats().contains("JOURNEY")
                        && artefatos.subList(inicioArtefatos, artefatos.size())
                                .stream()
                                .noneMatch(artefato -> artefato.mutations().contains(mutacao))) {
                    throw new IllegalArgumentException(
                            ocorrencia.id() + ": nenhum artefato corresponde a mutacao " + mutacao.id());
                }
            }
            estados.put(ocorrencia.id(), new LinkedHashMap<>(identidade));
            resolvido.put(ocorrencia.id() + ".identity", new LinkedHashMap<>(identidade));
            resolvido.put(terminal + ".identity", new LinkedHashMap<>(identidade));
            if (!List.of("PARCELA", "COMISSAO", "RECUSA").contains(movimento)) {
                identidadeAtiva = identidade;
                identificadorAtivo = ocorrencia.id();
            }
            passosTerminais.put(ocorrencia.id(), terminal);
            anterior = terminal;
        }
        // Journey corruption happens after resolving a valid base; payloads are not repaired.
        List<Mutation> mutacoesJornada = new ArrayList<>(especificacao.mutations());
        for (MovementSpec item : especificacao.journey()) {
            for (Mutation mutacao : item.mutations()) {
                if (MutationEngine.definition(mutacao.id()).formats().contains("JOURNEY")) {
                    mutacoesJornada.add(new Mutation(mutacao.id(), item.id(), mutacao.target(), mutacao.parameters(),
                            mutacao.expectation()));
                }
            }
        }

        for (Mutation mutacao : mutacoesJornada) {
            if (MutationEngine.definition(mutacao.id()).formats().contains("JOURNEY")) {
                int posicaoInsercao = mutacao.artifact() == null ? passos.size() - 1
                        : java.util.stream.IntStream.range(0, passos.size())
                                .filter(indice -> passos.get(indice).id().startsWith(mutacao.artifact() + "-"))
                                .findFirst()
                                .orElse(-1);
                if (posicaoInsercao < 0) {
                    throw new IllegalArgumentException("Alvo da mutacao de jornada ausente");
                }

                Step alvo = passos.get(posicaoInsercao);
                switch (mutacao.id()) {
                    case "MOVEMENT_DUPLICATE" -> passos.add(posicaoInsercao + 1, new Step(alvo.id() + "-duplicate",
                            alvo.movement(), alvo.dependsOn(), alvo.artifacts(), alvo.expectation()));
                    case "MOVEMENT_REORDER" -> Collections.reverse(passos);
                    case "PREREQUISITE_MISSING" -> passos.remove(mutacao.artifact() == null ? 0 : posicaoInsercao);
                    default -> throw new IllegalArgumentException("Mutacao de jornada desconhecida");
                }
                avisos.add("Mutacao de jornada aplicada: " + mutacao.id());
            }
        }

        for (Mutation mutacao : especificacao.mutations()) {
            if (!MutationEngine.definition(mutacao.id()).formats().contains("JOURNEY")
                    && artefatos.stream().noneMatch(artefato -> artefato.mutations().contains(mutacao))) {
                throw new IllegalArgumentException("Nenhum artefato corresponde a mutacao " + mutacao.id());
            }
        }
        avisos.add("Contrato estatico verificado; aceite de negocio depende de validacao no runtime.");
        String identificador = Synthetic.hash(obterBytes(new TreeMap<>(Map.of("spec", especificacao, "catalog",
                catalogoDeContratos.hash()))))
                .substring(0, 24);
        return new ScenarioBundle(identificador, especificacao, resolvido, List.copyOf(passos),
                List.copyOf(artefatos), List.copyOf(avisos),
                catalogoDeContratos.hash());
    }

    private ScenarioSpec montarEspecificacaoLocal(ScenarioSpec especificacao, String canal, String perfil, Map<String,
            Object> opcoes,
            Map<String, Object> personalizacoes, List<Mutation> mutacoes) {
        return new ScenarioSpec(especificacao.product(), canal, perfil, List.of("EMISSAO"), especificacao.seed(),
                especificacao.referenceDate(),
                false, opcoes, personalizacoes, mutacoes);
    }

    private static byte[] obterBytes(Object objeto) {
        try {
            return Catalog.JSON.writeValueAsBytes(objeto);
        } catch (java.io.IOException excecao) {
            throw new IllegalStateException(excecao);
        }
    }

    private boolean contemValor(JsonNode vetor, String valor) {
        for (JsonNode noJson : vetor) {
            if (noJson.asText().equals(valor)) {
                return true;
            }
        }

        return false;
    }

    private void aplicarOpcoes(Map<String, Object> valoresResolvidos, Map<String, Object> opcoes, String perfil,
            String produto) {
        for (String chave : List.of("branch", "portfolio", "policyNumber", "proposal", "startDate", "endDate",
                "birthDate", "plate", "chassis", "fipe", "postalCode", "effectDate", "contractType",
                "endorsementNumber", "cancelReason", "parcelNumber", "paymentCode", "personType", "modelYear",
                "materialLimitCents", "bodilyLimitCents", "usageCode")) {
            if (opcoes.containsKey(chave)) {
                valoresResolvidos.put(chave, opcoes.get(chave).toString());
            }
        }
        if (!valoresResolvidos.get("branch").toString().matches("\\d{3}")
                || !valoresResolvidos.get("portfolio").toString().matches("\\d{3}")
                || !valoresResolvidos.get("policyNumber").toString().matches("\\d{6}")) {
            throw new IllegalArgumentException("Sucursal/carteira exigem 3 digitos; apolice exige 6");
        }
        valoresResolvidos.put("policyFull", "04." + valoresResolvidos.get("branch") + "."
                + valoresResolvidos.get("portfolio") + "." + valoresResolvidos.get("policyNumber"));
        LocalDate inicio = LocalDate.parse(valoresResolvidos.get("startDate").toString()),
                fim = LocalDate.parse(valoresResolvidos.get("endDate").toString());
        if (!fim.isAfter(inicio)) {
            throw new IllegalArgumentException("Fim da vigencia deve ser posterior ao inicio");
        }
        if (opcoes.containsKey("installments")) {
            valoresResolvidos.put("installments", lerNumero(opcoes, "installments", 1, 12));
        }
        if (opcoes.containsKey("premiumCents")) {
            valoresResolvidos.put("premiumCents", lerNumero(opcoes, "premiumCents", 1, 1000000000L));
        }

        long premio = ((Number) valoresResolvidos.get("premiumCents")).longValue(), iof = premio * 738 / 10000;
        valoresResolvidos.put("iofCents", iof);
        valoresResolvidos.put("totalCents", premio + iof);
        long comissao = opcoes.containsKey("commissionBasisPoints")
                ? lerNumero(opcoes, "commissionBasisPoints", 0, 10000)
                : Long.parseLong(valoresResolvidos.getOrDefault("commissionBasisPoints", 1000).toString());
        valoresResolvidos.put("commissionBasisPoints", comissao);
        valoresResolvidos.put("commissionCents", premio * comissao / 10000);

        for (String chave : List.of("materialLimitCents", "bodilyLimitCents")) {
            if (opcoes.containsKey(chave)) {
                valoresResolvidos.put(chave, lerNumero(opcoes, chave, 0, 100000000000L));
            }
        }
        valoresResolvidos.put("package", produto.equals("SA") ? (perfil.equals("RCF") ? "6" : "1") : "0001");
        Synthetic aleatorio = new Synthetic(Long.parseLong(opcoes.getOrDefault("identitySeed", 0).toString()));
        if ("2".equals(valoresResolvidos.get("personType"))
                && !TaxDocument.validCnpj(valoresResolvidos.get("cpf").toString())) {
            valoresResolvidos.put("cpf", TaxDocument.cnpj(aleatorio.digits("company", 8) + "0001"));
        }
        if ("1".equals(valoresResolvidos.get("personType"))
                && !TaxDocument.validCpf(valoresResolvidos.get("cpf").toString())) {
            valoresResolvidos.put("cpf", aleatorio.cpf("insured"));
        }
        if (opcoes.containsKey("document")) {
            valoresResolvidos.put("cpf", opcoes.get("document"));
        }
    }

    private void aplicarPersonalizacoesCanonicas(Map<String, Object> opcoes, Map<String, Object> personalizacoes,
            String produto) {
        Map<String, Object> mapeado = new HashMap<>();
        for (var entrada : personalizacoes.entrySet()) {
            String campo = entrada.getKey().substring(entrada.getKey().lastIndexOf('.') + 1).replaceAll("\\[\\d+\\]$", "");
            String nome = Synthetic.normalized(campo);
            String valor = String.valueOf(entrada.getValue());
            String chave = null;
            if (nome.contains("sucursal")) {
                chave = "branch";
            } else if (produto.equals("SA") && entrada.getKey().startsWith("batch.IDA.")
                    && nome.equals("codigoformapagamento")) {
                chave = "paymentCode";
            } else if (nome.equals("carteira")) {
                chave = "portfolio";
            } else if (nome.equals("apolice") || nome.contains("numeroapolice") && !nome.contains("anterior")
                    || nome.contains("numerodaapolice") && !nome.contains("anterior")) {
                chave = "policyNumber";
            } else if (nome.equals("numeroproposta05") || nome.equals("numeroproposta")
                    || nome.equals("numerodaproposta") || nome.equals("codigodaproposta")) {
                chave = "proposal";
            } else if (List
                    .of("cpfcnpj10", "numerocpfcgc10", "numerocpfcnpj10", "cpfcgc10", "cpfcnpjdocliente",
                            "numerodocpfcnpjdocliente", "numerocpfcnpjsegurado", "numerocpfcgcsegurado", "documento")
                    .contains(nome)) {
                TaxDocument.Parsed interpretado = TaxDocument.parse(campo, valor);
                if (!TaxDocument.validCpf(interpretado.value()) && !TaxDocument.validCnpj(interpretado.value())) {
                    throw new IllegalArgumentException("Documento invalido: " + entrada.getKey());
                }
                chave = "document";
                valor = interpretado.value();
            } else if (nome.equals("endosso") || nome.contains("numero") && nome.contains("endosso")) {
                chave = "endorsementNumber";
            } else if (nome.startsWith("tipopessoa")) {
                chave = "personType";
            } else if (nome.contains("chassi") && !nome.startsWith("indicador")) {
                chave = "chassis";
            } else if (nome.equals("placa") || nome.equals("placa20")) {
                chave = "plate";
            } else if (nome.startsWith("tipousoveiculo") || nome.contains("tipodeuso")) {
                chave = "usageCode";
            }
            if (chave != null) {
                if (List.of("branch", "portfolio", "policyNumber").contains(chave)) {
                    int largura = chave.equals("policyNumber") ? 6 : 3;
                    if (valor.length() > largura && valor.substring(0, valor.length() - largura).matches("0+")) {
                        valor = valor.substring(valor.length() - largura);
                    }
                }
                if (mapeado.containsKey(chave) && !mapeado.get(chave).equals(valor)
                        || opcoes.containsKey(chave) && !opcoes.get(chave).toString().equals(valor)) {
                    throw new IllegalArgumentException(
                            "Overrides conflitantes para " + chave + "; use um unico valor coerente");
                }
                mapeado.put(chave, valor);
            }
        }
        opcoes.putAll(mapeado);
    }

    private long lerNumero(Map<String, Object> opcoes, String chave, long minimo, long maximo) {
        try {
            long numero = Long.parseLong(opcoes.get(chave).toString());
            if (numero < minimo || numero > maximo) {
                throw new IllegalArgumentException();
            }

            return numero;
        } catch (Exception excecao) {
            throw new IllegalArgumentException("Opcao fora dos limites: " + chave);
        }
    }

    private void validarPersonalizacoes(Map<String, Object> personalizacoes, JsonNode campos, Map<String,
            Object> identidade,
            String perfil) {
        for (var entrada : personalizacoes.entrySet()) {
            String chave = (entrada.getKey().startsWith("request.") ? entrada.getKey().replaceAll("\\.\\d+\\.", ".*.")
                    : entrada.getKey()).replaceAll("\\[\\d+\\]$", "");
            JsonNode definicao = null;
            if (entrada.getKey().matches(".*\\[0\\]$|.*\\.0\\..*")) {
                throw new IllegalArgumentException("Indice de colecao inicia em 1: " + entrada.getKey());
            }

            for (JsonNode campoCatalogo : campos) {
                if (campoCatalogo.path("key").asText().equals(chave)
                        || campoCatalogo.path("name").asText().equals(entrada.getKey())) {
                    definicao = campoCatalogo;
                    break;
                }
            }
            if (definicao == null) {
                throw new IllegalArgumentException("Campo indisponivel nesta ocorrencia: " + entrada.getKey());
            }

            var indiceRequisicao = java.util.regex.Pattern
                    .compile("request\\.(PropostaParcelaRequest|PropostaCoberturaRequest)\\.(\\d+)\\.")
                    .matcher(entrada.getKey());
            if (indiceRequisicao.find()) {
                long maximo = indiceRequisicao.group(1).equals("PropostaParcelaRequest")
                        ? ((Number) identidade.get("installments")).longValue()
                        : perfil.equals("RCF") ? 2 : 3;
                if (Long.parseLong(indiceRequisicao.group(2)) > maximo) {
                    throw new IllegalArgumentException("Indice fora da colecao gerada: " + entrada.getKey());
                }
            }

            var indiceBatch = java.util.regex.Pattern.compile("batch\\.[^.]+\\.([^.]+)\\..*\\[(\\d+)\\]$")
                    .matcher(entrada.getKey());
            if (indiceBatch.find()) {
                long maximo = List.of("15", "CR").contains(indiceBatch.group(1))
                        ? ((Number) identidade.get("installments")).longValue()
                        : List.of("CC", "50").contains(indiceBatch.group(1)) ? perfil.equals("RCF") ? 2 : 3 : 1;
                if (Long.parseLong(indiceBatch.group(2)) > maximo) {
                    throw new IllegalArgumentException("Indice fora dos registros gerados: " + entrada.getKey());
                }
            }

            Object valor = entrada.getValue();
            String texto = valor == null ? "" : valor.toString();
            if (definicao.path("required").asBoolean() && texto.isBlank()) {
                throw new IllegalArgumentException("Campo obrigatorio: " + entrada.getKey());
            }
            if (definicao.hasNonNull("maxLength") && texto.length() > definicao.path("maxLength").asInt()) {
                throw new IllegalArgumentException("Campo excede tamanho: " + entrada.getKey());
            }

            JsonNode dominio = definicao.path("allowedValues");
            if (!texto.isEmpty() && dominio.isArray() && !dominio.isEmpty() && !contemValor(dominio, texto)) {
                throw new IllegalArgumentException("Valor fora do dominio: " + entrada.getKey());
            }
            if (entrada.getKey().startsWith("batch.")
                    && definicao.path("label").asText().equalsIgnoreCase("Tipo de registro")) {
                throw new IllegalArgumentException("Tipo de registro e estrutural; use mutacao para corrompe-lo");
            }
            if (!texto.isBlank() && Synthetic.normalized(entrada.getKey()).matches(".*(cpf|cnpj|cgc).*")) {
                var documento = TaxDocument.parse(entrada.getKey(), texto);
                if (!TaxDocument.validCpf(documento.value()) && !TaxDocument.validCnpj(documento.value())) {
                    throw new IllegalArgumentException(
                            "CPF/CNPJ exige estrutura e digitos verificadores validos: " + entrada.getKey());
                }
            }
        }
    }
}
