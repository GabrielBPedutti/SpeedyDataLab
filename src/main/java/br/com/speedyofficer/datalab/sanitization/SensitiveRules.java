package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.identity.Synthetic;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/** Regras adicionais validadas contra os contratos locais do catálogo. */
public final class SensitiveRules {

    private static final int MAX_BYTES = 1024 * 1024;
    private static final Set<String> ACTIONS = Set.of("NAME", "DIGITS", "PHONE", "EMAIL", "ADDRESS", "DOCUMENT",
            "PLATE", "VIN", "REVIEW");

    private record Target(String format, String layout, String record, String field, int start) {
    }

    private record JsonTarget(String project, String layout, String field) {
    }

    private final Map<Target, String> actions;
    private final Map<JsonTarget, String> jsonActions;
    private final JsonNode rules;
    private static final Set<String> PROJECTS = Set.of("ACSA", "ACAllianz", "ACHDI", "ACZurich");

    private SensitiveRules(Map<Target, String> actions, Map<JsonTarget, String> jsonActions, JsonNode rules) {
        this.actions = Map.copyOf(actions);
        this.jsonActions = Map.copyOf(jsonActions);
        this.rules = rules.deepCopy();
    }

    public static SensitiveRules load(Catalog catalog, Path file) {
        int number = 0;
        try {
            if (catalog == null || file == null) {
                throw invalid();
            }
            byte[] bytes;
            try (InputStream in = Files.newInputStream(file)) {
                bytes = in.readNBytes(MAX_BYTES + 1);
            }
            if (bytes.length > MAX_BYTES) {
                throw invalid();
            }
            String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            if (json.startsWith("\uFEFF")) {
                json = json.substring(1);
            }
            JsonNode root = Catalog.JSON.copy()
                    .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(json);
            keys(root, Set.of("version", "rules"));
            if (!root.path("version").isIntegralNumber() || !root.path("version").canConvertToInt()
                    || root.path("version").intValue() != 1 || !root.path("rules").isArray()) {
                throw invalid();
            }
            if (root.path("rules").isEmpty()) {
                return new SensitiveRules(Map.of(), Map.of(), root);
            }
            ExportContracts exports = new ExportContracts();
            JsonNode inventory = catalog.inventory(), xmlFields = catalog.xmlFields();
            Map<Target, String> actions = new HashMap<>();
            Map<JsonTarget, String> jsonActions = new HashMap<>();
            for (JsonNode rule : root.path("rules")) {
                number++;
                String format = string(rule, "format"), layout = string(rule, "layout"), field = string(rule, "field");
                String project = string(rule, "project"), action = string(rule, "action");
                if (!ACTIONS.contains(action)) {
                    throw invalid();
                }
                String record = "";
                int start = 0;
                if (format.equals("BATCH")) {
                    keys(rule, Set.of("project", "format", "layout", "record", "field", "start", "action"));
                    record = string(rule, "record");
                    JsonNode pos = rule.path("start");
                    if (!pos.isIntegralNumber() || !pos.canConvertToInt() || pos.intValue() < 1) {
                        throw invalid();
                    }
                    start = pos.intValue();
                    String expectedProject = batchProject(inventory, layout);
                    if (!project.equals(expectedProject)) {
                        throw invalid();
                    }
                    JsonNode found = null;
                    for (JsonNode r : catalog.layout(layout).path("registros")) {
                        if (r.path("codigo").asText().equals(record)) {
                            for (JsonNode f : r.path("campos")) {
                                if (f.path("nome").asText().equals(field) && f.path("inicio").asInt() == start) {
                                    if (found != null) {
                                        throw invalid();
                                    }
                                    found = f;
                                }
                            }
                        }
                    }
                    if (found == null || record.length() != 2) {
                        throw invalid();
                    }
                    protection(field, found.path("action").asText(""), action);
                } else if (format.equals("JSON") || format.equals("XML")) {
                    keys(rule, Set.of("project", "format", "layout", "field", "action", "newField"));
                    boolean newField = rule.has("newField");
                    if (newField && (!rule.path("newField").isBoolean() || !rule.path("newField").booleanValue())) {
                        throw invalid();
                    }
                    JsonNode profile = exports.find(layout);
                    if (profile != null) {
                        if (newField || field.startsWith("Autenticacao.") || field.contains(".Autenticacao.")
                                || !profile.path("format").asText().equals(format)
                                || !project.equals(prefixProject(layout))) {
                            throw invalid();
                        }
                        JsonNode f = profile.path("fields").get(field);
                        if (f == null) {
                            throw invalid();
                        }
                        protection(f.path("name").asText(), f.path("action").asText(""), action);
                    } else if (format.equals("XML")) {
                        if (newField || !layout.equals("SOAP-SA") || !project.equals("SA")) {
                            throw invalid();
                        }
                        JsonNode f = named(xmlFields, field);
                        if (f == null) {
                            throw invalid();
                        }
                        protection(field, "", action);
                    } else {
                        JsonNode contract = null;
                        for (JsonNode c : inventory.path("contracts")) {
                            if (c.path("id").asText().equals(layout)) {
                                contract = c;
                            }
                        }
                        if (contract == null || !(project.equals("AC") || PROJECTS.contains(project))) {
                            throw invalid();
                        }
                        JsonNode f = named(contract.path("fields"), field);
                        if (Set.of("ListaParcelas", "ListaCoberturas").contains(field)) {
                            throw invalid();
                        }
                        if (newField ? f != null || !field.matches("[A-Za-z][A-Za-z0-9_]{0,127}") : f == null) {
                            throw invalid();
                        }
                        protection(field, "", action);
                    }
                } else {
                    throw invalid();
                }
                if (format.equals("JSON")) {
                    if (jsonActions.putIfAbsent(new JsonTarget(project, layout, field), action) != null) {
                        throw invalid();
                    }
                    continue;
                }
                Target target = new Target(format, layout, record, field, start);
                if (actions.putIfAbsent(target, action) != null) {
                    throw invalid();
                }
            }
            number = 0;
            for (var e : jsonActions.entrySet()) {
                JsonTarget k = e.getKey();
                String shared = jsonActions.get(new JsonTarget("AC", k.layout(), k.field()));
                if (shared != null && !shared.equals(e.getValue()) && !e.getValue().equals("REVIEW")) {
                    throw invalid();
                }
            }
            return new SensitiveRules(actions, jsonActions, root);
        } catch (Exception e) {
            // Exceções de I/O e de parsing podem conter trechos do arquivo.
            if (number > 0) {
                throw new IllegalArgumentException("Regra sensível inválida na posição " + number
                        + ". Confira projeto, contrato, campo, posição, ação e duplicidade.");
            }
            throw new IllegalArgumentException(
                    "Não foi possível validar sensitive-rules.json. Confira arquivo, UTF-8 e versão 1.");
        }
    }

