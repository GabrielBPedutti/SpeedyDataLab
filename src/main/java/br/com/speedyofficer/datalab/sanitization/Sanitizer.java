package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.BatchDiagnostic;
import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.catalog.Record13Layouts;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.canonical;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.policy;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.retainedSensitive;

/** Selective pseudonymization. Source bytes and correspondence tables are never persisted. */
public final class Sanitizer {

    public record Input(String format, String contract, String layout, String encoding, String contentBase64,
            String project) {

        public Input(String format, String contract, String layout, String encoding, String contentBase64) {
            this(format, contract, layout, encoding, contentBase64, null);
        }
    }

    public record Request(List<Input> files, List<String> preserveFields, Map<String, String> documentTypes,
            List<String> preserveFieldPaths) {

        public Request(List<Input> files, List<String> fields, Map<String, String> types) {
            this(files, fields, types, null);
        }

        public Request(List<Input> files, List<String> preserveFields) {
            this(files, preserveFields, null);
        }
    }

    public record Change(int file, String field, String action, String reason) {
    }

    public record Edit(int file, int startByte, int endByte, int replacementBytes, String reason) {
    }

    public record Output(String name, String format, String encoding, String contentBase64, String sha256,
            List<Edit> edits) {
    }

    public record Result(List<Output> files, List<Change> report, List<String> warnings) {
    }

    private final Catalog catalog;
    private final ExportContracts exports = new ExportContracts();
    private final Path rulesFile;
    private final JsonSanitizer json;
    private final XmlSanitizer xml;
    private final BatchSanitizer batch;
    private final ObservationSanitizer messages;
    private final ExportSanitizer export;

    public Sanitizer(Catalog catalog) {
        this(catalog, Path.of(System.getProperty("speedy.sensitiveRules", "sensitive-rules.json")));
    }

    Sanitizer(Catalog catalog, Path rulesFile) {
        this.catalog = catalog;
        this.rulesFile = rulesFile;
        this.json = new JsonSanitizer(catalog);
        this.xml = new XmlSanitizer(catalog);
        this.batch = new BatchSanitizer(catalog);
        this.messages = new ObservationSanitizer(catalog, batch);
        this.export = new ExportSanitizer(exports);
    }

