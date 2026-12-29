package br.com.speedyofficer.datalab;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.cli.Cli;
import br.com.speedyofficer.datalab.execution.CampaignEngine;
import br.com.speedyofficer.datalab.execution.ExecutionEngine;
import br.com.speedyofficer.datalab.storage.BundleStore;

import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.*;
import org.springframework.context.annotation.*;
import java.nio.file.*;
import java.util.*;

@SpringBootApplication
public class Application {

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && !args[0].startsWith("--")) {
            Cli.main(args);
            return;
        }
        SpringApplication.run(Application.class, aplicarPadroesDeInicializacao(args));
    }

    static String[] aplicarPadroesDeInicializacao(String[] argumentos) {
        List<String> opcoes = new ArrayList<>(Arrays.asList(argumentos));
        adicionarPadrao(opcoes, "server.port", "SERVER_PORT", "8096");
        adicionarPadrao(opcoes, "spring.application.name", "SPRING_APPLICATION_NAME", "SpeedyDataLab");
        return opcoes.toArray(String[]::new);
    }

    private static void adicionarPadrao(List<String> opcoes, String propriedade, String ambiente, String valor) {
        String opcao = "--" + propriedade;
        if (opcoes.stream().noneMatch(argumento -> argumento.equals(opcao) || argumento.startsWith(opcao + "="))
                && System.getProperty(propriedade) == null && System.getenv(ambiente) == null) {
            opcoes.add(opcao + "=" + valor);
        }
    }

    @Bean
    Catalog catalog() {
        return new Catalog();
    }

    @Bean
    BundleStore store() {
        return new BundleStore(Path.of("output"));
    }

    @Bean
    ExecutionEngine runner(BundleStore store) {
        return new ExecutionEngine(store, Path.of("config/environments.json"));
    }

    @Bean(destroyMethod = "close")
    CampaignEngine campaigns(Catalog catalog, BundleStore store, ExecutionEngine runner) {
        return new CampaignEngine(catalog, store, runner);
    }
}
