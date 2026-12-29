package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Case;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Field;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.File;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Group;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Movement;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Analysis;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Part;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Slot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.erroDeValidacao;
import static br.com.speedyofficer.datalab.workspace.WorkspaceFields.obterRotuloMovimento;
import static br.com.speedyofficer.datalab.workspace.WorkspaceFields.obterSemantica;

final class WorkspaceAnalyzer {

    private final WorkspaceReader leitorDeMassa;

    WorkspaceAnalyzer(Catalog catalogo) {
        this.leitorDeMassa = new WorkspaceReader(catalogo);
    }

    Analysis analisarMassa(List<File> arquivos, String indicio) {
        var partes = new ArrayList<Part>();
        var posicoes = new LinkedHashMap<String, Slot>();
        Set<String> identificadores = new HashSet<>();

        for (File arquivo : arquivos) {
            if (!identificadores.add(arquivo.id())) {
                throw erroDeValidacao("Identificador de arquivo repetido");
            }

            List<Part> encontrado = leitorDeMassa.lerArquivo(arquivo, indicio);
            partes.addAll(encontrado);

            for (Part parte : encontrado) {
                leitorDeMassa.identificarMovimento(parte, arquivo, indicio);
                for (Slot posicao : parte.posicoes) {
                    Slot anterior = posicoes.putIfAbsent(posicao.field().id(), posicao);
                    if (anterior != null && !anterior.equals(posicao)) {
                        throw erroDeValidacao("Identificador de campo repetido");
                    }
                }
            }
        }

        // Inferir produto somente quando as referências convergem para um único candidato.
        for (Part parte : partes) {
            if (parte.produto.isBlank()) {
                var produtos = new HashSet<String>();
                for (Part par : partes) {
                    if (!par.produto.isBlank() && (!parte.proposta.isBlank() && parte.tipoDaProposta.equals(par.tipoDaProposta)
                            && parte.proposta.equals(par.proposta)
                            || !parte.apolice.isBlank() && parte.apolice.equals(par.apolice)
                            || parte.referencias.entrySet()
                                    .stream()
                                    .anyMatch(itemDoMapa -> itemDoMapa.getValue().equals(par.referencias.get(itemDoMapa.getKey()))))) {
                        produtos.add(par.produto);
                    }
                }
                if (produtos.size() == 1) {
                    parte.produto = produtos.iterator().next();
                }
            }
        }

        // Una primeiro as partes ligadas pela proposta, pela apólice ou pelo identificador interno.
        int[] pai = new int[partes.size()];
        for (int indice = 0; indice < pai.length; indice++) {
            pai[indice] = indice;
        }

        Map<String, Integer> propostas = new HashMap<>(), politicas = new HashMap<>(), referencias = new HashMap<>();
        for (int indice = 0; indice < partes.size(); indice++) {
            Part parte = partes.get(indice);
            vincular(pai, propostas, parte.produto + ":" + parte.tipoDaProposta + ":" + parte.proposta, parte.proposta,
                    indice);
            vincular(pai, politicas, parte.produto + ":" + parte.apolice, parte.apolice, indice);
            String interno = parte.referencias.get("PROPOSAL_AC");
            if (interno != null) {
                vincular(pai, referencias, parte.produto + ":PROPOSAL_AC:" + interno, interno, indice);
            }
        }

        for (int indice = 0; indice < partes.size(); indice++) {
            Part parte = partes.get(indice);
            Integer indiceApoliceAnterior = politicas.get(parte.produto + ":" + parte.apoliceAnterior);
            if (!parte.apoliceAnterior.isBlank() && indiceApoliceAnterior != null) {
                pai[encontrarRaiz(pai, indice)] = encontrarRaiz(pai, indiceApoliceAnterior);
            }
        }

        var raizesAncoradas = new HashSet<Integer>();
        for (int indice = 0; indice < partes.size(); indice++) {
            if (temReferenciaPrincipal(List.of(partes.get(indice)))) {
                raizesAncoradas.add(encontrarRaiz(pai, indice));
            }
        }

        for (int indice = 0; indice < partes.size(); indice++) {
            if (!raizesAncoradas.contains(encontrarRaiz(pai, indice))) {
                Part parte = partes.get(indice);
                for (var referencia : parte.referencias.entrySet()) {
                    if (!referencia.getKey().equals("PROPOSAL_AC")) {
                        vincular(pai, referencias, parte.produto + ":" + referencia.getKey() + ":" + referencia.getValue(),
                                referencia.getValue(), indice);
                    }
                }
            }
        }

        var grupos = new LinkedHashMap<Integer, List<Part>>();
        for (int indice = 0; indice < partes.size(); indice++) {
            grupos.computeIfAbsent(encontrarRaiz(pai, indice), chave -> new ArrayList<>()).add(partes.get(indice));
        }

        // Uma cotação pode originar várias propostas. Associe a origem compartilhada sem fundir as propostas.
        var ancorado = grupos.values().stream().filter(WorkspaceAnalyzer::temReferenciaPrincipal).toList();
        var vinculado = new HashSet<Integer>();

        for (var entrada : grupos.entrySet()) {
            if (!temReferenciaPrincipal(entrada.getValue())) {
                List<Part> fluxo = entrada.getValue();
                for (List<Part> ancora : ancorado) {
                    boolean relacionados = fluxo.stream()
                            .anyMatch(movimentoPrincipal -> ancora.stream()
                                    .anyMatch(movimentoCandidato -> movimentoPrincipal.produto.equals(movimentoCandidato.produto) && movimentoPrincipal.referencias.entrySet()
                                            .stream()
                                            .anyMatch(referenciaDoMovimento -> !referenciaDoMovimento.getKey().equals("PROPOSAL_AC")
                                                    && referenciaDoMovimento.getValue().equals(movimentoCandidato.referencias.get(referenciaDoMovimento.getKey())))));
                    if (relacionados) {
                        for (Part parte : fluxo) {
                            if (!ancora.contains(parte)) {
                                ancora.add(parte);
                            }
                        }
                        vinculado.add(entrada.getKey());
                    }
                }
            }
        }
        vinculado.forEach(grupos::remove);
        var casos = new ArrayList<Case>();
        var partesDoCaso = new LinkedHashMap<String, List<Part>>();
        var apelidos = new LinkedHashMap<String, List<Slot>>();

        for (var grupo : grupos.values()) {
            grupo.sort(Comparator.comparingInt((Part parte) -> obterOrdem(arquivos, parte))
                    .thenComparingInt(parte -> parte.linhas.isEmpty() ? 0 : parte.linhas.iterator().next()));
            Part primeiro = grupo.stream()
                    .filter(parte -> parte.movimento.equals("EMISSAO") && !parte.proposta.isBlank())
                    .findFirst()
                    .orElseGet(
                            () -> grupo.stream().filter(parte -> !parte.proposta.isBlank()).findFirst()
                                    .orElse(grupo.get(0)));
            String rotulo = !primeiro.proposta.isBlank() ? "Proposta " + primeiro.proposta
                    : !primeiro.apolice.isBlank() ? "Apolice " + primeiro.apolice : "Arquivo " + (casos.size() + 1);
            var movimentos = new ArrayList<Movement>();

            for (Part parte : grupo) {
                var entidades = new LinkedHashMap<String, List<Field>>();
                for (Slot posicao : parte.posicoes) {
                    if (WorkspaceFieldPresentation.isVisivel(posicao.field().name(), posicao.field().path())) {
                        entidades.computeIfAbsent(posicao.field().label().equals("Número do documento da cotação")
                                || obterSemantica(posicao.field().name()).equals("proposal") ? "Proposta"
                                        : WorkspaceFieldPresentation.obterAssunto(posicao.field().name(),
                                            posicao.field().path()),
                                chave -> new ArrayList<>()).add(posicao.field());
                    }
                }

                var gruposDeCampos = new ArrayList<Group>();
                entidades.forEach(
                        (nome, campos) -> gruposDeCampos.add(new Group(parte.id + ":" + nome, nome, List.copyOf(campos))));
                String tituloMovimento = obterRotuloMovimento(parte.movimento)
                        + (parte.movimento.equals("ENDOSSO") && !parte.endosso.isBlank() ? " "
                            + parte.endosso : "");
                movimentos.add(new Movement(parte.id, tituloMovimento, parte.movimento, List.of(parte.idArquivo),
                        List.copyOf(gruposDeCampos)));
            }
            // A requisição e seu único retorno de emissão compõem o mesmo movimento.
            for (Part requisicao : grupo) {
                if (requisicao.movimento.equals("EMISSAO") && !requisicao.proposta.isBlank()
                        && correspondeARequisicao(arquivos, requisicao)) {
                    List<Part> pares = grupo.stream()
                            .filter(parte -> parte.movimento.equals("EMISSAO")
                                && parte.proposta.equals(requisicao.proposta))
                            .toList();
                    List<Part> requisicoes = pares.stream().filter(parte -> correspondeARequisicao(arquivos, parte))
                            .toList(),
                            resultados = pares.stream().filter(parte -> !correspondeARequisicao(arquivos, parte)).toList();
                    if (requisicoes.size() == 1 && resultados.size() == 1) {
                        Part resultado = resultados.get(0);
                        Movement movimentoPrincipal = movimentos.stream()
                                .filter(movimento -> movimento.id().equals(requisicao.id))
                                .findFirst()
                                .orElseThrow(),
                                movimentoCandidato = movimentos.stream().filter(movimento ->
                                        movimento.id().equals(resultado.id)).findFirst().orElseThrow();
                        var gruposConsolidados = new ArrayList<>(movimentoPrincipal.groups());
                        gruposConsolidados.addAll(movimentoCandidato.groups());
                        var arquivosCombinados = new LinkedHashSet<>(movimentoPrincipal.files());
                        arquivosCombinados.addAll(movimentoCandidato.files());
                        int indiceMovimento = movimentos.indexOf(movimentoPrincipal);
                        movimentos.set(indiceMovimento, new Movement(movimentoPrincipal.id(),
                                movimentoPrincipal.label(), movimentoPrincipal.movement(),
                                List.copyOf(arquivosCombinados), List.copyOf(gruposConsolidados)));
                        movimentos.remove(movimentoCandidato);
                    }
                }
            }

            for (Part resposta : grupo) {
                if (resposta.movimento.equals("RESPOSTA") && !resposta.proposta.isBlank()) {
                    List<Part> requisicoes = grupo.stream()
                            .filter(parte -> !parte.movimento.equals("RESPOSTA") && parte.proposta.equals(resposta.proposta)
                                    && correspondeARequisicao(arquivos, parte))
                            .toList();
                    if (requisicoes.size() == 1) {
                        String alvo = requisicoes.get(0).id;
                        Movement movimentoPrincipal = movimentos.stream().filter(movimento ->
                                movimento.id().equals(alvo)).findFirst().orElse(null),
                                movimentoCandidato = movimentos.stream().filter(movimento ->
                                        movimento.id().equals(resposta.id)).findFirst().orElse(null);
                        if (movimentoPrincipal != null && movimentoCandidato != null) {
                            var gruposCombinados = new ArrayList<>(movimentoPrincipal.groups());
                            gruposCombinados.addAll(movimentoCandidato.groups());
                            var arquivosAgrupados = new LinkedHashSet<>(movimentoPrincipal.files());
                            arquivosAgrupados.addAll(movimentoCandidato.files());
                            movimentos.set(movimentos.indexOf(movimentoPrincipal),
                                    new Movement(movimentoPrincipal.id(), movimentoPrincipal.label(),
                                            movimentoPrincipal.movement(), List.copyOf(arquivosAgrupados),
                                            List.copyOf(gruposCombinados)));
                            movimentos.remove(movimentoCandidato);
                        }
                    }
                }
            }

            for (int indice = 0; indice < movimentos.size(); indice++) {
                Movement movimento = movimentos.get(indice);
                if (movimento.files().size() > 1) {
                    movimentos.set(indice, new Movement(movimento.id(), movimento.label(), movimento.movement(),
                            movimento.files(),
                            projetarGrupos(movimento.groups(), posicoes, apelidos, arquivos)));
                }
            }

            String identificadorCaso = "massa-" + primeiro.id;
            casos.add(new Case(identificadorCaso, rotulo, primeiro.produto, primeiro.proposta, primeiro.apolice,
                    List.copyOf(movimentos), grupo
                    .stream()
                    .flatMap(parte -> java.util.stream.Stream.of(parte.proposta,
                        parte.referencias.getOrDefault("PROPOSAL_AC", "")))
                    .filter(parte -> !parte.isBlank())
                    .distinct()
                    .toList()));
            partesDoCaso.put(identificadorCaso, List.copyOf(grupo));
        }

        return new Analysis(List.copyOf(casos), List.copyOf(partes), posicoes, partesDoCaso, apelidos);
    }

