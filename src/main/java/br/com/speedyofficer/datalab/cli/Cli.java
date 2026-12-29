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
        Catalog catalogo = new Catalog();
        BundleStore armazenamento = new BundleStore(Path.of("output"));
        Generator gerador = new Generator(catalogo);
        Validator validador = new Validator(catalogo);
        ExecutionEngine executor = new ExecutionEngine(armazenamento, Path.of("config/environments.json"));
        if (args.length == 0) {
            throw new IllegalArgumentException(
                    "catalog | generate spec.json | validate manifest.json | run id ambiente [--dry-run] | fuzz campaign.json | replay id | reduce id");
        }
        Object resultado;
        switch (args[0]) {
            case "sanitize": {
                if (args.length != 3) {
                    throw new IllegalArgumentException("sanitize request.json diretorio-saida");
                }

                var sanitizado = new Sanitizer(catalogo)
                        .sanitize(Catalog.JSON.readValue(Path.of(args[1]).toFile(), Sanitizer.Request.class));
                Path destino = Path.of(args[2]);
                Files.createDirectories(destino);

                for (var arquivo : sanitizado.files()) {
                    Path saida = destino.resolve(arquivo.name());
                    if (Files.exists(saida)) {
                        throw new IllegalArgumentException("Arquivo de saida ja existe");
                    }
                    Files.write(saida, Base64.getDecoder().decode(arquivo.contentBase64()),
                            StandardOpenOption.CREATE_NEW);
                }
                Files.write(destino.resolve("report.json"), Catalog.JSON.writerWithDefaultPrettyPrinter()
                        .writeValueAsBytes(Map.of("report", sanitizado.report(), "warnings", sanitizado.warnings())),
                        StandardOpenOption.CREATE_NEW);
                resultado = Map.of("files", sanitizado.files().size(), "directory",
                        destino.toAbsolutePath().toString());
                break;
            }
            case "catalog":
                resultado = catalogo.inventory();
                break;
            case "generate": {
                ScenarioBundle pacote = gerador
                        .generate(Catalog.JSON.readValue(Path.of(args[1]).toFile(), ScenarioSpec.class));
                ValidationResult validacao = validador.validate(pacote, true);
                if (!validacao.valid()) {
                    throw new IllegalArgumentException("Base invalida: " + validacao.checks());
                }
                armazenamento.export(pacote);
                resultado = pacote;
                break;
            }
            case "validate": {
                ValidationResult validacao = validador
                        .validate(Catalog.JSON.readValue(Path.of(args[1]).toFile(), ScenarioBundle.class), false);
                System.out.println(Catalog.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(validacao));
                if (!validacao.valid()) {
                    System.exit(2);
                }
                return;
            }
            case "run":
                resultado = executor.run(armazenamento.load(args[1]), args[2], args.length > 3
                        && args[3].equals("--dry-run"));
                break;
            case "replay": {
                ScenarioBundle anterior = armazenamento.load(args[1]), proximo = gerador.generate(anterior.spec());
                if (!Arrays.equals(Catalog.JSON.writeValueAsBytes(proximo), Catalog.JSON.writeValueAsBytes(anterior))) {
                    throw new IllegalArgumentException("Replay divergiu; verificar catalogo");
                }
                resultado = Map.of("id", anterior.id(), "identical", true);
                break;
            }
            case "fuzz":
                try (CampaignEngine motor = new CampaignEngine(catalogo, armazenamento, executor)) {
                    String identificador = motor.start(Catalog.JSON.readValue(Path.of(args[1]).toFile(),
                            CampaignSpec.class));
                    while (Set.of("QUEUED", "RUNNING").contains(motor.progress(identificador).status())) {
                        Thread.sleep(200);
                    }
                    resultado = motor.progress(identificador);
                }
                break;
            case "reduce":
                try (CampaignEngine motor = new CampaignEngine(catalogo, armazenamento, executor)) {
                    ScenarioBundle pacote = armazenamento.load(args[1]);
                    resultado = motor.reduce(pacote.spec(), candidato -> !validador.validate(candidato, false).valid());
                    armazenamento.export((ScenarioBundle) resultado);
                }
                break;
            default:
                throw new IllegalArgumentException("Comando desconhecido");
        }
        System.out.println(Catalog.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(resultado));
    }
}
