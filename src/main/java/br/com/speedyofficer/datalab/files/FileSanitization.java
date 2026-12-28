package br.com.speedyofficer.datalab.files;

import br.com.speedyofficer.datalab.catalog.Catalog;

import java.util.*;
import java.io.*;
import java.util.zip.*;

/** Single-file inspection uses the same contracts and limits as ZIP inspection. */
public final class FileSanitization {

    public record Request(String name, String contentBase64, String contract, String layout, String project) {

        public Request(String name, String contentBase64, String contract, String layout) {
            this(name, contentBase64, contract, layout, null);
        }
    }

    public record Inspection(String format, String encoding, String contract, String layout, List<String> candidates,
            int size, String diagnostic) {
    }

    private final Catalog catalog;

    public FileSanitization(Catalog catalog) {
        this.catalog = catalog;
    }

    public Inspection inspect(Request request) {
        if (request == null || request.contentBase64() == null) {
            throw new IllegalArgumentException("Arquivo nao informado");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(request.contentBase64());
        } catch (Exception e) {
            throw new IllegalArgumentException("Arquivo invalido");
        }
        try {
            var out = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(out)) {
                zip.putNextEntry(new ZipEntry("arquivo"));
                zip.write(bytes);
                zip.closeEntry();
            }
            var entry = new ZipSanitizer(catalog)
                    .inspect(new ZipSanitizer.InspectRequest(Base64.getEncoder().encodeToString(out.toByteArray())))
                    .entries()
                    .get(0);
            return new Inspection(entry.format(), entry.encoding(), entry.contract(), entry.layout(),
                    entry.candidates(), entry.size(), entry.diagnostic());
        } catch (IOException e) {
            throw new IllegalArgumentException("Falha lendo arquivo");
        }
    }

    public MassaImporter.Result sanitize(Request request) {
        var detected = inspect(request);
        var input = new MassaImporter.Request(
                List.of(new MassaImporter.FileInput(request.name(), request.contentBase64())), null);
        if (detected.diagnostic() != null && (detected.format().equals("UNSUPPORTED")
                || detected.candidates().isEmpty() && detected.format().equals("JSON"))) {
            throw new IllegalArgumentException(detected.diagnostic());
        }
        String contract = request.contract();
        if (contract == null && request.project() != null && "JSON".equals(detected.format())) {
            contract = detected.contract();
        }
        if (contract == null && request.layout() == null) {
            return originalName(request, new MassaImporter(catalog).load(input));
        }
        if (detected.encoding() == null) {
            throw new IllegalArgumentException("Encoding desconhecido; arquivo nao sanitizado");
        }
        var choice = new ZipSanitizer.Choice(1, detected.format(), detected.encoding(), contract, request.layout(),
                false, request.project());
        return originalName(request, new MassaImporter(catalog).load(input, Map.of(1, choice)));
    }

    private MassaImporter.Result originalName(Request request, MassaImporter.Result result) {
        var file = result.files().get(0);
        String name = request.name() == null ? file.name() : request.name().replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        if (name.isBlank()) {
            name = file.name();
        }
        return new MassaImporter.Result(List.of(new MassaImporter.FileOutput(name, file.format(), file.encoding(),
                file.contract(), file.layout(), file.contentBase64())), result.report(), result.warnings());
    }
}
