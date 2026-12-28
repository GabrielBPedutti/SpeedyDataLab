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

    private final Catalog catalog;

    public MassaImporter(Catalog catalog) {
        this.catalog = catalog;
    }

    public Result load(Request request) {
        return load(request, Map.of());
    }

    Result load(Request request, Map<Integer, ZipSanitizer.Choice> selections) {
        return load(request, selections, null);
    }

    public Result load(Request request, Map<Integer, ZipSanitizer.Choice> selections, String project) {
        if (request == null || (request.zipBase64() != null) == (request.files() != null)) {
            throw new IllegalArgumentException("Selecione arquivos ou um ZIP");
        }
        String archive = request.zipBase64();
        if (archive == null) {
            if (request.files().isEmpty()) {
                throw new IllegalArgumentException("Selecione ao menos um arquivo");
            }
            try {
                var buffer = new ByteArrayOutputStream();
                try (var zip = new ZipOutputStream(buffer)) {
                    int index = 0;
                    for (var file : request.files()) {
                        if (file.contentBase64() == null) {
                            throw new IllegalArgumentException("Arquivo nao informado");
                        }
                        byte[] bytes = Base64.getDecoder().decode(file.contentBase64());
                        String name = file.name() == null ? "arquivo" : file.name().replace('\\', '/');
                        name = name.substring(name.lastIndexOf('/') + 1);
                        zip.putNextEntry(new ZipEntry((++index) + "/" + name));
                        zip.write(bytes);
                        zip.closeEntry();
                    }
                }
                archive = Base64.getEncoder().encodeToString(buffer.toByteArray());
            } catch (IOException e) {
                throw new IllegalArgumentException("Falha lendo arquivos");
            }
        }
        var service = new ZipSanitizer(catalog);
        var inventory = service.inspect(new ZipSanitizer.InspectRequest(archive));
        var choices = new ArrayList<ZipSanitizer.Choice>();
        for (var entry : inventory.entries()) {
            var selected = selections.get(entry.index());
            if (selected != null) {
                String candidate = entry.format().equals("BATCH") ? selected.layout() : selected.contract();
                if (candidate == null || !entry.candidates().contains(candidate)) {
                    throw new IllegalArgumentException("Selecao de contrato contradiz o arquivo");
                }
                if (project != null && selected.project() != null && !project.equals(selected.project())) {
                    throw new IllegalArgumentException("Projeto da entrada contradiz a massa");
                }
                choices.add(new ZipSanitizer.Choice(selected.index(), selected.format(), selected.encoding(),
                        selected.contract(), selected.layout(), selected.exclude(),
                        project != null ? project : selected.project()));
                continue;
            }
            boolean known = entry.encoding() != null && entry.candidates().size() <= 1 && switch (entry.format()) {
                case "JSON" -> entry.contract() != null;
                case "XML" -> true;
                case "BATCH" -> entry.layout() != null;
                case "TEXT" ->
                    Set.of("RVL-Observacao", "URL-Redacted").contains(entry.contract() == null ? "" : entry.contract());
                case "EMPTY" -> true;
                default -> false;
            };
            if (!known) {
                throw new IllegalArgumentException(
                        "Arquivo " + entry.index() + ": " + Objects.requireNonNullElse(entry.diagnostic(),
                                "Tipo, contrato ou codificação desconhecidos ou ambíguos. Massa não carregada."));
            }
            choices.add(new ZipSanitizer.Choice(entry.index(), entry.format(), entry.encoding(), entry.contract(),
                    entry.layout(), false, project));
        }
        var sanitized = service.sanitize(new ZipSanitizer.Request(archive, choices, null, null, false));
        if (sanitized.partial()) {
            throw new IllegalArgumentException("Massa parcial nao pode ser carregada");
        }
        var output = new ArrayList<FileOutput>();
        try (var zip = new ZipInputStream(
                new ByteArrayInputStream(Base64.getDecoder().decode(sanitized.contentBase64())))) {
            ZipEntry file;
            int index = 0;
            while ((file = zip.getNextEntry()) != null) {
                var metadata = inventory.entries().get(index++);
                output.add(new FileOutput(file.getName(), metadata.format(), metadata.encoding(),
                        selections.containsKey(metadata.index()) ? selections.get(metadata.index()).contract()
                                : metadata.contract(),
                        selections.containsKey(metadata.index()) ? selections.get(metadata.index()).layout()
                                : metadata.layout(),
                        Base64.getEncoder().encodeToString(zip.readAllBytes())));
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Falha lendo resultado sanitizado");
        }
        return new Result(List.copyOf(output), sanitized.report(), sanitized.warnings());
    }
}
