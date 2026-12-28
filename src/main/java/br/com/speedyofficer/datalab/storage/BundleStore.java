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

    private final Path root;

    public BundleStore(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public Path root() {
        return root;
    }

    public Path export(ScenarioBundle bundle) throws IOException {
        Path dir = directory(bundle.id());
        Files.createDirectories(dir.resolve("base"));
        Files.createDirectories(dir.resolve("payloads"));
        for (Artifact a : bundle.artifacts()) {
            Path actual = safe(dir.resolve("payloads"), a.name()), base = safe(dir.resolve("base"), a.name());
            Files.write(actual, Base64.getDecoder().decode(a.contentBase64()));
            Files.write(base, Base64.getDecoder().decode(a.baseContentBase64()));
        }
        Files.write(dir.resolve("manifest.json"),
                Catalog.JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(bundle));
        Files.write(dir.resolve("validation.json"), Catalog.JSON.writerWithDefaultPrettyPrinter()
                .writeValueAsBytes(new Validator(new Catalog()).validate(bundle, false)));
        return dir;
    }

    public Path directory(String id) {
        if (id == null || !id.matches("[a-f0-9]{24}")) {
            throw new IllegalArgumentException("ID invalido");
        }
        return root.resolve("bundles").resolve(id);
    }

    public ScenarioBundle load(String id) throws IOException {
        return FileUploadJson.read(directory(id).resolve("manifest.json").toFile(), ScenarioBundle.class);
    }

    public byte[] zip(String id) throws IOException {
        Path dir = directory(id);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes); var paths = Files.walk(dir)) {
            for (Path p : paths.filter(Files::isRegularFile).sorted().toList()) {
                String name = dir.relativize(p).toString().replace('\\', '/');
                ZipEntry entry = new ZipEntry(name);
                entry.setTime(0);
                zip.putNextEntry(entry);
                Files.copy(p, zip);
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    public static Path safe(Path root, String name) {
        Path path = root.resolve(name).normalize();
        if (!path.startsWith(root.normalize()) || Path.of(name).isAbsolute()) {
            throw new IllegalArgumentException("Caminho fora do destino");
        }
        return path;
    }
}
