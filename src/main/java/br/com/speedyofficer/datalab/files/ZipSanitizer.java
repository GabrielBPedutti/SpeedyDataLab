package br.com.speedyofficer.datalab.files;

import br.com.speedyofficer.datalab.catalog.BatchDiagnostic;
import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.catalog.PositionalVariants;
import br.com.speedyofficer.datalab.catalog.RenewalDetails;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.sanitization.ObservationPolicy;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;
import br.com.speedyofficer.datalab.sanitization.SensitiveRules;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;

/** ZIPs stay in memory. The legacy copyUnsupported flag is ignored. Unsupported entries must be excluded. */
public final class ZipSanitizer {

    public record InspectRequest(String contentBase64) {
    }

    public record Entry(int index, String path, int size, String format, String encoding, String contract,
            String layout, List<String> candidates, String status, String diagnostic) {
    }

    public record Inventory(List<Entry> entries, List<String> warnings) {
    }

    public record Choice(int index, String format, String encoding, String contract, String layout, boolean exclude,
            String project) {

        public Choice(int index, String format, String encoding, String contract, String layout, boolean exclude) {
            this(index, format, encoding, contract, layout, exclude, null);
        }
    }

    public record Request(String contentBase64, List<Choice> entries, List<String> preserveFields,
            Map<String, String> documentTypes, boolean preservePaths, List<String> preserveFieldPaths,
            boolean copyUnsupported) {

        public Request(String content, List<Choice> entries, List<String> fields, Map<String, String> types,
                boolean paths, List<String> preserveFieldPaths) {
            this(content, entries, fields, types, paths, preserveFieldPaths, false);
        }

        public Request(String content, List<Choice> entries, List<String> fields, Map<String, String> types,
                boolean paths) {
            this(content, entries, fields, types, paths, null, false);
        }
    }

    public record Decision(int index, String outputPath, String action) {
    }

    public record Result(String name, String contentBase64, String sha256, boolean partial, List<Decision> entries,
            List<Sanitizer.Change> report, List<String> warnings, List<Sanitizer.Edit> edits) {
    }

    private record Raw(String path, byte[] bytes) {
    }

    private final Catalog catalogoDeContratos;
    private final ExportContracts contratosDeExportacao = new ExportContracts();