    private static String batchProject(JsonNode inventory, String layout) {
        if (layout.equals("santander-emissao-propostas")) {
            return "AC";
        }
        if (layout.matches("hdi-.*-1589")) {
            return "SA";
        }
        for (JsonNode p : inventory.path("products")) {
            String id = p.path("id").asText();
            if (layout.startsWith(id + "-")) {
                return id;
            }
        }
        throw invalid();
    }

    private static String prefixProject(String layout) {
        if (layout.equals("Speedy-Multicalculo") || layout.startsWith("SA-")) {
            return "SA";
        }
        if (layout.startsWith("ACHDI-")) {
            return "ACHDI";
        }
        if (layout.startsWith("AC-")) {
            return "AC";
        }
        return "AC";
    }

    private static JsonNode named(JsonNode fields, String name) {
        JsonNode found = null;
        for (JsonNode f : fields) {
            if (f.path("name").asText().equals(name)) {
                if (found != null) {
                    throw invalid();
                }
                found = f;
            }
        }
        return found;
    }

    private static void protection(String field, String explicit, String action) {
        String n = Synthetic.normalized(field).replaceFirst("\\d+$", "");
        if (n.contains("filler") || n.contains("susep") || n.contains("tipoderegistro") || n.contains("tiporegistro")
                || n.startsWith("codigo") && n.contains("seguradora")) {
            throw invalid();
        }
        if (action.equals("REVIEW")) {
            return;
        }
        String policy = FieldPolicies.policy(field);
        if (!policy.equals("PRESERVE") && !policy.equals(action)) {
            throw invalid();
        }
        if (!explicit.isEmpty() && !explicit.equals("PRESERVE") && !explicit.equals(action)) {
            throw invalid();
        }
    }

    private static void keys(JsonNode node, Set<String> allowed) {
        if (node == null || !node.isObject()) {
            throw invalid();
        }
        Iterator<String> names = node.fieldNames();
        while (names.hasNext()) {
            if (!allowed.contains(names.next())) {
                throw invalid();
            }
        }
    }

    private static String string(JsonNode node, String key) {
        if (!node.path(key).isTextual() || node.path(key).textValue().isBlank()) {
            throw invalid();
        }
        return node.path(key).textValue();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Arquivo de regras sensíveis inválido");
    }

    public String action(String format, String layout, String record, String field, int start) {
        if ("JSON".equals(format)) {
            return jsonActions.get(new JsonTarget(prefixProject(layout), layout, field));
        }
        return actions.get(new Target(format, layout, "BATCH".equals(format) ? record : "", field,
                "BATCH".equals(format) ? start : 0));
    }

    public String jsonAction(String project, String layout, String field) {
        if (project != null && !project.isBlank() && !PROJECTS.contains(project)) {
            throw new IllegalArgumentException("Projeto inválido para contrato JSON compartilhado");
        }
        if (project == null || project.isBlank()) {
            for (JsonTarget target : jsonActions.keySet()) {
                if (target.layout().equals(layout) && target.field().equals(field) && !target.project().equals("AC")) {
                    throw new IllegalArgumentException("Projeto obrigatório para regra sensível específica");
                }
            }
            return jsonActions.get(new JsonTarget("AC", layout, field));
        }
        String specific = jsonActions.get(new JsonTarget(project, layout, field));
        return specific != null ? specific : jsonActions.get(new JsonTarget("AC", layout, field));
    }

    public void addDeclaredFields(String layout, Set<String> fields) {
        for (JsonNode rule : rules.path("rules")) {
            if (rule.path("newField").asBoolean(false) && rule.path("layout").asText().equals(layout)) {
                fields.add(rule.path("field").asText());
            }
        }
    }

    public JsonNode description() {
        return rules.deepCopy();
    }
}
