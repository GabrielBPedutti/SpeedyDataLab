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
import static br.com.speedyofficer.datalab.scenario.ScenarioErrors.erroDeValidacao;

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

    private final Catalog catalogoDeContratos;

    public ScenarioImport(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    public Result load(Request request) {
        if (request == null || (request.files() != null) == (request.zipBase64() != null)) {
            throw erroDeValidacao("Selecione arquivos ou um ZIP");
        }

        var origens = new ArrayList<Source>();
        var indicesOrigem = new IdentityHashMap<Source, Integer>();
        boolean ordenado = true;
        var excluido = new ArrayList<Integer>();
        String indicio = request.product(), produtoManifesto = null;
        long semente = request.seed() == null ? 1589 : request.seed();
        LocalDate data = null;
        if (request.zipBase64() != null) {
            // The shared reader validates paths and decodes legacy/Unicode ZIP names.
            var entradas = ZipSanitizer.readEntries(request.zipBase64());
            if (entradas.containsKey("manifest.json")) {
                JsonNode manifesto = lerArvore(entradas.get("manifest.json"));
                if (!manifesto.path("steps").isArray() || !manifesto.path("artifacts").isArray()
                        || !manifesto.path("spec").isObject()) {
                    throw erroDeValidacao("Manifesto de cenario invalido");
                }
                indicio = manifesto.path("spec").path("product").asText();
                produtoManifesto = indicio;
                catalogoDeContratos.product(indicio);
                if (manifesto.path("spec").path("seed").isIntegralNumber()) {
                    semente = manifesto.path("spec").path("seed").longValue();
                }

                try {
                    data = Catalog.JSON.convertValue(manifesto.path("spec").path("referenceDate"), LocalDate.class);
                } catch (Exception excecao) {
                    throw erroDeValidacao("Data do manifesto invalida");
                }

                var artefatos = new HashMap<String, JsonNode>();
                for (JsonNode noJson : manifesto.path("artifacts")) {
                    if (artefatos.put(noJson.path("name").asText(), noJson) != null) {
                        throw erroDeValidacao("Artefato duplicado no manifesto");
                    }
                }

                var passosEncontrados = new HashSet<String>();
                var usado = new HashSet<String>();

                for (JsonNode passo : manifesto.path("steps")) {
                    String identificador = passo.path("id").asText();
                    if (!passosEncontrados.add(identificador)) {
                        throw erroDeValidacao("Passo duplicado no manifesto");
                    }

                    for (JsonNode dependencia : passo.path("dependsOn")) {
                        if (dependencia.asText().equals(identificador) || !passosEncontrados
                                .contains(dependencia.asText())) {
                            throw erroDeValidacao("Ordem dos passos contradiz as dependencias");
                        }
                    }

                    for (JsonNode nome : passo.path("artifacts")) {
                        String caminho = nome.asText();
                        JsonNode meta = artefatos.get(caminho);
                        byte[] bytes = entradas.get("payloads/" + caminho), base = entradas.get("base/" + caminho);
                        if (meta == null || bytes == null || base == null || !usado.add(caminho)
                                || !Synthetic.hash(bytes).equals(meta.path("sha256").asText())
                                || !Synthetic.hash(base).equals(meta.path("baseSha256").asText())) {
                            throw erroDeValidacao("Artefatos ausentes, duplicados ou divergentes do manifesto");
                        }
                        if (!passo.path("movement").asText().equals(meta.path("movement").asText())) {
                            throw erroDeValidacao("Movimento divergente no manifesto");
                        }
                        origens.add(new Source(caminho, Base64.getEncoder().encodeToString(bytes), identificador,
                                meta.path("movement").asText(), meta.path("direction").asText()));
                    }
                }
                if (usado.size() != artefatos.size() || entradas.keySet()
                        .stream()
                        .anyMatch(caminhoEntrada -> !caminhoEntrada.equals("manifest.json")
                            && !caminhoEntrada.equals("validation.json")
                                && !usado.stream().anyMatch(caminhoArtefato -> caminhoEntrada.equals("base/"
                                    + caminhoArtefato) || caminhoEntrada.equals("payloads/" + caminhoArtefato)))) {
                    throw erroDeValidacao("ZIP contem entradas fora do cenario");
                }
                if (entradas.containsKey("validation.json")) {
                    JsonNode validacao = lerArvore(entradas.get("validation.json"));
                    if (!validacao.has("valid") || !validacao.path("checks").isArray()) {
                        throw erroDeValidacao("Relatorio de validacao invalido");
                    }
                }
            } else {
                Set<Integer> selecionado = request.selectedEntries() == null ? null
                        : new HashSet<>(request.selectedEntries());
                if (selecionado != null && (!request.excludeOthers() || selecionado.isEmpty()
                        || selecionado.size() != request.selectedEntries().size()
                        || selecionado.stream().anyMatch(indice -> indice == null || indice < 1
                            || indice > entradas.size()))) {
                    throw erroDeValidacao("Confirme a selecao e a exclusao dos arquivos de apoio");
                }

                int indiceEntrada = 0;
                for (var entrada : entradas.entrySet()) {
                    indiceEntrada++;
                    if (selecionado != null && !selecionado.contains(indiceEntrada)) {
                        excluido.add(indiceEntrada);
                        continue;
                    }

                    var origemDaEntrada = new Source(entrada.getKey(),
                            Base64.getEncoder().encodeToString(entrada.getValue()), null,
                            null, null);
                    origens.add(origemDaEntrada);
                    indicesOrigem.put(origemDaEntrada, indiceEntrada);
                }
            }
        } else {
            for (var arquivo : request.files()) {
                var origemDaEntrada = new Source(arquivo.name(), arquivo.contentBase64(), null, null, null);
                origens.add(origemDaEntrada);
                indicesOrigem.put(origemDaEntrada, origens.size());
            }
        }
        if (origens.isEmpty()) {
            throw erroDeValidacao("Selecione arquivos de movimentos");
        }

        for (Source origemDaEntrada : origens) {
            if (origemDaEntrada.base64() == null) {
                throw erroDeValidacao("Arquivo nao informado");
            }

            try {
                Base64.getDecoder().decode(origemDaEntrada.base64());
            } catch (IllegalArgumentException excecao) {
                throw erroDeValidacao("Conteudo base64 invalido");
            }
        }
        if (origens.stream().allMatch(origem -> origem.step() == null) && origens.size() > 1) {
            for (Source origem : origens) {
                if (ordinal(origem.name()) == null) {
                    if (!request.allowFilesOnly()) {
                        throw erroDeValidacao(
                                "Nao foi possivel identificar a ordem: use arquivos em pastas Passo 01, Passo 02 ou o ZIP do cenario");
                    }
                    ordenado = false;
                }
            }
            if (ordenado) {
                origens.sort(Comparator.<Source>comparingInt(origem -> ordinal(origem.name()))
                        .thenComparingInt(origem -> origem.name().toLowerCase(Locale.ROOT).contains("hdi2std_") ? 1 : 0));
            }
        }

        var arquivosParaImportar = origens.stream().map(origem -> new MassaImporter.FileInput(origem.name(),
                origem.base64())).toList();
        // Select a positional contract only inside the inspect candidates, with explicit product context.
        var escolhas = new HashMap<Integer, ZipSanitizer.Choice>();
        if (indicio != null) {
            catalogoDeContratos.product(indicio);
            String arquivoCompactado = compactarArquivos(arquivosParaImportar);
            var inventario = new ZipSanitizer(catalogoDeContratos).inspect(new ZipSanitizer.InspectRequest(arquivoCompactado));

            for (var entrada : inventario.entries()) {
                if (entrada.format().equals("BATCH")
                        && (entrada.layout() == null || !entrada.layout().startsWith(indicio + "-"))) {
                    Source origem = origens.get(entrada.index() - 1);
                    String movimentoDaOrigem = origem.movement() == null
                            ? ScenarioNames.identificarMovimentoPeloNome(origem.name()) : origem.movement();
                    String direcao = origem.direction() == null
                            ? (origem.name().toLowerCase(Locale.ROOT).contains("envio_") ? "IDA" : "VOLTA")
                            : origem.direction();
                    var correspondencias = new ArrayList<String>();

                    for (String movimento : movimentoDaOrigem == null ? List.of("EMISSAO", "PARCELA", "COMISSAO", "RECUSA")
                            : List.of(movimentoDaOrigem)) {
                        String layout = catalogoDeContratos.layoutFor(indicio, movimento, direcao);
                        if (entrada.candidates().contains(layout) && !correspondencias.contains(layout)) {
                            correspondencias.add(layout);
                        }
                    }
                    if (correspondencias.size() == 1 && entrada.encoding() != null) {
                        escolhas.put(entrada.index(), new ZipSanitizer.Choice(entrada.index(), "BATCH", entrada.encoding(),
                                null, correspondencias.get(0), false));
                    }
                }
            }
        }
        if (request.entries() != null) {
            var inventario = new ZipSanitizer(catalogoDeContratos).inspect(new ZipSanitizer.InspectRequest(compactarArquivos(arquivosParaImportar)));
            var selecionado = new HashMap<Integer, ZipSanitizer.Choice>();

            for (var escolha : request.entries()) {
                if (escolha.index() < 1 || selecionado.put(escolha.index(), escolha) != null) {
                    throw erroDeValidacao("Selecao de contrato invalida");
                }
            }

            for (int indice = 0; indice < origens.size(); indice++) {
                var escolha = selecionado.remove(indicesOrigem.get(origens.get(indice)));
                if (escolha == null) {
                    continue;
                }

                var entrada = inventario.entries().get(indice);
                String candidato = entrada.format().equals("BATCH") ? escolha.layout() : escolha.contract();
                if (candidato == null || !entrada.candidates().contains(candidato)) {
                    throw erroDeValidacao("Selecao de contrato contradiz o arquivo");
                }
                escolhas.put(indice + 1, new ZipSanitizer.Choice(indice + 1, entrada.format(), entrada.encoding(),
                        escolha.contract(),
                        escolha.layout(), false, escolha.project()));
            }
            if (!selecionado.isEmpty()) {
                throw erroDeValidacao("Selecao de contrato fora dos arquivos incluidos");
            }
        }

        String projetoRegra = produtoManifesto != null ? produtoManifesto : indicio;
        var sanitizado = new MassaImporter(catalogoDeContratos).load(new MassaImporter.Request(arquivosParaImportar,
                null), escolhas,
                projetoRegra != null && projetoRegra.startsWith("AC") ? projetoRegra : null);
        var arquivosCarregados = new ArrayList<MassaImporter.FileOutput>();
        if (request.allowFilesOnly()) {
            for (int indice = 0; indice < origens.size(); indice++) {
                var arquivo = sanitizado.files().get(indice);
                String nome = origens.get(indice).name();
                if (nome == null || nome.isBlank()) {
                    nome = arquivo.name();
                }
                arquivosCarregados.add(new MassaImporter.FileOutput(nome, arquivo.format(), arquivo.encoding(),
                        arquivo.contract(),
                        arquivo.layout(), arquivo.contentBase64()));
            }
        }
        if (!ordenado) {
            return montarResultadoSomenteComArquivos(sanitizado, arquivosCarregados, excluido,
                    "Ordem dos movimentos nao identificada. Arquivos carregados sem jornada.");
        }

        try {

            var analisador = new ScenarioPayloadParser(catalogoDeContratos);
            var decodificado = new ArrayList<ScenarioPayloadParser.Item>();

            for (int indice = 0; indice < origens.size(); indice++) {
                decodificado.addAll(analisador.interpretar(sanitizado.files().get(indice),
                        origens.get(indice).payloadSource(), indicio));
            }
            if (Math.abs((double) semente) > 9007199254740991d) {
                throw erroDeValidacao("Seed fora dos limites da interface");
            }

            ScenarioSpec especificacao = ScenarioAssembler.montarCenario(decodificado, semente, data,
                    request.referenceDate());
            if (produtoManifesto != null && !produtoManifesto.equals(especificacao.product())) {
                throw erroDeValidacao("Produto do manifesto contradiz os arquivos");
            }
            // Ensure this is an editable supported scenario, not a partly converted file set.
            ScenarioBundle gerado = new Generator(catalogoDeContratos).generate(especificacao);
            var validacao = new Validator(catalogoDeContratos).validate(gerado, true);
            var avisos = new ArrayList<>(sanitizado.warnings());
            if (!validacao.valid()) {
                avisos.add("A massa sanitizada preserva inconsistencias do arquivo de origem: " + validacao.checks()
                        .stream()
                        .filter(verificacao -> verificacao.severity().equals("ERROR"))
                        .map(Check::code)
                        .distinct()
                        .limit(8)
                        .toList());
            }
            if (!excluido.isEmpty()) {
                avisos.add("RESULTADO PARCIAL: " + excluido.size() + " entradas excluidas pelo operador.");
            }

            return new Result(especificacao, sanitizado.report(), List.copyOf(avisos), !excluido.isEmpty(),
                    List.copyOf(excluido), List.copyOf(arquivosCarregados));
        } catch (IllegalArgumentException excecao) {
            if (!request.allowFilesOnly() || produtoManifesto != null) {
                throw excecao;
            }

            return montarResultadoSomenteComArquivos(sanitizado, arquivosCarregados, excluido,
                    "Arquivos sanitizados carregados sem jornada: " + excecao.getMessage());
        }
    }

    private Result montarResultadoSomenteComArquivos(MassaImporter.Result sanitizado,
            List<MassaImporter.FileOutput> arquivos,
            List<Integer> excluido, String motivo) {
        var avisos = new ArrayList<>(sanitizado.warnings());
        avisos.add(motivo);
        if (!excluido.isEmpty()) {
            avisos.add("RESULTADO PARCIAL: " + excluido.size() + " entradas excluidas pelo operador.");
        }

        return new Result(null, sanitizado.report(), List.copyOf(avisos), !excluido.isEmpty(), List.copyOf(excluido),
                List.copyOf(arquivos));
    }

    public static Integer ordinal(String name) {
        return ScenarioNames.obterOrdemNoNome(name);
    }

    private static JsonNode lerArvore(byte[] bytes) {
        try {
            return FileUploadJson.mapperCopy()
                    .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .readTree(bytes);
        } catch (Exception excecao) {
            throw erroDeValidacao("Metadados de cenario invalidos");
        }
    }

    private static String compactarArquivos(List<MassaImporter.FileInput> arquivos) {
        try {
            var bytesDeSaida = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(bytesDeSaida)) {
                int indice = 0;
                for (var entradaArquivo : arquivos) {
                    zip.putNextEntry(new ZipEntry((++indice) + "/arquivo"));
                    zip.write(Base64.getDecoder().decode(entradaArquivo.contentBase64()));
                    zip.closeEntry();
                }
            }

            return Base64.getEncoder().encodeToString(bytesDeSaida.toByteArray());
        } catch (IOException excecao) {
            throw erroDeValidacao("Falha lendo arquivos");
        }
    }
}
