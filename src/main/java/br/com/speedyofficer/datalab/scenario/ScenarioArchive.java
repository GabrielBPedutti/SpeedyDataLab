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

    private final Catalog catalogoDeContratos;

    public ScenarioArchive(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    public Result inspect(Request request) {
        var inventario = new ZipSanitizer(catalogoDeContratos).inspect(new ZipSanitizer.InspectRequest(request.zipBase64()));
        var entradas = new ArrayList<Entry>();
        var grupos = new LinkedHashMap<String, String>();

        for (var entrada : inventario.entries()) {
            if (entrada.format().equals("XML")
                    && entrada.path().toLowerCase(Locale.ROOT).matches(".*(?:^|[/\\\\])ac_idacorretora\\.xml$")
                    && ScenarioNames.obterOrdemNoNome(entrada.path()) != null) {
                String caminho = entrada.path().replace('\\', '/');
                int marcador = caminho.toLowerCase(Locale.ROOT).indexOf("ac_xml");
                String prefixo = marcador < 0 ? caminho.substring(0, Math.max(0, caminho.lastIndexOf('/') + 1))
                        : caminho.substring(0, marcador);
                grupos.computeIfAbsent(prefixo, chave -> "cenario-" + (grupos.size() + 1));
            }
        }

        for (var entrada : inventario.entries()) {
            Integer passo = null;
            try {
                passo = ScenarioNames.obterOrdemNoNome(entrada.path());
            } catch (IllegalArgumentException ignorado) {
            }

            String caminhoMinusculo = entrada.path().toLowerCase(Locale.ROOT);
            boolean principal = passo != null && (entrada.format().equals("BATCH") && caminhoMinusculo
                    .contains("hdi2std_doc")
                    || entrada.format().equals("XML") && caminhoMinusculo.replace('\\',
                        '/').endsWith("/ac_idacorretora.xml"));
            boolean suportado = entrada.format().equals("EMPTY") || entrada.encoding() != null
                    && Set.of("XML", "JSON", "BATCH", "TEXT").contains(entrada.format()) && (entrada.format().equals("XML")
                            || entrada.contract() != null || entrada.layout() != null || !entrada.candidates().isEmpty());
            String motivo = principal ? "Movimento"
                    : suportado ? "Arquivo com contrato de sanitizacao"
                            : caminhoMinusculo.endsWith(".zip") ? "ZIP interno" : "Sem contrato de sanitizacao";
            String caminho = entrada.path().replace('\\', '/');
            String grupo = grupos.keySet()
                    .stream()
                    .filter(caminho::startsWith)
                    .max(Comparator.comparingInt(String::length))
                    .map(grupos::get)
                    .orElse(null);
            entradas.add(new Entry(entrada.index(), entrada.path(), passo, entrada.format(), entrada.size(),
                    principal || suportado, motivo, grupo,
                    entrada.encoding(), entrada.contract(), entrada.layout(), entrada.candidates()));
        }

        return new Result(List.copyOf(entradas),
                inventario.entries().stream().anyMatch(entrada -> entrada.path().equals("manifest.json")));
    }
}
