package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Case;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Edit;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.ExportRequest;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.ExportResult;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.File;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Part;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Slot;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.montarArquivoZip;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.decodificar;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.codificar;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.erroDeValidacao;

final class WorkspaceExporter {

    private final Catalog catalogoDeContratos;
    private final WorkspaceAnalyzer analisadorDeMassa;

    WorkspaceExporter(Catalog catalogo, WorkspaceAnalyzer analisador) {
        this.catalogoDeContratos = catalogo;
        this.analisadorDeMassa = analisador;
    }

    ExportResult exportarMassa(ExportRequest requisicao) {
        if (requisicao == null || requisicao.workspace() == null) {
            throw erroDeValidacao("Massa nao informada");
        }

        var massa = requisicao.workspace();
        if (!catalogoDeContratos.hash().equals(massa.catalogHash())) {
            throw erroDeValidacao("Catalogo alterado; carregue a massa novamente");
        }
        if (massa.productContext() != null) {
            catalogoDeContratos.product(massa.productContext());
        }

        var analise = analisadorDeMassa.analisarMassa(massa.files(), massa.productContext());
        Case selecionado = null;
        if (requisicao.caseId() != null) {
            selecionado = analise.cases()
                    .stream()
                    .filter(caso -> caso.id().equals(requisicao.caseId()))
                    .findFirst()
                    .orElseThrow(() -> erroDeValidacao("Proposta nao encontrada"));
        }

        Set<String> partesPermitidas = new HashSet<>();
        if (selecionado != null) {
            analise.caseParts().get(selecionado.id()).forEach(parte -> partesPermitidas.add(parte.id));
        }

        Map<String, List<Edit>> porArquivo = new LinkedHashMap<>();
        Set<String> vistos = new HashSet<>(), alvosEncontrados = new HashSet<>();

        for (Edit edicao : requisicao.edits() == null ? List.<Edit>of() : requisicao.edits()) {
            Slot posicao = analise.slots().get(edicao.fieldId());
            if (posicao == null || !posicao.field().editable() || !vistos.add(edicao.fieldId())) {
                throw erroDeValidacao("Campo nao editavel ou repetido");
            }
            if (selecionado != null && analise.parts()
                    .stream()
                    .noneMatch(parte -> partesPermitidas.contains(parte.id) && parte.posicoes.contains(posicao))) {
                throw erroDeValidacao("Edicao fora da proposta selecionada");
            }
            if (edicao.value() == null) {
                throw erroDeValidacao("Valor nao informado");
            }

            for (Slot alvo : analise.aliases().getOrDefault(edicao.fieldId(), List.of(posicao))) {
                if (!alvosEncontrados.add(alvo.field().id())) {
                    throw erroDeValidacao("Campo alterado mais de uma vez");
                }
                WorkspaceEditor.validarEdicao(alvo, edicao.value());
                porArquivo.computeIfAbsent(alvo.fileId(), chave -> new ArrayList<>())
                        .add(new Edit(alvo.field().id(), edicao.value()));
            }
        }

        var saidas = new ArrayList<File>();
        for (File arquivoParaExportar : massa.files()) {
            List<Part> partesDoArquivo = analise.parts().stream().filter(parte ->
                    parte.idArquivo.equals(arquivoParaExportar.id())).toList();
            if (selecionado != null && partesDoArquivo.stream().noneMatch(parte -> partesPermitidas.contains(parte.id))) {
                continue;
            }

            String texto = decodificar(arquivoParaExportar);
            String editado = WorkspaceEditor.aplicarEdicoes(arquivoParaExportar, texto,
                    porArquivo.getOrDefault(arquivoParaExportar.id(), List.of()),
                    analise.slots());
            if (selecionado != null && partesDoArquivo.stream().anyMatch(parte -> !partesPermitidas.contains(parte.id))) {
                if (arquivoParaExportar.format().equals("BATCH")) {
                    editado = WorkspaceEditor.selecionarLinhas(arquivoParaExportar, editado, partesDoArquivo,
                            partesPermitidas);
                } else if (arquivoParaExportar.format().equals("XML")) {
                    editado = WorkspaceEditor.selecionarPartesXml(editado, partesDoArquivo, partesPermitidas);
                }
            }
            saidas.add(new File(arquivoParaExportar.id(), arquivoParaExportar.name(), arquivoParaExportar.format(),
                    arquivoParaExportar.encoding(), arquivoParaExportar.contract(), arquivoParaExportar.layout(),
                    Base64.getEncoder().encodeToString(codificar(arquivoParaExportar, editado))));
        }
        if (saidas.isEmpty()) {
            throw erroDeValidacao("Nenhum arquivo na proposta selecionada");
        }

        var bruto = new LinkedHashMap<String, byte[]>();
        for (File arquivo : saidas) {
            bruto.put(arquivo.name(), Base64.getDecoder().decode(arquivo.contentBase64()));
        }

        return new ExportResult("massa.zip", montarArquivoZip(bruto), List.copyOf(saidas), List.of());
    }
}
