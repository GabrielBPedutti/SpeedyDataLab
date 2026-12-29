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

    private final Catalog catalogoDeContratos;

    public FileSanitization(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    public Inspection inspect(Request request) {
        if (request == null || request.contentBase64() == null) {
            throw new IllegalArgumentException("Arquivo nao informado");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(request.contentBase64());
        } catch (Exception excecao) {
            throw new IllegalArgumentException("Arquivo invalido");
        }

        try {
            var bytesDeSaida = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(bytesDeSaida)) {
                zip.putNextEntry(new ZipEntry("arquivo"));
                zip.write(bytes);
                zip.closeEntry();
            }

            var entrada = new ZipSanitizer(catalogoDeContratos)
                    .inspect(new ZipSanitizer.InspectRequest(Base64.getEncoder().encodeToString(bytesDeSaida.toByteArray())))
                    .entries()
                    .get(0);
            return new Inspection(entrada.format(), entrada.encoding(), entrada.contract(), entrada.layout(),
                    entrada.candidates(), entrada.size(), entrada.diagnostic());
        } catch (IOException excecao) {
            throw new IllegalArgumentException("Falha lendo arquivo");
        }
    }

    public MassaImporter.Result sanitize(Request request) {
        var detectado = inspect(request);
        var entrada = new MassaImporter.Request(
                List.of(new MassaImporter.FileInput(request.name(), request.contentBase64())), null);
        if (detectado.diagnostic() != null && (detectado.format().equals("UNSUPPORTED")
                || detectado.candidates().isEmpty() && detectado.format().equals("JSON"))) {
            throw new IllegalArgumentException(detectado.diagnostic());
        }

        String contrato = request.contract();
        if (contrato == null && request.project() != null && "JSON".equals(detectado.format())) {
            contrato = detectado.contract();
        }
        if (contrato == null && request.layout() == null) {
            return restaurarNomeOriginal(request, new MassaImporter(catalogoDeContratos).load(entrada));
        }
        if (detectado.encoding() == null) {
            throw new IllegalArgumentException("Encoding desconhecido; arquivo nao sanitizado");
        }

        var escolha = new ZipSanitizer.Choice(1, detectado.format(), detectado.encoding(), contrato, request.layout(),
                false, request.project());
        return restaurarNomeOriginal(request, new MassaImporter(catalogoDeContratos).carregar(entrada,
                Map.of(1, escolha)));
    }

    private MassaImporter.Result restaurarNomeOriginal(Request requisicao, MassaImporter.Result resultado) {
        var arquivo = resultado.files().get(0);
        String nome = requisicao.name() == null ? arquivo.name() : requisicao.name().replace('\\', '/');
        nome = nome.substring(nome.lastIndexOf('/') + 1);
        if (nome.isBlank()) {
            nome = arquivo.name();
        }

        return new MassaImporter.Result(List.of(new MassaImporter.FileOutput(nome, arquivo.format(), arquivo.encoding(),
                arquivo.contract(), arquivo.layout(), arquivo.contentBase64())), resultado.report(), resultado.warnings());
    }
}
