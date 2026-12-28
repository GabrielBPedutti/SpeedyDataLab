package br.com.speedyofficer.datalab.scenario;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.files.MassaImporter;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.generation.Generator;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.payload.FileUploadJson;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;
import br.com.speedyofficer.datalab.validation.Validator;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static br.com.speedyofficer.datalab.model.Model.Check;
import static br.com.speedyofficer.datalab.model.Model.ScenarioBundle;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;
import static br.com.speedyofficer.datalab.scenario.ScenarioErrors.error;

/** Only sanitized payloads supply form values. Manifest spec/resolved are never hydrated. */
public final class ScenarioImport {

    public record Request(List<MassaImporter.FileInput> files, String zipBase64, String product, Long seed,
            LocalDate referenceDate, List<Integer> selectedEntries, boolean excludeOthers, boolean allowFilesOnly,
            List<ZipSanitizer.Choice> entries) {

        public Request(List<MassaImporter.FileInput> files, String zip, String product, Long seed, LocalDate date,
                List<Integer> selected, boolean exclude) {
            this(files, zip, product, seed, date, selected, exclude, false, null);
        }

        public Request(List<MassaImporter.FileInput> files, String zip, String product, Long seed, LocalDate date) {
            this(files, zip, product, seed, date, null, false);
        }

        public Request(List<MassaImporter.FileInput> files, String zip, String product) {
            this(files, zip, product, null, null);
        }
    }

    public record Result(ScenarioSpec spec, List<Sanitizer.Change> report, List<String> warnings, boolean partial,
            List<Integer> excludedEntries, List<MassaImporter.FileOutput> files) {
    }

    record Source(String name, String base64, String step, String movement, String direction) {

        PayloadSource payloadSource() {
            return new PayloadSource(name, step, movement, direction);
        }
    }

    private final Catalog catalog;

    public ScenarioImport(Catalog catalog) {
        this.catalog = catalog;
    }

