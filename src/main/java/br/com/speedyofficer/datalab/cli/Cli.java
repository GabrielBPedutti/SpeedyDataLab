package br.com.speedyofficer.datalab.cli;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.execution.CampaignEngine;
import br.com.speedyofficer.datalab.execution.ExecutionEngine;
import br.com.speedyofficer.datalab.generation.Generator;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;
import br.com.speedyofficer.datalab.storage.BundleStore;
import br.com.speedyofficer.datalab.validation.Validator;

import java.nio.file.*;
import java.util.*;
import static br.com.speedyofficer.datalab.model.Model.*;

public final class Cli {

    public static void main(String[] args) throws Exception {
        Catalog catalog = new Catalog();
        BundleStore store = new BundleStore(Path.of("output"));
        Generator generator = new Generator(catalog);
        Validator validator = new Validator(catalog);
        ExecutionEngine runner = new ExecutionEngine(store, Path.of("config/environments.json"));
        if (args.length == 0) {
            throw new IllegalArgumentException(
                    "catalog | generate spec.json | validate manifest.json | run id ambiente [--dry-run] | fuzz campaign.json | replay id | reduce id");
        }
        Object result;
        switch (args[0]) {
            case "sanitize": {
                if (args.length != 3) {
                    throw new IllegalArgumentException("sanitize request.json diretorio-saida");
                }
                var sanitized = new Sanitizer(catalog)
                        .sanitize(Catalog.JSON.readValue(Path.of(args[1]).toFile(), Sanitizer.Request.class));
                Path destination = Path.of(args[2]);
                Files.createDirectories(destination);
                for (var file : sanitized.files()) {
                    Path output = destination.resolve(file.name());
                    if (Files.exists(output)) {
                        throw new IllegalArgumentException("Arquivo de saida ja existe");
                    }
                    Files.write(output, Base64.getDecoder().decode(file.contentBase64()),
                            StandardOpenOption.CREATE_NEW);
                }
                Files.write(destination.resolve("report.json"), Catalog.JSON.writerWithDefaultPrettyPrinter()
                        .writeValueAsBytes(Map.of("report", sanitized.report(), "warnings", sanitized.warnings())),
                        StandardOpenOption.CREATE_NEW);
                result = Map.of("files", sanitized.files().size(), "directory",
                        destination.toAbsolutePath().toString());
                break;
            }
            case "catalog":
                result = catalog.inventory();
                break;
            case "generate": {
                ScenarioBundle b = generator
                        .generate(Catalog.JSON.readValue(Path.of(args[1]).toFile(), ScenarioSpec.class));
                ValidationResult v = validator.validate(b, true);
                if (!v.valid()) {
                    throw new IllegalArgumentException("Base invalida: " + v.checks());
                }
                store.export(b);
                result = b;
                break;
            }
            case "validate": {
                ValidationResult v = validator
                        .validate(Catalog.JSON.readValue(Path.of(args[1]).toFile(), ScenarioBundle.class), false);
                System.out.println(Catalog.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(v));
                if (!v.valid()) {
                    System.exit(2);
                }
                return;
            }
            case "run":
                result = runner.run(store.load(args[1]), args[2], args.length > 3 && args[3].equals("--dry-run"));
                break;
            case "replay": {
                ScenarioBundle old = store.load(args[1]), next = generator.generate(old.spec());
                if (!Arrays.equals(Catalog.JSON.writeValueAsBytes(next), Catalog.JSON.writeValueAsBytes(old))) {
                    throw new IllegalArgumentException("Replay divergiu; verificar catalogo");
                }
                result = Map.of("id", old.id(), "identical", true);
                break;
            }
            case "fuzz":
                try (CampaignEngine engine = new CampaignEngine(catalog, store, runner)) {
                    String id = engine.start(Catalog.JSON.readValue(Path.of(args[1]).toFile(), CampaignSpec.class));
                    while (Set.of("QUEUED", "RUNNING").contains(engine.progress(id).status())) {
                        Thread.sleep(200);
                    }
                    result = engine.progress(id);
                }
                break;
            case "reduce":
                try (CampaignEngine engine = new CampaignEngine(catalog, store, runner)) {
                    ScenarioBundle b = store.load(args[1]);
                    result = engine.reduce(b.spec(), candidate -> !validator.validate(candidate, false).valid());
                    store.export((ScenarioBundle) result);
                }
                break;
            default:
                throw new IllegalArgumentException("Comando desconhecido");
        }
        System.out.println(Catalog.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(result));
    }
}