    public ZipSanitizer(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    public Inventory inspect(InspectRequest request) {
        SensitiveRules regras = new Sanitizer(catalogoDeContratos).snapshot();
        List<Raw> bruto = lerEntradas(request.contentBase64());
        List<Entry> entradas = new ArrayList<>();

        for (int indice = 0; indice < bruto.size(); indice++) {
            entradas.add(classificarEntrada(indice + 1, bruto.get(indice), regras));
        }

        return new Inventory(List.copyOf(entradas), List.of(
                "Deteccao e sugestao; revise contrato/layout e encoding por entrada. TXT/HTML/XML no nome nao determina o conteudo.",
                "Nomes e caminhos podem conter dados pessoais. Por padrao, a exportacao substitui todos os nomes mantendo a hierarquia."));
    }

    public Result sanitize(Request request) {
        Sanitizer sanitizador = new Sanitizer(catalogoDeContratos);
        SensitiveRules regras = sanitizador.snapshot();
        List<Raw> bruto = lerEntradas(request.contentBase64());
        Map<Integer, Choice> escolhas = new HashMap<>();
        if (request.entries() != null) {
            for (Choice escolha : request.entries()) {
                if (escolha.index() < 1 || escolha.index() > bruto.size() || escolhas.put(escolha.index(),
                        escolha) != null) {
                    throw new IllegalArgumentException("Selecao ZIP invalida ou duplicada");
                }
            }
        }

        List<Sanitizer.Input> entradas = new ArrayList<>();
        List<Integer> indices = new ArrayList<>();
        List<Decision> decisoes = new ArrayList<>();
        Map<Integer, byte[]> vazio = new HashMap<>();
        Map<Integer, String> nomes = new HashMap<>();
        Map<String, String> diretorios = new LinkedHashMap<>();
        Set<String> nomesSaida = new HashSet<>();
        boolean parcial = false;

        for (int indice = 0; indice < bruto.size(); indice++) {
            Raw entradaBruta = bruto.get(indice);
            Entry detectado = classificarEntrada(indice + 1, entradaBruta, regras);
            Choice escolha = escolhas.get(indice + 1);
            if (escolha != null && escolha.exclude()) {
                decisoes.add(new Decision(indice + 1, null, "EXCLUDED_BY_OPERATOR"));
                parcial = true;
                continue;
            }

            String formato = escolha != null && escolha.format() != null ? escolha.format() : detectado.format();
            String codificacao = escolha != null && escolha.encoding() != null ? escolha.encoding() : detectado.encoding();
            String contrato = escolha != null && escolha.contract() != null ? escolha.contract() : detectado.contract();
            String layout = escolha != null && escolha.layout() != null ? escolha.layout() : detectado.layout();
            if (!Set.of("JSON", "XML", "BATCH", "TEXT", "EMPTY").contains(formato)) {
                throw new IllegalArgumentException("Entrada " + (indice + 1) + ": formato sem politica. "
                        + Objects.requireNonNullElse(detectado.diagnostic(), "Confira o formato e o layout."));
            }
            if (formato.equals("EMPTY") && entradaBruta.bytes().length != 0) {
                throw new IllegalArgumentException("Entrada " + (indice + 1) + ": conteudo nao vazio");
            }
            if (!formato.equals("EMPTY") && (codificacao == null || formato.equals("JSON") && contrato == null
                    || formato.equals("BATCH") && layout == null)) {
                throw new IllegalArgumentException("Entrada " + (indice + 1) + ": confirme encoding e contrato/layout. "
                        + Objects.requireNonNullElse(detectado.diagnostic(), ""));
            }

            String extensao = switch (formato) {
                case "JSON" -> "json";
                case "XML" -> "xml";
                default -> "txt";
            };
            String caminho = request.preservePaths() ? entradaBruta.path() : anonimizarCaminho(entradaBruta.path(),
                    indice + 1, extensao, diretorios);
            if (!nomesSaida.add(caminho.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Colisao de nomes na exportacao ZIP");
            }
            nomes.put(indice + 1, caminho);
            decisoes.add(new Decision(indice + 1, caminho, formato.equals("EMPTY") ? "EMPTY" : "SANITIZED"));
            if (formato.equals("EMPTY")) {
                vazio.put(indice + 1, new byte[0]);
                continue;
            }

            boolean bom = temBomUtf8(entradaBruta.bytes());
            byte[] bytes = bom ? Arrays.copyOfRange(entradaBruta.bytes(), 3, entradaBruta.bytes().length)
                    : entradaBruta.bytes();
            try {
                if (bom && !Charset.forName(codificacao).equals(StandardCharsets.UTF_8)) {
                    throw new IllegalArgumentException();
                }
            } catch (Exception excecao) {
                throw new IllegalArgumentException("Entrada " + (indice + 1)
                        + ": encoding invalido ou contradiz BOM UTF-8");
            }
            entradas.add(new Sanitizer.Input(formato, contrato, layout, codificacao,
                    Base64.getEncoder().encodeToString(bytes), escolha == null ? null : escolha.project()));
            indices.add(indice + 1);
        }
        if (nomes.isEmpty()) {
            throw new IllegalArgumentException("Selecione ao menos uma entrada para exportar");
        }
        Sanitizer.Result sanitizado = entradas.isEmpty() ? new Sanitizer.Result(List.of(), List.of(), List.of())
                : sanitizador.sanitize(new Sanitizer.Request(entradas, request.preserveFields(), request.documentTypes(),
                        request.preserveFieldPaths()), regras);

        // A saída do sanitizador usa a ordem do subconjunto enviado. Recupere os índices do ZIP original.
        Map<Integer, byte[]> payloads = new TreeMap<>(vazio);
        for (int indiceSaidaSanitizada = 0; indiceSaidaSanitizada < indices.size(); indiceSaidaSanitizada++) {
            int indiceEntradaOriginal = indices.get(indiceSaidaSanitizada);
            byte[] bytes = Base64.getDecoder().decode(sanitizado.files().get(indiceSaidaSanitizada).contentBase64());
            if (temBomUtf8(bruto.get(indiceEntradaOriginal - 1).bytes())) {
                byte[] comBom = new byte[bytes.length + 3];
                comBom[0] = (byte) 0xef;
                comBom[1] = (byte) 0xbb;
                comBom[2] = (byte) 0xbf;
                System.arraycopy(bytes, 0, comBom, 3, bytes.length);
                bytes = comBom;
            }
            payloads.put(indiceEntradaOriginal, bytes);
        }

        List<Sanitizer.Change> relatorio = sanitizado.report()
                .stream()
                .map(alteracao -> new Sanitizer.Change(indices.get(alteracao.file() - 1), alteracao.field(),
                    alteracao.action(), alteracao.reason()))
                .toList();

        // As posições relatadas precisam incluir o BOM recolocado no arquivo.
        List<Sanitizer.Edit> edicoes = new ArrayList<>();
        for (int indiceSaidaSanitizada = 0; indiceSaidaSanitizada < indices.size(); indiceSaidaSanitizada++) {
            int indiceEntradaOriginal = indices.get(indiceSaidaSanitizada), deslocamentoBom =
                    temBomUtf8(bruto.get(indiceEntradaOriginal - 1).bytes()) ? 3 : 0;
            for (var edicao : sanitizado.files().get(indiceSaidaSanitizada).edits()) {
                edicoes.add(new Sanitizer.Edit(indiceEntradaOriginal, edicao.startByte() + deslocamentoBom,
                        edicao.endByte() + deslocamentoBom,
                        edicao.replacementBytes(), edicao.reason()));
            }
        }

        List<String> avisos = new ArrayList<>(sanitizado.warnings());
        avisos.add(
                "ZIP sanitizado somente nas entradas incluidas. Nenhum original ou tabela de correspondencia foi persistido.");
        avisos.add(request.preservePaths()
                ? "Caminhos originais preservados por escolha do operador: revisar identificadores nos nomes."
                : "Nomes substituidos por indices mantendo hierarquia; referencias textuais a nomes de arquivos nao sao reescritas.");
        if (parcial) {
            avisos.add("RESULTADO PARCIAL: entradas excluidas pelo operador nao constam no ZIP.");
        }
        byte[] arquivoCompactado;
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(buffer, StandardCharsets.UTF_8)) {
                for (var item : payloads.entrySet()) {
                    ZipEntry entradaZip = new ZipEntry(nomes.get(item.getKey()));
                    entradaZip.setTime(0);
                    zip.putNextEntry(entradaZip);
                    zip.write(item.getValue());
                    zip.closeEntry();
                }
            }
            arquivoCompactado = buffer.toByteArray();
        } catch (IOException excecao) {
            throw new IllegalArgumentException("Falha criando ZIP sanitizado");
        }

        return new Result(parcial ? "sanitizado-parcial.zip" : "sanitizado.zip",
                Base64.getEncoder().encodeToString(arquivoCompactado), Synthetic.hash(arquivoCompactado), parcial,
                        List.copyOf(decisoes),
                relatorio, List.copyOf(avisos), List.copyOf(edicoes));
    }