    public Result load(Request request) {
        if (request == null || (request.files() != null) == (request.zipBase64() != null)) {
            throw error("Selecione arquivos ou um ZIP");
        }
        var sources = new ArrayList<Source>();
        var sourceIndexes = new IdentityHashMap<Source, Integer>();
        boolean ordered = true;
        var excluded = new ArrayList<Integer>();
        String hint = request.product(), manifestProduct = null;
        long seed = request.seed() == null ? 1589 : request.seed();
        LocalDate date = null;
        if (request.zipBase64() != null) {
            // The shared reader validates paths and decodes legacy/Unicode ZIP names.
            var entries = ZipSanitizer.readEntries(request.zipBase64());
            if (entries.containsKey("manifest.json")) {
                JsonNode manifest = tree(entries.get("manifest.json"));
                if (!manifest.path("steps").isArray() || !manifest.path("artifacts").isArray()
                        || !manifest.path("spec").isObject()) {
                    throw error("Manifesto de cenario invalido");
                }
                hint = manifest.path("spec").path("product").asText();
                manifestProduct = hint;
                catalog.product(hint);
                if (manifest.path("spec").path("seed").isIntegralNumber()) {
                    seed = manifest.path("spec").path("seed").longValue();
                }
                try {
                    date = Catalog.JSON.convertValue(manifest.path("spec").path("referenceDate"), LocalDate.class);
                } catch (Exception e) {
                    throw error("Data do manifesto invalida");
                }
                var artifacts = new HashMap<String, JsonNode>();
                for (JsonNode a : manifest.path("artifacts")) {
                    if (artifacts.put(a.path("name").asText(), a) != null) {
                        throw error("Artefato duplicado no manifesto");
                    }
                }
                var seenSteps = new HashSet<String>();
                var used = new HashSet<String>();
                for (JsonNode step : manifest.path("steps")) {
                    String id = step.path("id").asText();
                    if (!seenSteps.add(id)) {
                        throw error("Passo duplicado no manifesto");
                    }
                    for (JsonNode dep : step.path("dependsOn")) {
                        if (dep.asText().equals(id) || !seenSteps.contains(dep.asText())) {
                            throw error("Ordem dos passos contradiz as dependencias");
                        }
                    }
                    for (JsonNode name : step.path("artifacts")) {
                        String path = name.asText();
                        JsonNode meta = artifacts.get(path);
                        byte[] bytes = entries.get("payloads/" + path), base = entries.get("base/" + path);
                        if (meta == null || bytes == null || base == null || !used.add(path)
                                || !Synthetic.hash(bytes).equals(meta.path("sha256").asText())
                                || !Synthetic.hash(base).equals(meta.path("baseSha256").asText())) {
                            throw error("Artefatos ausentes, duplicados ou divergentes do manifesto");
                        }
                        if (!step.path("movement").asText().equals(meta.path("movement").asText())) {
                            throw error("Movimento divergente no manifesto");
                        }
                        sources.add(new Source(path, Base64.getEncoder().encodeToString(bytes), id,
                                meta.path("movement").asText(), meta.path("direction").asText()));
                    }
                }
                if (used.size() != artifacts.size() || entries.keySet()
                        .stream()
                        .anyMatch(p -> !p.equals("manifest.json") && !p.equals("validation.json")
                                && !used.stream().anyMatch(n -> p.equals("base/" + n) || p.equals("payloads/" + n)))) {
                    throw error("ZIP contem entradas fora do cenario");
                }
                if (entries.containsKey("validation.json")) {
                    JsonNode validation = tree(entries.get("validation.json"));
                    if (!validation.has("valid") || !validation.path("checks").isArray()) {
                        throw error("Relatorio de validacao invalido");
                    }
                }
            } else {
                Set<Integer> selected = request.selectedEntries() == null ? null
                        : new HashSet<>(request.selectedEntries());
                if (selected != null && (!request.excludeOthers() || selected.isEmpty()
                        || selected.size() != request.selectedEntries().size()
                        || selected.stream().anyMatch(i -> i == null || i < 1 || i > entries.size()))) {
                    throw error("Confirme a selecao e a exclusao dos arquivos de apoio");
                }
                int index = 0;
                for (var entry : entries.entrySet()) {
                    index++;
                    if (selected != null && !selected.contains(index)) {
                        excluded.add(index);
                        continue;
                    }
                    var source = new Source(entry.getKey(), Base64.getEncoder().encodeToString(entry.getValue()), null,
                            null, null);
                    sources.add(source);
                    sourceIndexes.put(source, index);
                }
            }
        } else {
            for (var file : request.files()) {
                var source = new Source(file.name(), file.contentBase64(), null, null, null);
                sources.add(source);
                sourceIndexes.put(source, sources.size());
            }
        }
        if (sources.isEmpty()) {
            throw error("Selecione arquivos de movimentos");
        }
        for (Source source : sources) {
            if (source.base64() == null) {
                throw error("Arquivo nao informado");
            }
            try {
                Base64.getDecoder().decode(source.base64());
            } catch (IllegalArgumentException e) {
                throw error("Conteudo base64 invalido");
            }
        }
        if (sources.stream().allMatch(s -> s.step() == null) && sources.size() > 1) {
            for (Source s : sources) {
                if (ordinal(s.name()) == null) {
                    if (!request.allowFilesOnly()) {
                        throw error(
                                "Nao foi possivel identificar a ordem: use arquivos em pastas Passo 01, Passo 02 ou o ZIP do cenario");
                    }
                    ordered = false;
                }
            }
            if (ordered) {
                sources.sort(Comparator.<Source>comparingInt(s -> ordinal(s.name()))
                        .thenComparingInt(s -> s.name().toLowerCase(Locale.ROOT).contains("hdi2std_") ? 1 : 0));
            }
        }
        var input = sources.stream().map(s -> new MassaImporter.FileInput(s.name(), s.base64())).toList();
        // Select a positional contract only inside the inspect candidates, with explicit product context.
        var choices = new HashMap<Integer, ZipSanitizer.Choice>();
        if (hint != null) {
            catalog.product(hint);
            String archive = archive(input);
            var inventory = new ZipSanitizer(catalog).inspect(new ZipSanitizer.InspectRequest(archive));
            for (var entry : inventory.entries()) {
                if (entry.format().equals("BATCH")
                        && (entry.layout() == null || !entry.layout().startsWith(hint + "-"))) {
                    Source s = sources.get(entry.index() - 1);
                    String movement = s.movement() == null ? ScenarioNames.filenameMovement(s.name()) : s.movement();
                    String direction = s.direction() == null
                            ? (s.name().toLowerCase(Locale.ROOT).contains("envio_") ? "IDA" : "VOLTA")
                            : s.direction();
                    var matches = new ArrayList<String>();
                    for (String m : movement == null ? List.of("EMISSAO", "PARCELA", "COMISSAO", "RECUSA")
                            : List.of(movement)) {
                        String layout = catalog.layoutFor(hint, m, direction);
                        if (entry.candidates().contains(layout) && !matches.contains(layout)) {
                            matches.add(layout);
                        }
                    }
                    if (matches.size() == 1 && entry.encoding() != null) {
                        choices.put(entry.index(), new ZipSanitizer.Choice(entry.index(), "BATCH", entry.encoding(),
                                null, matches.get(0), false));
                    }
                }
            }
        }
        if (request.entries() != null) {
            var inventory = new ZipSanitizer(catalog).inspect(new ZipSanitizer.InspectRequest(archive(input)));
            var selected = new HashMap<Integer, ZipSanitizer.Choice>();
            for (var choice : request.entries()) {
                if (choice.index() < 1 || selected.put(choice.index(), choice) != null) {
                    throw error("Selecao de contrato invalida");
                }
            }
            for (int i = 0; i < sources.size(); i++) {
                var choice = selected.remove(sourceIndexes.get(sources.get(i)));
                if (choice == null) {
                    continue;
                }
                var entry = inventory.entries().get(i);
                String candidate = entry.format().equals("BATCH") ? choice.layout() : choice.contract();
                if (candidate == null || !entry.candidates().contains(candidate)) {
                    throw error("Selecao de contrato contradiz o arquivo");
                }
                choices.put(i + 1, new ZipSanitizer.Choice(i + 1, entry.format(), entry.encoding(), choice.contract(),
                        choice.layout(), false, choice.project()));
            }
            if (!selected.isEmpty()) {
                throw error("Selecao de contrato fora dos arquivos incluidos");
            }
        }
        String ruleProject = manifestProduct != null ? manifestProduct : hint;
        var sanitized = new MassaImporter(catalog).load(new MassaImporter.Request(input, null), choices,
                ruleProject != null && ruleProject.startsWith("AC") ? ruleProject : null);
        var loadedFiles = new ArrayList<MassaImporter.FileOutput>();
        if (request.allowFilesOnly()) {
            for (int i = 0; i < sources.size(); i++) {
                var file = sanitized.files().get(i);
                String name = sources.get(i).name();
                if (name == null || name.isBlank()) {
                    name = file.name();
                }
                loadedFiles.add(new MassaImporter.FileOutput(name, file.format(), file.encoding(), file.contract(),
                        file.layout(), file.contentBase64()));
            }
        }
        if (!ordered) {
            return filesOnly(sanitized, loadedFiles, excluded,
                    "Ordem dos movimentos nao identificada. Arquivos carregados sem jornada.");
        }
        try {

            var parser = new ScenarioPayloadParser(catalog);
            var decoded = new ArrayList<ScenarioPayloadParser.Item>();
            for (int i = 0; i < sources.size(); i++) {
                decoded.addAll(parser.parse(sanitized.files().get(i), sources.get(i).payloadSource(), hint));
            }
            if (Math.abs((double) seed) > 9007199254740991d) {
                throw error("Seed fora dos limites da interface");
            }
            ScenarioSpec spec = ScenarioAssembler.assemble(decoded, seed, date, request.referenceDate());
            if (manifestProduct != null && !manifestProduct.equals(spec.product())) {
                throw error("Produto do manifesto contradiz os arquivos");
            }
            // Ensure this is an editable supported scenario, not a partly converted file set.
            ScenarioBundle generated = new Generator(catalog).generate(spec);
            var validation = new Validator(catalog).validate(generated, true);
            var warnings = new ArrayList<>(sanitized.warnings());
            if (!validation.valid()) {
                warnings.add("A massa sanitizada preserva inconsistencias do arquivo de origem: " + validation.checks()
                        .stream()
                        .filter(c -> c.severity().equals("ERROR"))
                        .map(Check::code)
                        .distinct()
                        .limit(8)
                        .toList());
            }
            if (!excluded.isEmpty()) {
                warnings.add("RESULTADO PARCIAL: " + excluded.size() + " entradas excluidas pelo operador.");
            }
            return new Result(spec, sanitized.report(), List.copyOf(warnings), !excluded.isEmpty(),
                    List.copyOf(excluded), List.copyOf(loadedFiles));
        } catch (IllegalArgumentException e) {
            if (!request.allowFilesOnly() || manifestProduct != null) {
                throw e;
            }
            return filesOnly(sanitized, loadedFiles, excluded,
                    "Arquivos sanitizados carregados sem jornada: " + e.getMessage());
        }
    }