    private static boolean correspondeARequisicao(List<File> arquivos, Part parte) {
        File arquivoDaParte = arquivos.stream().filter(arquivo -> arquivo.id().equals(parte.idArquivo)).findFirst()
                .orElseThrow();
        return arquivoDaParte.format().equals("XML")
                || arquivoDaParte.format().equals("JSON") && !String.valueOf(arquivoDaParte.contract())
                    .contains("Response")
                || arquivoDaParte.layout() != null && (arquivoDaParte.layout().endsWith("-TProcesso")
                        || arquivoDaParte.layout().equals("santander-emissao-propostas"));
    }

    private static boolean temReferenciaPrincipal(List<Part> partes) {
        return partes.stream()
                .anyMatch(
                        parte -> Set.of("EMISSAO", "ENDOSSO", "RENOVACAO", "CANCELAMENTO", "PARCELA", "COMISSAO", "RECUSA")
                                .contains(parte.movimento));
    }

    private static List<Group> projetarGrupos(List<Group> grupos, Map<String, Slot> posicoes,
            Map<String, List<Slot>> apelidos, List<File> arquivos) {
        var porEntidade = new LinkedHashMap<String, List<Field>>();
        var identificadores = new HashMap<String, String>();

        for (Group grupo : grupos) {
            porEntidade.computeIfAbsent(grupo.label(), chave -> new ArrayList<>()).addAll(grupo.fields());
            identificadores.putIfAbsent(grupo.label(), grupo.id());
        }

        var resultado = new ArrayList<Group>();
        for (var entidade : porEntidade.entrySet()) {
            var agrupamentos = new LinkedHashMap<String, List<Field>>();
            for (Field campoDoGrupo : entidade.getValue()) {
                String semantica = obterSemantica(campoDoGrupo.name());
                String chaveDaIdentidade = semantica.isEmpty() ? campoDoGrupo.id() : semantica + ":"
                        + campoDoGrupo.value();
                agrupamentos.computeIfAbsent(chaveDaIdentidade, chave -> new ArrayList<>()).add(campoDoGrupo);
            }

            var projetado = new ArrayList<Field>();
            for (var agrupamento : agrupamentos.values()) {
                var origens = new LinkedHashSet<String>();
                for (Field campo : agrupamento) {
                    origens.add(posicoes.get(campo.id()).fileId());
                }

                String semantica = obterSemantica(agrupamento.get(0).name());
                boolean veiculoRepetido = Set.of("plate", "chassis", "name").contains(semantica)
                        && agrupamento.size() > origens.size();
                if (agrupamento.size() > 1 && origens.size() > 1 && !veiculoRepetido
                        && agrupamento.stream().allMatch(Field::editable)) {
                    Field primeiro = agrupamento.get(0);
                    List<Slot> alvos = agrupamento.stream().map(campo -> posicoes.get(campo.id())).distinct().toList();
                    apelidos.put(primeiro.id(), alvos);
                    int largura = alvos.stream().mapToInt(posicao -> posicao.field().width()).filter(aviso ->
                            aviso > 0).min().orElse(0);
                    projetado.add(new Field(primeiro.id(), primeiro.label(), primeiro.name(), primeiro.path(),
                            primeiro.value(),
                            primeiro.type(), true, largura, origens.size()));
                } else {
                    for (Field campoCandidato : agrupamento) {
                        String chaveSemantica = obterSemantica(campoCandidato.name());
                        long valores = entidade.getValue()
                                .stream()
                                .filter(campo -> !chaveSemantica.isEmpty()
                                    && obterSemantica(campo.name()).equals(chaveSemantica))
                                .map(Field::value)
                                .distinct()
                                .count();
                        if (!chaveSemantica.isEmpty() && valores > 1) {
                            String origem = arquivos.stream()
                                    .filter(arquivo -> arquivo.id().equals(posicoes.get(campoCandidato.id()).fileId()))
                                    .map(File::name)
                                    .findFirst()
                                    .orElse("")
                                    .replaceAll(".*[/\\\\]", "");
                            projetado.add(new Field(campoCandidato.id(), campoCandidato.label() + " · " + origem,
                                    campoCandidato.name(),
                                    campoCandidato.path(), campoCandidato.value(), campoCandidato.type(),
                                            campoCandidato.editable(), campoCandidato.width(), 1));
                        } else {
                            projetado.add(campoCandidato);
                        }
                    }
                }
            }
            resultado.add(new Group(identificadores.get(entidade.getKey()), entidade.getKey(), List.copyOf(projetado)));
        }

        return List.copyOf(resultado);
    }

    private static int obterOrdem(List<File> arquivos, Part parte) {
        File arquivoDaParte = arquivos.stream().filter(arquivo -> arquivo.id().equals(parte.idArquivo)).findFirst()
                .orElseThrow();
        Integer ordinal = ScenarioImport.ordinal(arquivoDaParte.name());
        return ordinal == null ? arquivos.indexOf(arquivoDaParte) : ordinal;
    }

    private static int encontrarRaiz(int[] pai, int indice) {
        while (pai[indice] != indice) {
            pai[indice] = pai[pai[indice]];
            indice = pai[indice];
        }

        return indice;
    }

    private static void vincular(int[] pai, Map<String, Integer> indice, String chave, String valor, int ocorrencia) {
        if (valor.isBlank()) {
            return;
        }

        Integer anterior = indice.putIfAbsent(chave, ocorrencia);
        if (anterior != null) {
            pai[encontrarRaiz(pai, ocorrencia)] = encontrarRaiz(pai, anterior);
        }
    }
}
