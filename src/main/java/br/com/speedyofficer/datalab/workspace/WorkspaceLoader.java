package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.File;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Workspace;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.ZipReview;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Analysis;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.montarArquivoZip;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.erroDeValidacao;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.obterConteudosDoManifesto;

final class WorkspaceLoader {

    private final Catalog catalogoDeContratos;
    private final WorkspaceAnalyzer analisadorDeMassa;

    WorkspaceLoader(Catalog catalogo, WorkspaceAnalyzer analisador) {
        this.catalogoDeContratos = catalogo;
        this.analisadorDeMassa = analisador;
    }

    Workspace resolverContexto(Workspace massa, String produto) {
        if (massa == null || !catalogoDeContratos.hash().equals(massa.catalogHash())) {
            throw erroDeValidacao("Carregue a massa com o catalogo atual");
        }

        JsonNode capacidade = catalogoDeContratos.product(produto);
        Analysis anterior = analisadorDeMassa.analisarMassa(massa.files(), massa.productContext());
        if (anterior.parts().stream().anyMatch(parte -> parte.produto.isBlank() && parte.movimento.equals("VISTORIA"))) {
            boolean suporta = false;
            for (JsonNode movimento : capacidade.path("movements")) {
                if (movimento.asText().equals("VISTORIA")) {
                    suporta = true;
                }
            }
            if (!suporta) {
                throw erroDeValidacao("O produto escolhido nao suporta vistoria JSON");
            }
        }

        var analise = analisadorDeMassa.analisarMassa(massa.files(), produto);
        var avisos = new ArrayList<>(massa.warnings());
        avisos.removeIf(aviso -> aviso.equals(
                "Produto nao identificado em parte da massa. Selecione o produto ao carregar arquivos sem seguradora."));
        if (analise.parts().stream().anyMatch(parte -> parte.produto.isBlank())) {
            avisos.add(
                    "Produto nao identificado em parte da massa. Selecione o produto ao carregar arquivos sem seguradora.");
        }

        return new Workspace(massa.files(), analise.cases(), List.copyOf(avisos), massa.report(),
                massa.catalogHash(), produto);
    }

    ZipReview revisarZip(ZipSanitizer.Request requisicao) {
        if (requisicao == null || !requisicao.preservePaths() || requisicao.copyUnsupported()
                || (requisicao.preserveFields() != null && !requisicao.preserveFields().isEmpty())
                || (requisicao.preserveFieldPaths() != null && !requisicao.preserveFieldPaths().isEmpty())
                || (requisicao.documentTypes() != null && !requisicao.documentTypes().isEmpty())) {
            throw erroDeValidacao("A revisao exige um ZIP completo com caminhos preservados e sem excecoes de sanitizacao");
        }
        if (requisicao.entries() != null && requisicao.entries().stream().anyMatch(escolha -> escolha == null
                || escolha.exclude()
                || escolha.format() != null || escolha.encoding() != null || escolha.contract() != null
                    || escolha.layout() != null)) {
            throw erroDeValidacao("A revisao aceita apenas escolhas de projeto por entrada");
        }

        var servico = new ZipSanitizer(catalogoDeContratos);
        var inventario = servico.inspect(new ZipSanitizer.InspectRequest(requisicao.contentBase64()));

        for (var entrada : inventario.entries()) {
            if (entrada.candidates().size() > 1) {
                throw erroDeValidacao("Entrada " + entrada.index() + ": contrato ou layout ambiguo");
            }
            if (entrada.format().equals("BATCH") && entrada.diagnostic() != null) {
                throw erroDeValidacao("Entrada " + entrada.index() + ": " + entrada.diagnostic());
            }
        }

        var resultado = servico.sanitize(requisicao);
        if (resultado.partial() || resultado.entries().size() != inventario.entries().size()
                || resultado.entries().stream().anyMatch(decisao -> !Set.of("SANITIZED", "EMPTY")
                    .contains(decisao.action()))) {
            throw erroDeValidacao("A revisao exige o ZIP sanitizado completo");
        }

        var payloads = ZipSanitizer.readEntries(resultado.contentBase64());
        var arquivos = new ArrayList<File>();

        for (var decisaoDaEntrada : resultado.entries()) {
            var entrada = inventario.entries().get(decisaoDaEntrada.index() - 1);
            byte[] bytes = payloads.get(decisaoDaEntrada.outputPath());
            if (bytes == null) {
                throw erroDeValidacao("Entrada " + decisaoDaEntrada.index() + ": arquivo ausente no ZIP sanitizado");
            }
            arquivos.add(new File("arquivo-" + entrada.index(), decisaoDaEntrada.outputPath(), entrada.format(),
                    entrada.encoding(),
                    entrada.contract(), entrada.layout(), Base64.getEncoder().encodeToString(bytes)));
        }

        var massa = montarMassa(arquivos, null, resultado.warnings(), resultado.report(), false);
        return new ZipReview(resultado, massa);
    }

