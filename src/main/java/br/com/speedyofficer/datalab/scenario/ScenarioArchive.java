package br.com.speedyofficer.datalab.scenario;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.files.ZipSanitizer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Private operator inventory only. Original paths never enter the exported report/spec. */
public final class ScenarioArchive {

    public record Request(String zipBase64) {
    }

    public record Entry(int index, String path, Integer step, String format, int size, boolean suggested, String reason,
            String group, String encoding, String contract, String layout, List<String> candidates) {
    }

    public record Result(List<Entry> entries, boolean manifest) {
    }

    private final Catalog catalog;

    public ScenarioArchive(Catalog catalog) {
        this.catalog = catalog;
    }

    public Result inspect(Request request) {
        var inventory = new ZipSanitizer(catalog).inspect(new ZipSanitizer.InspectRequest(request.zipBase64()));
        var entries = new ArrayList<Entry>();
        var groups = new LinkedHashMap<String, String>();
        for (var e : inventory.entries()) {
            if (e.format().equals("XML")
                    && e.path().toLowerCase(Locale.ROOT).matches(".*(?:^|[/\\\\])ac_idacorretora\\.xml$")
                    && ScenarioNames.ordinal(e.path()) != null) {
                String path = e.path().replace('\\', '/');
                int marker = path.toLowerCase(Locale.ROOT).indexOf("ac_xml");
                String prefix = marker < 0 ? path.substring(0, Math.max(0, path.lastIndexOf('/') + 1))
                        : path.substring(0, marker);
                groups.computeIfAbsent(prefix, k -> "cenario-" + (groups.size() + 1));
            }
        }
        for (var e : inventory.entries()) {
            Integer step = null;
            try {
                step = ScenarioNames.ordinal(e.path());
            } catch (IllegalArgumentException ignored) {
            }
            String n = e.path().toLowerCase(Locale.ROOT);
            boolean primary = step != null && (e.format().equals("BATCH") && n.contains("hdi2std_doc")
                    || e.format().equals("XML") && n.replace('\\', '/').endsWith("/ac_idacorretora.xml"));
            boolean supported = e.format().equals("EMPTY") || e.encoding() != null
                    && Set.of("XML", "JSON", "BATCH", "TEXT").contains(e.format()) && (e.format().equals("XML")
                            || e.contract() != null || e.layout() != null || !e.candidates().isEmpty());
            String reason = primary ? "Movimento"
                    : supported ? "Arquivo com contrato de sanitizacao"
                            : n.endsWith(".zip") ? "ZIP interno" : "Sem contrato de sanitizacao";
            String path = e.path().replace('\\', '/');
            String group = groups.keySet()
                    .stream()
                    .filter(path::startsWith)
                    .max(Comparator.comparingInt(String::length))
                    .map(groups::get)
                    .orElse(null);
            entries.add(new Entry(e.index(), e.path(), step, e.format(), e.size(), primary || supported, reason, group,
                    e.encoding(), e.contract(), e.layout(), e.candidates()));
        }
        return new Result(List.copyOf(entries),
                inventory.entries().stream().anyMatch(e -> e.path().equals("manifest.json")));
    }
}
