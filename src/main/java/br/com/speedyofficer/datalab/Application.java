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
        SpringApplication.run(Application.class, withPublicDefaults(args));
    }

    static String[] withPublicDefaults(String[] args) {
        List<String> options = new ArrayList<>(Arrays.asList(args));
        addDefault(options, "server.port", "SERVER_PORT", "8096");
        addDefault(options, "spring.application.name", "SPRING_APPLICATION_NAME", "SpeedyDataLab");
        return options.toArray(String[]::new);
    }

    private static void addDefault(List<String> options, String property, String environment, String value) {
        String option = "--" + property;
        if (options.stream().noneMatch(arg -> arg.equals(option) || arg.startsWith(option + "="))
                && System.getProperty(property) == null && System.getenv(environment) == null) {
            options.add(option + "=" + value);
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