    private static String anonimizarCaminho(String caminho, int indice, String extensao, Map<String, String> diretorios) {
        String[] partes = caminho.split("/");
        String prefixo = "", saida = "";

        for (int indiceSegmento = 0; indiceSegmento < partes.length - 1; indiceSegmento++) {
            prefixo += partes[indiceSegmento] + "/";
            String nome = diretorios.computeIfAbsent(prefixo, chave -> "pasta-" + (diretorios.size() + 1));
            saida += nome + "/";
        }

        return saida + "arquivo-" + indice + "." + extensao;
    }

    private Entry classificarEntrada(int indice, Raw bruto, SensitiveRules regras) {
        byte[] bytes = bruto.bytes();
        if (bytes.length == 0) {
            return new Entry(indice, bruto.path(), 0, "EMPTY", "UTF-8", null, null, List.of(), "READY", null);
        }

        String codificacao = null, texto = null, indicioLegado = null;
        try {
            texto = decodificar(temBomUtf8(bytes) ? Arrays.copyOfRange(bytes, 3, bytes.length) : bytes,
                    StandardCharsets.UTF_8);
            codificacao = "UTF-8";
        } catch (IllegalArgumentException ignorado) {
        }

        String prefixo = new String(bytes, 0, Math.min(bytes.length, 256), StandardCharsets.ISO_8859_1);
        Matcher declaracao = Pattern
                .compile("(?is)^\\s*(?:\u00ef\u00bb\u00bf)?<\\?xml\\s[^>]*encoding\\s*=\\s*['\"]([^'\"]+)['\"]")
                .matcher(prefixo);
        boolean codificacaoDeclarada = declaracao.find();
        if (codificacaoDeclarada) {
            try {
                Charset declarado = Charset.forName(declaracao.group(1));
                if (!Set.of("UTF-8", "windows-1252", "ISO-8859-1").contains(declarado.name())
                        || temBomUtf8(bytes) && !declarado.equals(StandardCharsets.UTF_8)) {
                    throw new IllegalArgumentException();
                }
                texto = decodificar(temBomUtf8(bytes) ? Arrays.copyOfRange(bytes, 3, bytes.length) : bytes, declarado);
                codificacao = declarado.name();
            } catch (Exception excecao) {
                codificacao = null;
                texto = null;
            }
        }
        // Legacy SOAP writers also emit Windows-1252 without an XML declaration.
        // Accept only a complete, unambiguous known SOAP contract; never override a declaration or BOM.
        if (texto == null && !codificacaoDeclarada && !temBomUtf8(bytes)) {
            try {
                String legado = decodificar(bytes, Charset.forName("windows-1252"));
                List<String> conhecido = contratosDeExportacao.candidates(legado, "XML");
                if (conhecido.size() == 1 && conhecido.get(0).startsWith("ACHDI-SOAP-")) {
                    texto = legado;
                    codificacao = "windows-1252";
                }
            } catch (IllegalArgumentException ignorado) {
            }
        }
        if (texto == null && !codificacaoDeclarada && !temBomUtf8(bytes)) {
            try {
                String legado = decodificar(bytes, Charset.forName("windows-1252"));
                indicioLegado = legado;
                List<String> conhecido = encontrarCandidatosBatch(legado);
                if (conhecido.size() == 1) {
                    texto = legado;
                    codificacao = "windows-1252";
                }
            } catch (IllegalArgumentException ignorado) {
            }
        }

        boolean jsonInvalido = false;
        String formato = "UNSUPPORTED", contrato = null, layout = null;
        List<String> candidatos = new ArrayList<>();
        if (texto != null) {
            String semPrefixo = texto.stripLeading();
            if (semPrefixo.startsWith("{") || semPrefixo.startsWith("[")) {
                formato = "JSON";
                try {
                    JsonNode raiz = Catalog.JSON.copy()
                            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                            .readTree(texto);
                    if (raiz != null && raiz.isObject() && !raiz.isEmpty()) {
                        for (JsonNode contratoJson : catalogoDeContratos.inventory().path("contracts")) {
                            Set<String> conhecido = new HashSet<>();
                            regras.addDeclaredFields(contratoJson.path("id").asText(), conhecido);
                            contratoJson.path("fields").forEach(campoCatalogo -> conhecido
                                    .add(campoCatalogo.path("name").asText()));
                            if (contratoJson.path("id").asText().equals("PropostaRequest")) {
                                conhecido.add("ListaParcelas");
                                conhecido.add("ListaCoberturas");
                            }

                            boolean correspondencia = true;
                            for (var chaves = raiz.fieldNames(); chaves.hasNext();) {
                                if (!conhecido.contains(chaves.next())) {
                                    correspondencia = false;
                                }
                            }
                            if (correspondencia) {
                                candidatos.add(contratoJson.path("id").asText());
                            }
                        }
                    }
                    if (candidatos.size() == 1) {
                        contrato = candidatos.get(0);
                    }
                } catch (Exception ignorado) {
                    jsonInvalido = true;
                }

                List<String> estruturado = contratosDeExportacao.candidates(texto, "JSON");
                if (!estruturado.isEmpty()) {
                    candidatos.clear();
                    candidatos.addAll(estruturado);
                }
                if (candidatos.size() == 1) {
                    contrato = candidatos.get(0);
                } else {
                    contrato = null;
                }
            } else if (semPrefixo.startsWith("<")
                    && !semPrefixo.matches("(?is)^<(?:!doctype\\s+html|html|body|table|div|p)(?:\\s|>).*")) {
                formato = "XML";
                candidatos.addAll(contratosDeExportacao.candidates(texto, "XML"));
                if (candidatos.size() == 1) {
                    contrato = candidatos.get(0);
                }
            } else if (semPrefixo.strip().matches("(?i)^https?://[^\\s]+$")) {
                formato = "TEXT";
                contrato = "URL-Redacted";
            } else if (ObservationPolicy.recognized(texto)) {
                formato = "TEXT";
                contrato = ObservationPolicy.CONTRACT;
            } else {
                List<String> linhas = texto.lines().toList();
                candidatos.addAll(encontrarCandidatosBatch(texto));
                if (!candidatos.isEmpty()) {
                    formato = "BATCH";
                    if (candidatos.size() == 1) {
                        layout = candidatos.get(0);
                    } else if (linhas.get(0).startsWith("HE") && linhas.get(0).length() >= 20) {
                        String seguradora = linhas.get(0).substring(10, 20).replaceFirst("^0+", "");
                        String especifico = switch (seguradora) {
                            case "1589" -> "SA-TProcessamentoTipado1589Parcela";
                            case "6572" -> "ACHDI-TProcessamentoTipado6572Parcela";
                            default -> "";
                        };
                        if (candidatos.contains(especifico)) {
                            candidatos = new ArrayList<>(List.of(especifico));
                            layout = especifico;
                        }
                    }
                }
            }
        }

        String diagnostico = null;
        if (formato.equals("BATCH") && "UTF-8".equals(codificacao) && texto.chars().anyMatch(candidato ->
                candidato > 127)) {
            diagnostico = BatchDiagnostic.MULTIBYTE;
        } else if (codificacaoDeclarada && codificacao == null) {
            diagnostico = "A codificação declarada no XML é inválida, incompatível com os bytes ou não suportada. "
                    + "Confira a exportação na origem.";
        } else if (formato.equals("UNSUPPORTED")) {
            diagnostico = BatchDiagnostic.explain(catalogoDeContratos, texto != null ? texto : indicioLegado);
            if (diagnostico == null) {
                diagnostico = codificacao == null
                        ? "Não foi possível confirmar a codificação e o layout. Confira a origem do arquivo e a versão do contrato."
                        : "Conteúdo sem política de sanitização. Confira se o arquivo contém um payload de seguro em JSON, XML ou batch.";
            }
        } else if (candidatos.size() > 1) {
            diagnostico = "Há " + candidatos.size()
                    + " contratos ou layouts possíveis. Selecione o correto no envio individual.";
        } else if (formato.equals("JSON") && contrato == null) {
            diagnostico = jsonInvalido ? "JSON inválido ou com chaves duplicadas. Confira a sintaxe do arquivo."
                    : "JSON sem contrato identificado. Confira a estrutura e se há campos novos ou chaves duplicadas.";
        }

        return new Entry(indice, bruto.path(), bytes.length, formato, codificacao, contrato, layout,
                List.copyOf(candidatos),
                codificacao != null && (formato.equals("XML") || contrato != null || layout != null) ? "REVIEW"
                        : "NEEDS_SELECTION",
                diagnostico);
    }

