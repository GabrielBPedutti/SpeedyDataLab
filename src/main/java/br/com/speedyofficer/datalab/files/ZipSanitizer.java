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

    private final Catalog catalog;
    private final ExportContracts exports = new ExportContracts();

    public ZipSanitizer(Catalog catalog) {
        this.catalog = catalog;
    }

    public Inventory inspect(InspectRequest request) {
        SensitiveRules rules = new Sanitizer(catalog).snapshot();
        List<Raw> raw = read(request.contentBase64());
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            entries.add(classify(i + 1, raw.get(i), rules));
        }
        return new Inventory(List.copyOf(entries), List.of(
                "Deteccao e sugestao; revise contrato/layout e encoding por entrada. TXT/HTML/XML no nome nao determina o conteudo.",
                "Nomes e caminhos podem conter dados pessoais. Por padrao, a exportacao substitui todos os nomes mantendo a hierarquia."));
    }

    public Result sanitize(Request request) {
        Sanitizer sanitizer = new Sanitizer(catalog);
        SensitiveRules rules = sanitizer.snapshot();
        List<Raw> raw = read(request.contentBase64());
        Map<Integer, Choice> choices = new HashMap<>();
        if (request.entries() != null) {
            for (Choice c : request.entries()) {
                if (c.index() < 1 || c.index() > raw.size() || choices.put(c.index(), c) != null) {
                    throw new IllegalArgumentException("Selecao ZIP invalida ou duplicada");
                }
            }
        }
        List<Sanitizer.Input> inputs = new ArrayList<>();
        List<Integer> indexes = new ArrayList<>();
        List<Decision> decisions = new ArrayList<>();
        Map<Integer, byte[]> empty = new HashMap<>();
        Map<Integer, String> names = new HashMap<>();
        Map<String, String> directories = new LinkedHashMap<>();
        Set<String> outputNames = new HashSet<>();
        boolean partial = false;
        for (int i = 0; i < raw.size(); i++) {
            Raw r = raw.get(i);
            Entry detected = classify(i + 1, r, rules);
            Choice c = choices.get(i + 1);
            if (c != null && c.exclude()) {
                decisions.add(new Decision(i + 1, null, "EXCLUDED_BY_OPERATOR"));
                partial = true;
                continue;
            }
            String format = c != null && c.format() != null ? c.format() : detected.format();
            String encoding = c != null && c.encoding() != null ? c.encoding() : detected.encoding();
            String contract = c != null && c.contract() != null ? c.contract() : detected.contract();
            String layout = c != null && c.layout() != null ? c.layout() : detected.layout();
            if (!Set.of("JSON", "XML", "BATCH", "TEXT", "EMPTY").contains(format)) {
                throw new IllegalArgumentException("Entrada " + (i + 1) + ": formato sem politica. "
                        + Objects.requireNonNullElse(detected.diagnostic(), "Confira o formato e o layout."));
            }
            if (format.equals("EMPTY") && r.bytes().length != 0) {
                throw new IllegalArgumentException("Entrada " + (i + 1) + ": conteudo nao vazio");
            }
            if (!format.equals("EMPTY") && (encoding == null || format.equals("JSON") && contract == null
                    || format.equals("BATCH") && layout == null)) {
                throw new IllegalArgumentException("Entrada " + (i + 1) + ": confirme encoding e contrato/layout. "
                        + Objects.requireNonNullElse(detected.diagnostic(), ""));
            }
            String extension = switch (format) {
                case "JSON" -> "json";
                case "XML" -> "xml";
                default -> "txt";
            };
            String path = request.preservePaths() ? r.path() : anonymousPath(r.path(), i + 1, extension, directories);
            if (!outputNames.add(path.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Colisao de nomes na exportacao ZIP");
            }
            names.put(i + 1, path);
            decisions.add(new Decision(i + 1, path, format.equals("EMPTY") ? "EMPTY" : "SANITIZED"));
            if (format.equals("EMPTY")) {
                empty.put(i + 1, new byte[0]);
                continue;
            }
            boolean bom = hasBom(r.bytes());
            byte[] bytes = bom ? Arrays.copyOfRange(r.bytes(), 3, r.bytes().length) : r.bytes();
            try {
                if (bom && !Charset.forName(encoding).equals(StandardCharsets.UTF_8)) {
                    throw new IllegalArgumentException();
                }
            } catch (Exception e) {
                throw new IllegalArgumentException("Entrada " + (i + 1) + ": encoding invalido ou contradiz BOM UTF-8");
            }
            inputs.add(new Sanitizer.Input(format, contract, layout, encoding,
                    Base64.getEncoder().encodeToString(bytes), c == null ? null : c.project()));
            indexes.add(i + 1);
        }
        if (names.isEmpty()) {
            throw new IllegalArgumentException("Selecione ao menos uma entrada para exportar");
        }
        Sanitizer.Result sanitized = inputs.isEmpty() ? new Sanitizer.Result(List.of(), List.of(), List.of())
                : sanitizer.sanitize(new Sanitizer.Request(inputs, request.preserveFields(), request.documentTypes(),
                        request.preserveFieldPaths()), rules);
        Map<Integer, byte[]> payloads = new TreeMap<>(empty);
        for (int j = 0; j < indexes.size(); j++) {
            int index = indexes.get(j);
            byte[] bytes = Base64.getDecoder().decode(sanitized.files().get(j).contentBase64());
            if (hasBom(raw.get(index - 1).bytes())) {
                byte[] withBom = new byte[bytes.length + 3];
                withBom[0] = (byte) 0xef;
                withBom[1] = (byte) 0xbb;
                withBom[2] = (byte) 0xbf;
                System.arraycopy(bytes, 0, withBom, 3, bytes.length);
                bytes = withBom;
            }
            payloads.put(index, bytes);
        }
        List<Sanitizer.Change> report = sanitized.report()
                .stream()
                .map(c -> new Sanitizer.Change(indexes.get(c.file() - 1), c.field(), c.action(), c.reason()))
                .toList();
        List<Sanitizer.Edit> edits = new ArrayList<>();
        for (int j = 0; j < indexes.size(); j++) {
            int index = indexes.get(j), bomOffset = hasBom(raw.get(index - 1).bytes()) ? 3 : 0;
            for (var e : sanitized.files().get(j).edits()) {
                edits.add(new Sanitizer.Edit(index, e.startByte() + bomOffset, e.endByte() + bomOffset,
                        e.replacementBytes(), e.reason()));
            }
        }
        List<String> warnings = new ArrayList<>(sanitized.warnings());
        warnings.add(
                "ZIP sanitizado somente nas entradas incluidas. Nenhum original ou tabela de correspondencia foi persistido.");
        warnings.add(request.preservePaths()
                ? "Caminhos originais preservados por escolha do operador: revisar identificadores nos nomes."
                : "Nomes substituidos por indices mantendo hierarquia; referencias textuais a nomes de arquivos nao sao reescritas.");
        if (partial) {
            warnings.add("RESULTADO PARCIAL: entradas excluidas pelo operador nao constam no ZIP.");
        }
        byte[] archive;
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(buffer, StandardCharsets.UTF_8)) {
                for (var item : payloads.entrySet()) {
                    ZipEntry e = new ZipEntry(names.get(item.getKey()));
                    e.setTime(0);
                    zip.putNextEntry(e);
                    zip.write(item.getValue());
                    zip.closeEntry();
                }
            }
            archive = buffer.toByteArray();
        } catch (IOException e) {
            throw new IllegalArgumentException("Falha criando ZIP sanitizado");
        }
        return new Result(partial ? "sanitizado-parcial.zip" : "sanitizado.zip",
                Base64.getEncoder().encodeToString(archive), Synthetic.hash(archive), partial, List.copyOf(decisions),
                report, List.copyOf(warnings), List.copyOf(edits));
    }

    private static String anonymousPath(String path, int index, String extension, Map<String, String> directories) {
        String[] parts = path.split("/");
        String prefix = "", out = "";
        for (int i = 0; i < parts.length - 1; i++) {
            prefix += parts[i] + "/";
            String name = directories.computeIfAbsent(prefix, k -> "pasta-" + (directories.size() + 1));
            out += name + "/";
        }
        return out + "arquivo-" + index + "." + extension;
    }

    private Entry classify(int index, Raw raw, SensitiveRules rules) {
        byte[] bytes = raw.bytes();
        if (bytes.length == 0) {
            return new Entry(index, raw.path(), 0, "EMPTY", "UTF-8", null, null, List.of(), "READY", null);
        }
        String encoding = null, text = null, legacyHint = null;
        try {
            text = decode(hasBom(bytes) ? Arrays.copyOfRange(bytes, 3, bytes.length) : bytes, StandardCharsets.UTF_8);
            encoding = "UTF-8";
        } catch (IllegalArgumentException ignored) {
        }
        String prefix = new String(bytes, 0, Math.min(bytes.length, 256), StandardCharsets.ISO_8859_1);
        Matcher declaration = Pattern
                .compile("(?is)^\\s*(?:\u00ef\u00bb\u00bf)?<\\?xml\\s[^>]*encoding\\s*=\\s*['\"]([^'\"]+)['\"]")
                .matcher(prefix);
        boolean declaredEncoding = declaration.find();
        if (declaredEncoding) {
            try {
                Charset declared = Charset.forName(declaration.group(1));
                if (!Set.of("UTF-8", "windows-1252", "ISO-8859-1").contains(declared.name())
                        || hasBom(bytes) && !declared.equals(StandardCharsets.UTF_8)) {
                    throw new IllegalArgumentException();
                }
                text = decode(hasBom(bytes) ? Arrays.copyOfRange(bytes, 3, bytes.length) : bytes, declared);
                encoding = declared.name();
            } catch (Exception e) {
                encoding = null;
                text = null;
            }
        }
        // Legacy SOAP writers also emit Windows-1252 without an XML declaration.
        // Accept only a complete, unambiguous known SOAP contract; never override a declaration or BOM.
        if (text == null && !declaredEncoding && !hasBom(bytes)) {
            try {
                String legacy = decode(bytes, Charset.forName("windows-1252"));
                List<String> known = exports.candidates(legacy, "XML");
                if (known.size() == 1 && known.get(0).startsWith("ACHDI-SOAP-")) {
                    text = legacy;
                    encoding = "windows-1252";
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (text == null && !declaredEncoding && !hasBom(bytes)) {
            try {
                String legacy = decode(bytes, Charset.forName("windows-1252"));
                legacyHint = legacy;
                List<String> known = batchCandidates(legacy);
                if (known.size() == 1) {
                    text = legacy;
                    encoding = "windows-1252";
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        boolean invalidJson = false;
        String format = "UNSUPPORTED", contract = null, layout = null;
        List<String> candidates = new ArrayList<>();
        if (text != null) {
            String stripped = text.stripLeading();
            if (stripped.startsWith("{") || stripped.startsWith("[")) {
                format = "JSON";
                try {
                    JsonNode root = Catalog.JSON.copy()
                            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                            .readTree(text);
                    if (root != null && root.isObject() && !root.isEmpty()) {
                        for (JsonNode c : catalog.inventory().path("contracts")) {
                            Set<String> known = new HashSet<>();
                            rules.addDeclaredFields(c.path("id").asText(), known);
                            c.path("fields").forEach(f -> known.add(f.path("name").asText()));
                            if (c.path("id").asText().equals("PropostaRequest")) {
                                known.add("ListaParcelas");
                                known.add("ListaCoberturas");
                            }
                            boolean match = true;
                            for (var keys = root.fieldNames(); keys.hasNext();) {
                                if (!known.contains(keys.next())) {
                                    match = false;
                                }
                            }
                            if (match) {
                                candidates.add(c.path("id").asText());
                            }
                        }
                    }
                    if (candidates.size() == 1) {
                        contract = candidates.get(0);
                    }
                } catch (Exception ignored) {
                    invalidJson = true;
                }
                List<String> structured = exports.candidates(text, "JSON");
                if (!structured.isEmpty()) {
                    candidates.clear();
                    candidates.addAll(structured);
                }
                if (candidates.size() == 1) {
                    contract = candidates.get(0);
                } else {
                    contract = null;
                }
            } else if (stripped.startsWith("<")
                    && !stripped.matches("(?is)^<(?:!doctype\\s+html|html|body|table|div|p)(?:\\s|>).*")) {
                format = "XML";
                candidates.addAll(exports.candidates(text, "XML"));
                if (candidates.size() == 1) {
                    contract = candidates.get(0);
                }
            } else if (stripped.strip().matches("(?i)^https?://[^\\s]+$")) {
                format = "TEXT";
                contract = "URL-Redacted";
            } else if (ObservationPolicy.recognized(text)) {
                format = "TEXT";
                contract = ObservationPolicy.CONTRACT;
            } else {
                List<String> lines = text.lines().toList();
                candidates.addAll(batchCandidates(text));
                if (!candidates.isEmpty()) {
                    format = "BATCH";
                    if (candidates.size() == 1) {
                        layout = candidates.get(0);
                    } else if (lines.get(0).startsWith("HE") && lines.get(0).length() >= 20) {
                        String insurer = lines.get(0).substring(10, 20).replaceFirst("^0+", "");
                        String specific = switch (insurer) {
                            case "1589" -> "SA-TProcessamentoTipado1589Parcela";
                            case "6572" -> "ACHDI-TProcessamentoTipado6572Parcela";
                            default -> "";
                        };
                        if (candidates.contains(specific)) {
                            candidates = new ArrayList<>(List.of(specific));
                            layout = specific;
                        }
                    }
                }
            }
        }
        String diagnostic = null;
        if (format.equals("BATCH") && "UTF-8".equals(encoding) && text.chars().anyMatch(c -> c > 127)) {
            diagnostic = BatchDiagnostic.MULTIBYTE;
        } else if (declaredEncoding && encoding == null) {
            diagnostic = "A codificação declarada no XML é inválida, incompatível com os bytes ou não suportada. "
                    + "Confira a exportação na origem.";
        } else if (format.equals("UNSUPPORTED")) {
            diagnostic = BatchDiagnostic.explain(catalog, text != null ? text : legacyHint);
            if (diagnostic == null) {
                diagnostic = encoding == null
                        ? "Não foi possível confirmar a codificação e o layout. Confira a origem do arquivo e a versão do contrato."
                        : "Conteúdo sem política de sanitização. Confira se o arquivo contém um payload de seguro em JSON, XML ou batch.";
            }
        } else if (candidates.size() > 1) {
            diagnostic = "Há " + candidates.size()
                    + " contratos ou layouts possíveis. Selecione o correto no envio individual.";
        } else if (format.equals("JSON") && contract == null) {
            diagnostic = invalidJson ? "JSON inválido ou com chaves duplicadas. Confira a sintaxe do arquivo."
                    : "JSON sem contrato identificado. Confira a estrutura e se há campos novos ou chaves duplicadas.";
        }
        return new Entry(index, raw.path(), bytes.length, format, encoding, contract, layout, List.copyOf(candidates),
                encoding != null && (format.equals("XML") || contract != null || layout != null) ? "REVIEW"
                        : "NEEDS_SELECTION",
                diagnostic);
    }

    private List<String> batchCandidates(String text) {
        List<String> found = new ArrayList<>(), lines = text.lines().filter(line -> !line.isBlank()).toList();
        if (lines.isEmpty() || lines.get(0).length() < 2) {
            return found;
        }
        for (JsonNode layout : catalog.layouts()) {
            if (RenewalDetails.automatic(layout.path("nome").asText())) {
                if (RenewalDetails.envelopeMatches(layout.path("nome").asText(), lines)) {
                    found.add(layout.path("nome").asText());
                }
                continue;
            }
            if (RenewalDetails.supports(layout.path("nome").asText())) {
                if (lines.stream().allMatch(line -> RenewalDetails.matches(layout.path("nome").asText(), line))) {
                    found.add(layout.path("nome").asText());
                }
                continue;
            }
            Map<String, JsonNode> records = new HashMap<>();
            for (JsonNode record : layout.path("registros")) {
                records.put(record.path("codigo").asText(), record);
            }
            boolean saHeader = lines.get(0).startsWith("HE") && lines.get(0).length() >= 20
                    && lines.get(0).substring(10, 20).equals("0000001589");
            boolean match = true;
            for (String line : lines) {
                if (saHeader && PositionalVariants.literalMarker(layout.path("nome").asText(), line)) {
                    continue;
                }
                if (line.length() < 2 || !PositionalVariants.insurerMatches(layout.path("nome").asText(), line)
                        || !PositionalVariants.matchesWidth(layout.path("nome").asText(),
                                records.get(line.substring(0, 2)), line)) {
                    match = false;
                    break;
                }
            }
            if (match) {
                found.add(layout.path("nome").asText());
            }
        }
        return found;
    }

    private static boolean hasBom(byte[] b) {
        return b.length >= 3 && (b[0] & 255) == 239 && (b[1] & 255) == 187 && (b[2] & 255) == 191;
    }

    private static String decode(byte[] bytes, Charset charset) {
        try {
            return charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (Exception e) {
            throw new IllegalArgumentException("Encoding incompativel");
        }
    }

    private static String path(String name) {
        String normalized = name.replace('\\', '/');
        if (normalized.length() > 512 || normalized.startsWith("/") || normalized.contains(":")
                || normalized.chars().anyMatch(c -> c < 32)) {
            throw new IllegalArgumentException("Caminho inseguro no ZIP");
        }
        String[] parts = normalized.split("/", -1);
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].equals("..") || parts[i].equals(".") || parts[i].isEmpty() && i < parts.length - 1) {
                throw new IllegalArgumentException("Caminho inseguro no ZIP");
            }
        }
        return normalized;
    }

    public static Map<String, byte[]> readEntries(String base64) {
        var entries = new LinkedHashMap<String, byte[]>();
        for (var raw : read(base64)) {
            entries.put(raw.path(), raw.bytes());
        }
        return entries;
    }

    private static List<Raw> read(String base64) {
        if (base64 == null) {
            throw new IllegalArgumentException("ZIP nao informado");
        }
        byte[] compressed;
        try {
            compressed = Base64.getDecoder().decode(base64);
        } catch (Exception e) {
            throw new IllegalArgumentException("ZIP base64 invalido");
        }
        if (compressed.length < 4 || compressed[0] != 'P' || compressed[1] != 'K') {
            throw new IllegalArgumentException("ZIP invalido");
        }
        List<Raw> result = new ArrayList<>();
        Set<String> names = new HashSet<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(compressed), ZipNames.LEGACY)) {
            ZipEntry entry;
            byte[] block = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                String name = path(ZipNames.name(entry));
                if (!names.add(name.toLowerCase(Locale.ROOT))) {
                    throw new IllegalArgumentException("Nomes duplicados apos normalizacao no ZIP");
                }
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                int n;
                while ((n = zip.read(block)) != -1) {
                    buffer.write(block, 0, n);
                }
                zip.closeEntry();
                if (entry.isDirectory()) {
                    if (buffer.size() != 0) {
                        throw new IllegalArgumentException("Diretorio ZIP com conteudo");
                    }
                    continue;
                }
                result.add(new Raw(name, buffer.toByteArray()));
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (IOException e) {
            throw new IllegalArgumentException("ZIP ilegivel, corrompido ou nao suportado");
        }
        if (result.isEmpty()) {
            throw new IllegalArgumentException("ZIP sem arquivos");
        }
        for (Raw r : result) {
            if (r.path().endsWith("/")) {
                throw new IllegalArgumentException("Arquivo ZIP com caminho de diretorio");
            }
            for (Raw other : result) {
                if (other != r
                        && other.path().toLowerCase(Locale.ROOT).startsWith(r.path().toLowerCase(Locale.ROOT) + "/")) {
                    throw new IllegalArgumentException("Conflito arquivo/diretorio no ZIP");
                }
            }
        }
        return result;
    }
}