    public Object description() {
        SensitiveRules rules = SensitiveRules.load(catalog, rulesFile);
        var root = Catalog.JSON.createObjectNode();
        root.set("sensitiveRules", rules.description());
        var contracts = root.putArray("contracts");
        for (JsonNode c : catalog.inventory().path("contracts")) {
            String id = c.path("id").asText();
            var fields = contracts.addObject().put("id", id).putArray("fields");
            for (JsonNode f : c.path("fields")) {
                String name = f.path("name").asText();
                String action = Objects.requireNonNullElse(rules.action("JSON", id, null, name, 0), policy(name));
                fields.addObject()
                        .put("name", name)
                        .put("action", action)
                        .put("sensitivePreserved", action.equals("PRESERVE") && retainedSensitive(name));
            }
        }
        var layouts = root.putArray("layouts");
        for (JsonNode l : catalog.layouts()) {
            layouts.add(l.path("nome").asText());
        }
        var xml = root.putArray("xmlFields");
        for (JsonNode f : catalog.xmlFields()) {
            String name = f.path("name").asText();
            xml.addObject()
                    .put("name", name)
                    .put("action",
                            Objects.requireNonNullElse(rules.action("XML", "SOAP-SA", null, name, 0), policy(name)));
        }
        JsonNode profiles = exports.profiles().deepCopy();
        for (JsonNode profile : profiles) {
            profile.path("fields").fields().forEachRemaining(e -> {
                String action = rules.action(profile.path("format").asText(), profile.path("id").asText(), null,
                        e.getKey(), 0);
                if (action != null) {
                    ((ObjectNode) e.getValue()).put("action", action);
                }
            });
        }
        root.set("exportContracts", profiles);
        try (var stream = Sanitizer.class.getResourceAsStream("/catalog/sanitizer-business-log.json")) {
            root.set("businessLogContract", Catalog.JSON.readTree(stream));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        try (var stream = Sanitizer.class.getResourceAsStream("/catalog/sanitizer-record13.json")) {
            root.set("record13Variants", Catalog.JSON.readTree(stream));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        var specialized = root.putArray("record13Layouts");
        Record13Layouts.LAYOUTS.stream().sorted().forEach(specialized::add);
        root.putArray("textContracts").add(ObservationPolicy.CONTRACT).add("URL-Redacted");
        root.put("literalPreservation", true);
        root.set("transportAliases", Catalog.JSON.valueToTree(TransportUrl.aliases()));
        root.put("warning",
                "Sanitizacao seletiva: campos de risco e referencias preservados podem permitir reidentificacao. Nao e garantia de anonimato.");
        return root;
    }

    public SensitiveRules snapshot() {
        return SensitiveRules.load(catalog, rulesFile);
    }

    public Result sanitize(Request request) {
        return sanitize(request, snapshot());
    }

    public Result sanitize(Request request, SensitiveRules rules) {
        if (request.files() == null || request.files().isEmpty()) {
            throw new IllegalArgumentException("Selecione ao menos um arquivo");
        }
        List<Change> report = new ArrayList<>();
        SanitizationContext ctx = prepareContext(request, rules, report);
        List<Output> out = new ArrayList<>();
        for (int i = 0; i < request.files().size(); i++) {
            out.add(sanitizeFile(request.files().get(i), ctx, i));
        }
        return finish(ctx, out, report);
    }

    private SanitizationContext prepareContext(Request request, SensitiveRules rules, List<Change> report) {
        Set<String> known = new HashSet<>();
        for (JsonNode p : exports.profiles()) {
            p.path("fields").elements().forEachRemaining(f -> known.add(canonical(f.path("name").asText())));
        }
        for (JsonNode c : catalog.inventory().path("contracts")) {
            for (JsonNode f : c.path("fields")) {
                known.add(canonical(f.path("name").asText()));
            }
        }
        for (JsonNode l : catalog.layouts()) {
            for (JsonNode r : l.path("registros")) {
                for (JsonNode f : r.path("campos")) {
                    known.add(canonical(f.path("nome").asText()));
                }
            }
        }
        for (JsonNode field : catalog.xmlFields()) {
            known.add(canonical(field.path("name").asText()));
        }
        if (request.preserveFields() != null) {
            for (String field : request.preserveFields()) {
                if (!known.contains(canonical(field))) {
                    throw new IllegalArgumentException("Excecao de preservacao fora do catalogo");
                }
            }
        }
        Map<String, String> documentTypes = new HashMap<>();
        if (request.documentTypes() != null) {
            for (var item : request.documentTypes().entrySet()) {
                String field = canonical(item.getKey()), kind = item.getValue();
                if (!known.contains(field) || !policy(field).equals("DOCUMENT")
                        || !Set.of("CPF", "CNPJ").contains(kind)) {
                    throw new IllegalArgumentException("Tipo de documento exige campo pessoal conhecido e CPF ou CNPJ");
                }
                if (field.contains("cpf") && !field.contains("cnpj") && !field.contains("cgc") && kind.equals("CNPJ")
                        || field.contains("cnpj") && !field.contains("cpf") && kind.equals("CPF")) {
                    throw new IllegalArgumentException("Tipo de documento contradiz o campo");
                }
                documentTypes.put(field, kind);
            }
        }
        Set<String> exceptions = new HashSet<>();
        if (request.preserveFieldPaths() != null) {
            for (String target : request.preserveFieldPaths()) {
                int separator = target.indexOf(':');
                if (separator < 1) {
                    throw new IllegalArgumentException("Excecao exige contrato:caminho exato");
                }
                JsonNode profile = exports.find(target.substring(0, separator));
                if (profile == null || !profile.path("fields").has(target.substring(separator + 1))) {
                    throw new IllegalArgumentException("Excecao contextual fora do contrato");
                }
                exceptions.add(target);
            }
        }
        SanitizationContext ctx = new SanitizationContext(request.preserveFields(), documentTypes, rules, messages,
                (file, field, action, reason) -> report.add(new Change(file, field, action, reason)));
        ctx.preserveFieldPaths.addAll(exceptions);
        collectPersonTypes(request, ctx);
        collectAccounts(request, ctx);
        collectDocumentKinds(request, ctx);
        return ctx;
    }

    private Output sanitizeFile(Input input, SanitizationContext ctx, int i) {
        if (input.contentBase64() == null) {
            throw new IllegalArgumentException("Arquivo nao informado");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(input.contentBase64());
        } catch (Exception e) {
            throw new IllegalArgumentException("Conteudo base64 invalido");
        }

        Charset charset;
        try {
            charset = Charset.forName(input.encoding() == null ? "UTF-8" : input.encoding());
        } catch (Exception e) {
            throw new IllegalArgumentException("Encoding invalido");
        }
        if (!Set.of("UTF-8", "windows-1252", "ISO-8859-1").contains(charset.name())) {
            throw new IllegalArgumentException("Encoding nao suportado");
        }
        String text = decode(bytes, charset);
        if ("BATCH".equalsIgnoreCase(input.format()) && charset.equals(StandardCharsets.UTF_8)
                && text.substring(text.startsWith("\uFEFF") ? 1 : 0).chars().anyMatch(c -> c > 127)) {
            throw new IllegalArgumentException(BatchDiagnostic.MULTIBYTE);
        }
        String format = input.format() == null ? "" : input.format().toUpperCase(Locale.ROOT);
        String sanitized;
        ctx.observationLayout = input.layout();
        ctx.contract = input.contract();
        ctx.project = input.project();
        ctx.patches = new ArrayList<>();
        ctx.approvedBusinessLogValues.clear();
        try {
            JsonNode profile = exports.find(input.contract());
            sanitized = profile != null ? export.sanitize(text, format, profile, ctx, i) : switch (format) {
                case "JSON" -> json.sanitize(text, input.contract(), ctx, i);
                case "BATCH" -> batch.sanitize(text, input.layout(), ctx, i);
                case "XML" -> xml.sanitize(text, ctx, i);
                case "TEXT" -> {
                    if ("URL-Redacted".equals(input.contract())) {
                        String url = TransportUrl.sanitize(text);
                        ctx.note(i, "conteudo.authority", "REPLACE", "TRANSPORT_AUTHORITY_ALIAS");
                        yield url;
                    }
                    if (ObservationPolicy.CONTRACT.equals(input.contract())) {
                        yield messages.observation(text, ctx, i, "conteudo");
                    }
                    ctx.note(i, "conteudo", "REPLACE", "FREE_TEXT_CLEARED");
                    yield "Conteudo textual removido na sanitizacao.";
                }
                default -> throw new IllegalArgumentException("Formato indisponivel");
            };
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Estrutura invalida; arquivo nao sanitizado");
        }
        if (!charset.newEncoder().canEncode(sanitized)) {
            throw new IllegalArgumentException("Substituicao nao representavel no encoding");
        }
        if (format.equals("TEXT")) {
            ctx.patches = text.equals(sanitized) ? List.of()
                    : Set.of(ObservationPolicy.CONTRACT, "URL-Redacted")
                            .contains(input.contract() == null ? "" : input.contract())
                                    ? LiteralPatcher.diff(text, sanitized)
                                    : List.of(new LiteralPatcher.Patch(0, text.length(), sanitized));
        }
        List<Edit> edits = new ArrayList<>();
        int charCursor = 0, byteCursor = 0;
        for (var patch : ctx.patches.stream().sorted(Comparator.comparingInt(LiteralPatcher.Patch::start)).toList()) {
            int startByte = byteCursor + text.substring(charCursor, patch.start()).getBytes(charset).length,
                    endByte = startByte + text.substring(patch.start(), patch.end()).getBytes(charset).length;
            edits.add(new Edit(i + 1, startByte, endByte, patch.replacement().getBytes(charset).length,
                    "APPROVED_CONTENT_PATCH"));
            charCursor = patch.end();
            byteCursor = endByte;
        }
        byte[] result = sanitized.getBytes(charset);
        return new Output(
                "sanitizado-" + (i + 1)
                        + (Set.of("BATCH", "TEXT").contains(format) ? ".txt" : format.equals("XML") ? ".xml" : ".json"),
                format, charset.name(), Base64.getEncoder().encodeToString(result), Synthetic.hash(result),
                List.copyOf(edits));
    }

    private Result finish(SanitizationContext ctx, List<Output> out, List<Change> report) {
        if (!ctx.documentErrors.isEmpty()) {
            throw new IllegalArgumentException(
                    "Documentos sem tipo/estrutura reconhecidos: " + String.join("; ", ctx.documentErrors)
                            + ". Confira a versão do contrato XML. O lote não foi exportado.");
        }
        List<String> warnings = new ArrayList<>(List.of(
                "Sanitizacao seletiva, sem garantia de anonimato. Referencias, CEP, datas de nascimento e caracteristicas do risco sao preservados quando presentes e listados no relatorio.",
                "Os originais e a tabela de correspondencia nao sao gravados pela aplicacao. Repeticoes no mesmo lote recebem a mesma substituicao; lotes separados usam aleatoriedade independente.",
                "As politicas iniciais sao classificacoes explicitas por nome de campo; exigem revisao por produto antes do uso externo. A ferramenta nao certifica aceite no runtime."));
        long fillers = report.stream().filter(c -> c.reason().equals("NONEMPTY_FILLER_PRESERVED")).count();
        if (fillers > 0) {
            warnings.add("Conteudo de " + fillers
                    + " campos filler preservado sem sanitizacao; pode conter dados pessoais.");
        }
        if (report.stream().anyMatch(c -> c.reason().equals("LITERAL_BATCH_MARKER_PRESERVED"))) {
            warnings.add(
                    "Linha isolada com ? preservada. Nao e um registro do layout; confira antes de processar a massa.");
        }
        return new Result(List.copyOf(out), List.copyOf(report), List.copyOf(warnings));
    }

    private String personKind(String type) {
        return switch (type) {
            case "1", "F" -> "CPF";
            case "2", "J" -> "CNPJ";
            default -> null;
        };
    }

    private void collectDocumentKinds(Request request, SanitizationContext ctx) {
        for (int i = 0; i < request.files().size(); i++) {
            Input input = request.files().get(i);
            if (!Set.of("JSON", "XML").contains(input.format())) {
                continue;
            }
            try {
                String text = decode(Base64.getDecoder().decode(input.contentBase64()),
                        Charset.forName(input.encoding() == null ? "UTF-8" : input.encoding()));
                if (input.format().equals("JSON")) {
                    if (!Set.of("ACHDI-CotacaoRequest", "AC-PropostaRequest")
                            .contains(input.contract() == null ? "" : input.contract())) {
                        continue;
                    }
                    JsonNode root = Catalog.JSON.readTree(text.startsWith("\uFEFF") ? text.substring(1) : text);
                    if ("ACHDI-CotacaoRequest".equals(input.contract())) {
                        ctx.documentKind(i, "NumeroDocumento", personKind(root.path("CodigoTipoPessoa").asText()));
                    }
                    if ("AC-PropostaRequest".equals(input.contract())) {
                        String first = personKind(root.path("TipoPessoa10").asText()),
                                second = personKind(root.path("TipoPessoaSegurado05").asText());
                        if (first != null && second != null && !first.equals(second)) {
                            throw new IllegalArgumentException("Indicadores PF/PJ conflitantes no pedido");
                        }
                        ctx.documentKind(i, "NumeroCPFCGC10", first == null ? second : first);
                    }
                } else {
                    Document doc = XmlPayloadReader.parse(text);
                    Element root = doc.getDocumentElement();
                    if (!"xmlEntrada".equals(root.getLocalName() == null ? root.getTagName() : root.getLocalName())) {
                        continue;
                    }
                    NodeList first = root.getElementsByTagNameNS("*", "tipoPessoa10"),
                            second = root.getElementsByTagNameNS("*", "tipoPessoaSegurado05");
                    String kind = first.getLength() == 1 ? personKind(first.item(0).getTextContent()) : null,
                            other = second.getLength() == 1 ? personKind(second.item(0).getTextContent()) : null;
                    if (kind != null && other != null && !kind.equals(other)) {
                        throw new IllegalArgumentException("Indicadores PF/PJ conflitantes no XML");
                    }
                    ctx.documentKind(i, "xmlEntrada.registro10SeguradoI.numeroCPFCGC10", kind == null ? other : kind);
                }
            } catch (IllegalArgumentException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalArgumentException("Estrutura de documento invalida; valores nao expostos");
            }
        }
    }

    private void collectAccounts(Request request, SanitizationContext ctx) {
        for (Input input : request.files()) {
            if (input.format().equals("BATCH") && BatchSanitizer.hasCtBankFields(input.layout())) {
                ctx.bankAccounts.collectCtAccounts(decode(Base64.getDecoder().decode(input.contentBase64()),
                        Charset.forName(input.encoding() == null ? "UTF-8" : input.encoding())));
                continue;
            }
            JsonNode profile = exports.find(input.contract());
            if (profile == null || !profile.path("id")
                    .asText()
                    .matches("AC-PropostaRequest|AC-HDIFamily-Multicalculo|ACHDI-SOAP-.*")) {
                continue;
            }
            try {
                String text = decode(Base64.getDecoder().decode(input.contentBase64()),
                        Charset.forName(input.encoding() == null ? "UTF-8" : input.encoding()));
                if (input.format().equals("JSON")) {
                    ctx.bankAccounts
                            .collect(Catalog.JSON.readTree(text.startsWith("\uFEFF") ? text.substring(1) : text));
                } else if (input.format().equals("XML")) {
                    ctx.bankAccounts.collect(XmlPayloadReader.parse(text));
                }
            } catch (IllegalArgumentException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalArgumentException("Estrutura bancaria invalida; valores nao expostos");
            }
        }
    }

    private void collectPersonTypes(Request request, SanitizationContext ctx) {
        for (Input input : request.files()) {
            if ("BATCH".equalsIgnoreCase(input.format()) && input.layout() != null
                    && Record13Layouts.LAYOUTS.contains(input.layout())) {
                if (input.contentBase64() == null) {
                    throw new IllegalArgumentException("Arquivo nao informado");
                }
                String text = decode(Base64.getDecoder().decode(input.contentBase64()),
                        Charset.forName(input.encoding() == null ? "UTF-8" : input.encoding()));
                if (text.startsWith("\uFEFF")) {
                    text = text.substring(1);
                }
                JsonNode record = null;
                for (JsonNode r : catalog.layout(input.layout()).path("registros")) {
                    if (r.path("codigo").asText().equals("05")) {
                        record = r;
                    }
                }
                if (record == null) {
                    continue;
                }
                int width = 0;
                for (JsonNode f : record.path("campos")) {
                    width = Math.max(width, f.path("fim").asInt());
                }
                for (String line : text.split("\\r\\n|\\r|\\n")) {
                    if (line.startsWith("05") && line.length() == width) {
                        String type = line.substring(251, 252);
                        ctx.personTypes
                                .computeIfAbsent(input.layout() + ":" + line.substring(2, 14), k -> new HashSet<>())
                                .add(type.equals("1") ? "F" : type.equals("2") ? "J" : "UNKNOWN");
                    }
                }
            }
        }
    }

    private static String decode(byte[] bytes, Charset charset) {
        try {
            return charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (Exception e) {
            throw new IllegalArgumentException("Bytes incompatíveis com encoding informado");
        }
    }

}
