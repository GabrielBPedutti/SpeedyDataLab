package br.com.speedyofficer.datalab.storage;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.payload.FileUploadJson;
import br.com.speedyofficer.datalab.validation.Validator;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static br.com.speedyofficer.datalab.model.Model.*;

public final class BundleStore {

    private final Path diretorioRaiz;

    public BundleStore(Path raiz) {
        this.diretorioRaiz = raiz.toAbsolutePath().normalize();
    }

    public Path root() {
        return diretorioRaiz;
    }

    public Path export(ScenarioBundle bundle) throws IOException {
        Path diretorio = directory(bundle.id());
        Files.createDirectories(diretorio.resolve("base"));
        Files.createDirectories(diretorio.resolve("payloads"));

        for (Artifact artefato : bundle.artifacts()) {
            Path obtido = safe(diretorio.resolve("payloads"), artefato.name()), base = safe(diretorio.resolve("base"),
                    artefato.name());
            Files.write(obtido, Base64.getDecoder().decode(artefato.contentBase64()));
            Files.write(base, Base64.getDecoder().decode(artefato.baseContentBase64()));
        }
        Files.write(diretorio.resolve("manifest.json"),
                Catalog.JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(bundle));
        Files.write(diretorio.resolve("validation.json"), Catalog.JSON.writerWithDefaultPrettyPrinter()
                .writeValueAsBytes(new Validator(new Catalog()).validate(bundle, false)));
        return diretorio;
    }

    public Path directory(String id) {
        if (id == null || !id.matches("[a-f0-9]{24}")) {
            throw new IllegalArgumentException("ID invalido");
        }

        return diretorioRaiz.resolve("bundles").resolve(id);
    }

    public ScenarioBundle load(String id) throws IOException {
        return FileUploadJson.read(directory(id).resolve("manifest.json").toFile(), ScenarioBundle.class);
    }

    public byte[] zip(String id) throws IOException {
        Path diretorio = directory(id);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        try (ZipOutputStream zip = new ZipOutputStream(bytes); var caminhos = Files.walk(diretorio)) {
            for (Path caminho : caminhos.filter(Files::isRegularFile).sorted().toList()) {
                String nome = diretorio.relativize(caminho).toString().replace('\\', '/');
                ZipEntry entrada = new ZipEntry(nome);
                entrada.setTime(0);
                zip.putNextEntry(entrada);
                Files.copy(caminho, zip);
                zip.closeEntry();
            }
        }

        return bytes.toByteArray();
    }

    public static Path safe(Path root, String name) {
        Path caminho = root.resolve(name).normalize();
        if (!caminho.startsWith(root.normalize()) || Path.of(name).isAbsolute()) {
            throw new IllegalArgumentException("Caminho fora do destino");
        }

        return caminho;
    }
}