    private List<String> encontrarCandidatosBatch(String texto) {
        List<String> encontrado = new ArrayList<>(), linhas = texto.lines().filter(linha -> !linha.isBlank()).toList();
        if (linhas.isEmpty() || linhas.get(0).length() < 2) {
            return encontrado;
        }

        for (JsonNode layout : catalogoDeContratos.layouts()) {
            if (RenewalDetails.automatic(layout.path("nome").asText())) {
                if (RenewalDetails.envelopeMatches(layout.path("nome").asText(), linhas)) {
                    encontrado.add(layout.path("nome").asText());
                }
                continue;
            }
            if (RenewalDetails.supports(layout.path("nome").asText())) {
                if (linhas.stream().allMatch(linha -> RenewalDetails.matches(layout.path("nome").asText(), linha))) {
                    encontrado.add(layout.path("nome").asText());
                }
                continue;
            }

            Map<String, JsonNode> registros = new HashMap<>();
            for (JsonNode registro : layout.path("registros")) {
                registros.put(registro.path("codigo").asText(), registro);
            }

            boolean cabecalhoSa = linhas.get(0).startsWith("HE") && linhas.get(0).length() >= 20
                    && linhas.get(0).substring(10, 20).equals("0000001589");
            boolean correspondencia = true;

            for (String linha : linhas) {
                if (cabecalhoSa && PositionalVariants.literalMarker(layout.path("nome").asText(), linha)) {
                    continue;
                }
                if (linha.length() < 2 || !PositionalVariants.insurerMatches(layout.path("nome").asText(), linha)
                        || !PositionalVariants.matchesWidth(layout.path("nome").asText(),
                                registros.get(linha.substring(0, 2)), linha)) {
                    correspondencia = false;
                    break;
                }
            }
            if (correspondencia) {
                encontrado.add(layout.path("nome").asText());
            }
        }

        return encontrado;
    }