    Workspace carregar(ScenarioImport.Request requisicao) {
        if (requisicao == null || (requisicao.files() != null) == (requisicao.zipBase64() != null)) {
            throw erroDeValidacao("Selecione arquivos ou um ZIP");
        }
        if (requisicao.product() != null) {
            catalogoDeContratos.product(requisicao.product());
        }

        String contextoProduto = requisicao.product();
        LinkedHashMap<String, byte[]> bruto = new LinkedHashMap<>();
        Map<String, String> layoutsManifesto = new HashMap<>();
        if (requisicao.zipBase64() != null) {
            bruto.putAll(ZipSanitizer.readEntries(requisicao.zipBase64()));
        } else {
            int indice = 0;
            for (var entradaArquivo : requisicao.files()) {
                String nome = entradaArquivo.name() == null ? "arquivo-" + (++indice) : entradaArquivo.name();
                if (bruto.put(nome, Base64.getDecoder().decode(entradaArquivo.contentBase64())) != null) {
                    throw erroDeValidacao("Nome de arquivo repetido");
                }
            }
        }
        if (bruto.containsKey("manifest.json")) {
            if (requisicao.selectedEntries() != null || requisicao.entries() != null) {
                throw erroDeValidacao("ZIP de cenario nao aceita selecao parcial pelo manifesto");
            }

            try {
                JsonNode manifesto = Catalog.JSON.readTree(bruto.get("manifest.json"));
                String produtoManifesto = manifesto.path("spec").path("product").asText();
                catalogoDeContratos.product(produtoManifesto);
                if (contextoProduto != null && !contextoProduto.equals(produtoManifesto)) {
                    throw erroDeValidacao("Produto contradiz o manifesto");
                }
                contextoProduto = produtoManifesto;
                for (JsonNode noJson : manifesto.path("artifacts")) {
                    if (noJson.path("format").asText().equals("BATCH")) {
                        layoutsManifesto.put("payloads/" + noJson.path("name").asText(),
                                catalogoDeContratos.layoutFor(produtoManifesto,
                                noJson.path("movement").asText(), noJson.path("direction").asText()));
                    }
                }
                bruto = obterConteudosDoManifesto(bruto, manifesto);
            } catch (IOException excecao) {
                throw erroDeValidacao("Manifesto invalido");
            }
        }

        String arquivoCompactado = montarArquivoZip(bruto);
        var servico = new ZipSanitizer(catalogoDeContratos);
        var inventario = servico.inspect(new ZipSanitizer.InspectRequest(arquivoCompactado));
        Set<Integer> selecionado = requisicao.selectedEntries() == null ? null
                : new HashSet<>(requisicao.selectedEntries());
        if (selecionado != null && (!requisicao.excludeOthers() || selecionado.isEmpty()
                || selecionado.size() != requisicao.selectedEntries().size()
                || selecionado.stream().anyMatch(indice -> indice == null || indice < 1
                    || indice > inventario.entries().size()))) {
            throw erroDeValidacao("Selecao de arquivos invalida");
        }

        Map<Integer, ZipSanitizer.Choice> escolhas = new HashMap<>();
        if (requisicao.entries() != null) {
            for (var escolha : requisicao.entries()) {
                if (escolha == null || escolha.index() < 1 || escolha.index() > inventario.entries().size()
                        || selecionado != null && !selecionado.contains(escolha.index()) || escolhas
                            .put(escolha.index(), escolha) != null) {
                    throw erroDeValidacao("Selecao de contrato invalida ou repetida");
                }
            }
        }

        var entradas = new ArrayList<Sanitizer.Input>();
        var metadados = new ArrayList<ZipSanitizer.Entry>();
        var nomes = new ArrayList<String>();
        var vazio = new ArrayList<File>();

        for (var entrada : inventario.entries()) {
            if (selecionado != null && !selecionado.contains(entrada.index())) {
                continue;
            }

            byte[] bytes = bruto.get(entrada.path());
            if (entrada.format().equals("EMPTY")) {
                vazio.add(new File("arquivo-" + entrada.index(), entrada.path(), "EMPTY", entrada.encoding(), null, null,
                        Base64.getEncoder().encodeToString(bytes)));
                continue;
            }

            var escolhaDaEntrada = escolhas.get(entrada.index());
            if (escolhaDaEntrada != null && escolhaDaEntrada.contract() == null && escolhaDaEntrada.layout() == null) {
                escolhaDaEntrada = null;
            }

            String esperado = layoutsManifesto.get(entrada.path());
            if (escolhaDaEntrada == null && esperado != null && entrada.candidates().contains(esperado)) {
                escolhaDaEntrada = new ZipSanitizer.Choice(entrada.index(), entrada.format(), entrada.encoding(),
                        null, esperado, false);
            }

            String contrato = escolhaDaEntrada == null ? entrada.contract() : escolhaDaEntrada.contract(),
                    layout = escolhaDaEntrada == null ? entrada.layout() : escolhaDaEntrada.layout();
            if (escolhaDaEntrada != null) {
                String candidato = entrada.format().equals("BATCH") ? layout : contrato;
                if (candidato == null || !entrada.candidates().contains(candidato)) {
                    throw erroDeValidacao("Contrato fora dos candidatos do arquivo " + entrada.index());
                }
            }
            if (escolhaDaEntrada == null && entrada.candidates().size() > 1) {
                throw erroDeValidacao("Selecione o contrato do arquivo " + entrada.index());
            }
            if (entrada.encoding() == null || !Set.of("XML", "JSON", "BATCH", "TEXT").contains(entrada.format())) {
                throw erroDeValidacao("Arquivo " + entrada.index() + ": formato ou encoding sem suporte");
            }

            String projetoRegra = contextoProduto != null && contextoProduto.startsWith("AC") ? contextoProduto : null;
            entradas.add(new Sanitizer.Input(entrada.format(), contrato, layout, entrada.encoding(),
                    Base64.getEncoder().encodeToString(bytes), projetoRegra));
            metadados.add(entrada);
            nomes.add(entrada.path());
        }
        if (entradas.isEmpty() && vazio.isEmpty()) {
            throw erroDeValidacao("Selecione arquivos");
        }

        var sanitizado = entradas.isEmpty() ? new Sanitizer.Result(List.of(), List.of(), List.of())
                : new Sanitizer(catalogoDeContratos).sanitize(new Sanitizer.Request(entradas, null));
        var arquivos = new ArrayList<File>();

        for (int indice = 0; indice < entradas.size(); indice++) {
            var entradaOriginal = entradas.get(indice);
            var saida = sanitizado.files().get(indice);
            arquivos.add(new File("arquivo-" + metadados.get(indice).index(), nomes.get(indice),
                    entradaOriginal.format(), entradaOriginal.encoding(),
                    entradaOriginal.contract(), entradaOriginal.layout(), saida.contentBase64()));
        }
        arquivos.addAll(vazio);
        arquivos.sort(Comparator.comparingInt(arquivo -> Integer.parseInt(arquivo.id().substring(8))));
        var relatorio = sanitizado.report()
                .stream()
                .map(alteracao -> new Sanitizer.Change(metadados.get(alteracao.file() - 1).index(), alteracao.field(),
                    alteracao.action(), alteracao.reason()))
                .toList();
        return montarMassa(arquivos, contextoProduto, sanitizado.warnings(), relatorio,
                selecionado != null && selecionado.size() < inventario.entries().size());
    }

    private Workspace montarMassa(List<File> arquivos, String contextoProduto, List<String> avisosSanitizador,
            List<Sanitizer.Change> relatorio, boolean parcial) {
        var analise = analisadorDeMassa.analisarMassa(arquivos, contextoProduto);
        var avisos = new ArrayList<>(avisosSanitizador);
        if (analise.parts().stream().anyMatch(parte -> parte.produto.isBlank())) {
            avisos.add(
                    "Produto nao identificado em parte da massa. Selecione o produto ao carregar arquivos sem seguradora.");
        }

        long desconhecido = analise.parts()
                .stream()
                .filter(parte -> parte.movimento.equals("ARQUIVO") && !parte.linhas.isEmpty())
                .count();
        if (desconhecido > 0) {
            avisos.add(desconhecido + " trecho(s) posicionais sem movimento identificado.");
        }
        if (parcial) {
            avisos.add("Arquivos excluidos na selecao nao fazem parte desta massa.");
        }

        return new Workspace(List.copyOf(arquivos), analise.cases(), List.copyOf(avisos), relatorio,
                catalogoDeContratos.hash(),
                contextoProduto);
    }
}