    private Result filesOnly(MassaImporter.Result sanitized, List<MassaImporter.FileOutput> files,
            List<Integer> excluded, String reason) {
        var warnings = new ArrayList<>(sanitized.warnings());
        warnings.add(reason);
        if (!excluded.isEmpty()) {
            warnings.add("RESULTADO PARCIAL: " + excluded.size() + " entradas excluidas pelo operador.");
        }
        return new Result(null, sanitized.report(), List.copyOf(warnings), !excluded.isEmpty(), List.copyOf(excluded),
                List.copyOf(files));
    }

    public static Integer ordinal(String name) {
        return ScenarioNames.ordinal(name);
    }

    private static JsonNode tree(byte[] bytes) {
        try {
            return FileUploadJson.mapperCopy()
                    .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .readTree(bytes);
        } catch (Exception e) {
            throw error("Metadados de cenario invalidos");
        }
    }

    private static String archive(List<MassaImporter.FileInput> files) {
        try {
            var out = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(out)) {
                int i = 0;
                for (var f : files) {
                    zip.putNextEntry(new ZipEntry((++i) + "/arquivo"));
                    zip.write(Base64.getDecoder().decode(f.contentBase64()));
                    zip.closeEntry();
                }
            }
            return Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (IOException e) {
            throw error("Falha lendo arquivos");
        }
    }
}