    private static boolean temBomUtf8(byte[] bytesConteudo) {
        return bytesConteudo.length >= 3 && (bytesConteudo[0] & 255) == 239 && (bytesConteudo[1] & 255) == 187
                && (bytesConteudo[2] & 255) == 191;
    }

    private static String decodificar(byte[] bytes, Charset codificacao) {
        try {
            return codificacao.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (Exception excecao) {
            throw new IllegalArgumentException("Encoding incompativel");
        }
    }

    private static String validarCaminho(String nome) {
        String normalizado = nome.replace('\\', '/');
        if (normalizado.length() > 512 || normalizado.startsWith("/") || normalizado.contains(":")
                || normalizado.chars().anyMatch(candidato -> candidato < 32)) {
            throw new IllegalArgumentException("Caminho inseguro no ZIP");
        }

        String[] partes = normalizado.split("/", -1);
        for (int indice = 0; indice < partes.length; indice++) {
            if (partes[indice].equals("..") || partes[indice].equals(".") || partes[indice].isEmpty()
                    && indice < partes.length - 1) {
                throw new IllegalArgumentException("Caminho inseguro no ZIP");
            }
        }

        return normalizado;
    }

    public static Map<String, byte[]> readEntries(String base64) {
        var entradas = new LinkedHashMap<String, byte[]>();
        for (var bruto : lerEntradas(base64)) {
            entradas.put(bruto.path(), bruto.bytes());
        }

        return entradas;
    }

    private static List<Raw> lerEntradas(String base64) {
        if (base64 == null) {
            throw new IllegalArgumentException("ZIP nao informado");
        }
        byte[] compactado;
        try {
            compactado = Base64.getDecoder().decode(base64);
        } catch (Exception excecao) {
            throw new IllegalArgumentException("ZIP base64 invalido");
        }
        if (compactado.length < 4 || compactado[0] != 'P' || compactado[1] != 'K') {
            throw new IllegalArgumentException("ZIP invalido");
        }

        List<Raw> resultado = new ArrayList<>();
        Set<String> nomes = new HashSet<>();

        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(compactado), ZipNames.LEGACY)) {
            ZipEntry entrada;
            byte[] bloco = new byte[8192];

            while ((entrada = zip.getNextEntry()) != null) {
                String nome = validarCaminho(ZipNames.obterNomeDaEntrada(entrada));
                if (!nomes.add(nome.toLowerCase(Locale.ROOT))) {
                    throw new IllegalArgumentException("Nomes duplicados apos normalizacao no ZIP");
                }

                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                int bytesLidos;

                while ((bytesLidos = zip.read(bloco)) != -1) {
                    buffer.write(bloco, 0, bytesLidos);
                }
                zip.closeEntry();
                if (entrada.isDirectory()) {
                    if (buffer.size() != 0) {
                        throw new IllegalArgumentException("Diretorio ZIP com conteudo");
                    }
                    continue;
                }
                resultado.add(new Raw(nome, buffer.toByteArray()));
            }
        } catch (IllegalArgumentException excecao) {
            throw excecao;
        } catch (IOException excecao) {
            throw new IllegalArgumentException("ZIP ilegivel, corrompido ou nao suportado");
        }
        if (resultado.isEmpty()) {
            throw new IllegalArgumentException("ZIP sem arquivos");
        }

        for (Raw entradaBruta : resultado) {
            if (entradaBruta.path().endsWith("/")) {
                throw new IllegalArgumentException("Arquivo ZIP com caminho de diretorio");
            }

            for (Raw outro : resultado) {
                if (outro != entradaBruta
                        && outro.path().toLowerCase(Locale.ROOT).startsWith(entradaBruta.path().toLowerCase(Locale.ROOT) + "/")) {
                    throw new IllegalArgumentException("Conflito arquivo/diretorio no ZIP");
                }
            }
        }

        return resultado;
    }
}
