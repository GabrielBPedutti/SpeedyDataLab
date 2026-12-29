package br.com.speedyofficer.datalab.files;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Identification and sanitization finish before any editable content is returned. */
public final class MassaImporter {

    public record FileInput(String name, String contentBase64) {
    }

    public record Request(List<FileInput> files, String zipBase64) {
    }

    public record FileOutput(String name, String format, String encoding, String contract, String layout,
            String contentBase64) {
    }

    public record Result(List<FileOutput> files, List<Sanitizer.Change> report, List<String> warnings) {
    }

    private final Catalog catalogoDeContratos;

    public MassaImporter(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    public Result load(Request request) {
        return carregar(request, Map.of());
    }

    Result carregar(Request requisicao, Map<Integer, ZipSanitizer.Choice> selecoes) {
        return load(requisicao, selecoes, null);
    }

    public Result load(Request request, Map<Integer, ZipSanitizer.Choice> selections, String project) {
        if (request == null || (request.zipBase64() != null) == (request.files() != null)) {
            throw new IllegalArgumentException("Selecione arquivos ou um ZIP");
        }

        String arquivoCompactado = request.zipBase64();
        if (arquivoCompactado == null) {
            if (request.files().isEmpty()) {
                throw new IllegalArgumentException("Selecione ao menos um arquivo");
            }

            try {
                var buffer = new ByteArrayOutputStream();
                try (var zip = new ZipOutputStream(buffer)) {
                    int indice = 0;
                    for (var arquivo : request.files()) {
                        if (arquivo.contentBase64() == null) {
                            throw new IllegalArgumentException("Arquivo nao informado");
                        }

                        byte[] bytes = Base64.getDecoder().decode(arquivo.contentBase64());
                        String nome = arquivo.name() == null ? "arquivo" : arquivo.name().replace('\\', '/');
                        nome = nome.substring(nome.lastIndexOf('/') + 1);
                        zip.putNextEntry(new ZipEntry((++indice) + "/" + nome));
                        zip.write(bytes);
                        zip.closeEntry();
                    }
                }
                arquivoCompactado = Base64.getEncoder().encodeToString(buffer.toByteArray());
            } catch (IOException excecao) {
                throw new IllegalArgumentException("Falha lendo arquivos");
            }
        }

        var servico = new ZipSanitizer(catalogoDeContratos);
        var inventario = servico.inspect(new ZipSanitizer.InspectRequest(arquivoCompactado));
        var escolhas = new ArrayList<ZipSanitizer.Choice>();

        for (var entrada : inventario.entries()) {
            var selecionado = selections.get(entrada.index());
            if (selecionado != null) {
                String candidato = entrada.format().equals("BATCH") ? selecionado.layout() : selecionado.contract();
                if (candidato == null || !entrada.candidates().contains(candidato)) {
                    throw new IllegalArgumentException("Selecao de contrato contradiz o arquivo");
                }
                if (project != null && selecionado.project() != null && !project.equals(selecionado.project())) {
                    throw new IllegalArgumentException("Projeto da entrada contradiz a massa");
                }
                escolhas.add(new ZipSanitizer.Choice(selecionado.index(), selecionado.format(), selecionado.encoding(),
                        selecionado.contract(), selecionado.layout(), selecionado.exclude(),
                        project != null ? project : selecionado.project()));
                continue;
            }

            boolean identificacaoInequivoca = entrada.encoding() != null && entrada.candidates().size() <= 1
                    && switch (entrada.format()) {
                case "JSON" -> entrada.contract() != null;
                case "XML" -> true;
                case "BATCH" -> entrada.layout() != null;
                case "TEXT" ->
                    Set.of("RVL-Observacao", "URL-Redacted").contains(entrada.contract() == null ? "" : entrada.contract());
                case "EMPTY" -> true;
                default -> false;
            };
            if (!identificacaoInequivoca) {
                throw new IllegalArgumentException(
                        "Arquivo " + entrada.index() + ": " + Objects.requireNonNullElse(entrada.diagnostic(),
                                "Tipo, contrato ou codificação desconhecidos ou ambíguos. Massa não carregada."));
            }
            escolhas.add(new ZipSanitizer.Choice(entrada.index(), entrada.format(), entrada.encoding(), entrada.contract(),
                    entrada.layout(), false, project));
        }

        var sanitizado = servico.sanitize(new ZipSanitizer.Request(arquivoCompactado, escolhas, null, null, false));
        if (sanitizado.partial()) {
            throw new IllegalArgumentException("Massa parcial nao pode ser carregada");
        }

        var saida = new ArrayList<FileOutput>();
        try (var zip = new ZipInputStream(
                new ByteArrayInputStream(Base64.getDecoder().decode(sanitizado.contentBase64())))) {
            ZipEntry arquivo;
            int indice = 0;

            while ((arquivo = zip.getNextEntry()) != null) {
                var metadados = inventario.entries().get(indice++);
                saida.add(new FileOutput(arquivo.getName(), metadados.format(), metadados.encoding(),
                        selections.containsKey(metadados.index()) ? selections.get(metadados.index()).contract()
                                : metadados.contract(),
                        selections.containsKey(metadados.index()) ? selections.get(metadados.index()).layout()
                                : metadados.layout(),
                        Base64.getEncoder().encodeToString(zip.readAllBytes())));
            }
        } catch (IOException excecao) {
            throw new IllegalArgumentException("Falha lendo resultado sanitizado");
        }

        return new Result(List.copyOf(saida), sanitizado.report(), sanitizado.warnings());
    }
}
