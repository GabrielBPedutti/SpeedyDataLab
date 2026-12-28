package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.identity.BankAccounts;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.identity.TaxDocument;
import br.com.speedyofficer.datalab.identity.VehicleIdentifiers;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.w3c.dom.Document;

import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.canonical;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.policy;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.retainedSensitive;

/** Per-request state. Never share mappings, keys or pending patches between batches. */
final class SanitizationContext {

    @FunctionalInterface
    interface ChangeSink {

        void add(int file, String field, String action, String reason);
    }

    interface Messages {

        String observation(String text, SanitizationContext ctx, int file, String path);

        String partnerMessage(String text, SanitizationContext ctx, int file, String path);
    }

    List<LiteralPatcher.Patch> patches = new ArrayList<>();

    String observationLayout;
    String contract;
    String project;
    final SensitiveRules rules;
    final Set<String> approvedBusinessLogValues = new HashSet<>();
    final Set<String> preserveFieldPaths = new HashSet<>();
    final Map<String, Set<String>> personTypes = new HashMap<>();
    private final Map<String, String> vehicles = new HashMap<>();
    private final Set<String> allocatedVehicles = new HashSet<>();
    int observationDepth;
    private final byte[] key = new byte[32];
    private final Set<String> preserve = new HashSet<>();
    private final ChangeSink changes;
    private final Messages messages;
    private final Map<String, String> documentKinds = new HashMap<>();

    final BankAccounts bankAccounts = new BankAccounts();
    final Set<String> unknownXml = new LinkedHashSet<>();
    final List<String> documentErrors = new ArrayList<>();
    private final Map<String, String> documents = new HashMap<>(), companyRoots = new HashMap<>();
    final Map<String, String> documentTypes;
    private final Set<String> allocatedDocuments = new HashSet<>(), allocatedRoots = new HashSet<>();

    SanitizationContext(List<String> fields, Map<String, String> types, SensitiveRules rules, Messages messages,
            ChangeSink changes) {
        this.messages = messages;
        this.changes = changes;
        this.rules = rules;
        documentTypes = types;
        new SecureRandom().nextBytes(key);
        if (fields != null) {
            fields.forEach(f -> preserve.add(canonical(f)));
        }
    }

    String finishJson(String text, JsonNode resolved) throws Exception {
        patches = LiteralPatcher.jsonPatches(text, resolved);
        return LiteralPatcher.apply(text, patches);
    }

    String finishXml(String text, Document resolved) throws Exception {
        patches = LiteralPatcher.xmlPatches(text, resolved);
        return LiteralPatcher.apply(text, patches);
    }

    void documentKind(int file, String path, String kind) {
        if (kind != null) {
            documentKinds.put(file + ":" + path, kind);
        }
    }

    void note(int file, String field, String action, String reason) {
        changes.add(file + 1, field, action, reason);
    }

    void requireSensitive(String name, String path) {
        if (preserve.contains(canonical(name))
                || preserveFieldPaths.contains(contract + ":" + path.replaceAll("\\[[0-9]+\\]", "[]"))) {
            throw new IllegalArgumentException("Preservacao conflita com regra de campo sensivel");
        }
    }

    String applyRule(String name, String value, int max, int file, String path, String base, String configured) {
        if (configured == null) {
            return replaceAs(name, value, max, file, path, base);
        }
        requireSensitive(name, path);
        if (configured.equals("REVIEW") && !value.isBlank()) {
            throw new IllegalArgumentException("Regra de campo sensivel exige revisao antes de exportar");
        }
        if ((configured.equals("DIGITS") || configured.equals("PHONE")) && !value.isBlank()
                && !value.matches("[0-9 +()./\\-]+")) {
            throw new IllegalArgumentException("Campo sensivel incompativel com tratamento numerico");
        }
        String result = replaceAs(name, value, max, file, path, configured);
        if (result.equals(value) && !value.isBlank() && !value.matches("[0 ./\\-]+")) {
            throw new IllegalArgumentException("Campo sensivel sem substituicao segura");
        }
        return result;
    }

    String replace(String name, String value, int max, int file, String path) {
        return replaceAs(name, value, max, file, path, policy(name));
    }

    String replaceAs(String name, String value, int max, int file, String path, String action) {
        if (preserveFieldPaths.contains(contract + ":" + path.replaceAll("\\[[0-9]+\\]", "[]"))) {
            note(file, path, "PRESERVE", "OPERATOR_PATH_OVERRIDE");
            return value;
        }
        if (preserve.contains(canonical(name))) {
            note(file, path, "PRESERVE", "OPERATOR_OVERRIDE");
            return value;
        }

        if (action.equals("OBSERVATION")) {
            String result = messages.observation(value, this, file, path);
            if (max > 0 && result.length() > max) {
                throw new IllegalArgumentException("Substituicao da observacao excede campo; revise antes de exportar");
            }
            return result;
        }

        if (action.equals("BANK_ACCOUNT")) {
            if (value.isBlank() || value.matches("0+")) {
                note(file, path, "PRESERVE", "EMPTY_BANK_ACCOUNT");
                return value;
            }
            String replacement = bankAccounts.replace(value);
            note(file, path, "REPLACE", bankAccounts.reason(value));
            return replacement;
        }
        if (action.startsWith("ACHDI_")) {
            if (!AchdiPolicies.accepted(action, value)) {
                throw new IllegalArgumentException("O texto do campo " + path
                        + " não segue um padrão reconhecido da HDI. Revise a regra desse campo antes de exportar.");
            }
            note(file, path, "PRESERVE", "CLASSIFIED_" + action);
            return value;
        }
        if (action.equals("BUSINESS_LOG")) {
            if (approvedBusinessLogValues.contains(value)) {
                note(file, path, "PRESERVE", "CLASSIFIED_LOG_FRAGMENT");
                return value;
            }
            if (value.isBlank() || value.matches("[0-9]{1,5};{5}[0-9]{1,3}:[0-9.,+-]+:[0-9.,+-]+")) {
                note(file, path, "PRESERVE", "STRUCTURED_PAYMENT_LOG");
                return value;
            }
            throw new IllegalArgumentException(
                    "Registro90/log de negocio sem gramatica comprovada; revise ou exclua a entrada");
        }
        if (action.equals("PARTNER_MESSAGE")) {
            return messages.partnerMessage(value, this, file, path);
        }
        if (action.equals("REVIEW")) {
            if ("SA-HDI-PropostaRequest".equals(contract) && path.equals("Documento.NomeArquivo")
                    && value.equals("Cotação On-Line")) {
                note(file, path, "PRESERVE", "SYSTEM_ONLINE_ORIGIN_LABEL");
                return value;
            }
            if (value.isBlank() || value.replaceAll("[\\s.\\-/]", "").matches("0+")) {
                return value;
            }
            throw new IllegalArgumentException("Campo exige revisao contextual antes de sanitizar: " + path);
        }
        if (action.equals("CLEAR")) {
            note(file, path, "REPLACE", "FREE_TEXT_OR_CREDENTIAL_CLEARED");
            return "";
        }
        if (canonical(name).equals("filler")) {
            if (!value.matches("[\\s\\x00\\x30]*")) {
                note(file, path, "PRESERVE", "NONEMPTY_FILLER_PRESERVED");
            }
            return value;
        }

        if (action.equals("PRESERVE")) {
            if (retainedSensitive(name)) {
                note(file, path, action, "BUSINESS_FIELD_REQUIRES_REVIEW");
            }
            return value;
        }
        if (action.equals("NAME") && Set.of("N\u00e3o informado", "Nao informado").contains(value)) {
            note(file, path, "PRESERVE", "SYSTEM_NO_PERSON_PLACEHOLDER");
            return value;
        }
        if (value.isBlank()) {
            note(file, path, "PRESERVE", "EMPTY");
            return value;
        }
        if (value.replaceAll("[\\s.\\-/]", "").matches("0+")) {
            note(file, path, "PRESERVE", "EMPTY_PLACEHOLDER");
            return value;
        }
        if (action.equals("CARD") && value.matches("[Xx*\\s.\\-]+")) {
            note(file, path, "PRESERVE", "FULLY_MASKED_CARD");
            return value;
        }
        if (Set.of("PLATE", "VIN").contains(action)) {
            String vehicleValue = value.strip();
            String normalized = (action.equals("PLATE") ? vehicleValue.replace("-", "") : vehicleValue)
                    .toUpperCase(Locale.ROOT);
            if (action.equals("PLATE") && Set.of("S/PLACA", "SEMPLACA", "SEM PLACA").contains(normalized)) {
                note(file, path, "PRESERVE", "UNPLATED_VEHICLE");
                return value;
            }
            String keyId = action + ":" + normalized, replacement = vehicles.get(keyId);
            if (replacement == null) {
                Synthetic random = new Synthetic(Long.parseUnsignedLong(digest(keyId).substring(0, 16), 16));
                for (int attempt = 0; attempt < 1000; attempt++) {
                    String candidate;
                    try {
                        candidate = action.equals("PLATE") ? VehicleIdentifiers.plate(normalized, random, attempt)
                                : VehicleIdentifiers.vin(normalized, random, attempt);
                    } catch (IllegalArgumentException e) {
                        throw new IllegalArgumentException(e.getMessage() + " Campo: " + path);
                    }
                    if (!candidate.equals(normalized) && allocatedVehicles.add(action + ":" + candidate)) {
                        replacement = candidate;
                        vehicles.put(keyId, candidate);
                        break;
                    }
                }
                if (replacement == null) {
                    throw new IllegalArgumentException("Nao foi possivel gerar identificador de veiculo unico");
                }
            }
            if (action.equals("PLATE")) {
                replacement = VehicleIdentifiers.formatPlate(vehicleValue, replacement);
            } else {
                replacement = vehicleValue.substring(0, 11) + replacement.substring(11);
            }
            int vehicleStart = value.indexOf(vehicleValue);
            replacement = value.substring(0, vehicleStart) + replacement
                    + value.substring(vehicleStart + vehicleValue.length());
            if (max > 0 && replacement.length() > max) {
                throw new IllegalArgumentException("Identificador de veiculo excede campo");
            }
            note(file, path, "REPLACE", action);
            return replacement;
        }
        if (action.equals("DOCUMENT")) {
            String inferred = documentKinds.get(file + ":" + path), overridden = documentTypes.get(canonical(name));
            if (inferred != null && overridden != null && !inferred.equals(overridden)) {
                throw new IllegalArgumentException("Tipo de documento contradiz PF/PJ original: " + path);
            }
            TaxDocument.Parsed parsed;
            try {
                parsed = TaxDocument.parse(documentTypes.getOrDefault(canonical(name),
                        documentKinds.getOrDefault(file + ":" + path, name)), value);
            } catch (IllegalArgumentException e) {
                if (documentErrors.size() < 100) {
                    documentErrors.add("arquivo " + (file + 1) + " · " + path + " · "
                            + value.replaceAll("[^A-Za-z0-9]", "").length() + " caracteres · " + e.getMessage());
                }
                return value;
            }
            String keyId = parsed.kind() + ":" + parsed.value();
            String replacement = documents.get(keyId);
            if (replacement == null) {
                Synthetic random = new Synthetic(Long.parseUnsignedLong(digest(keyId).substring(0, 16), 16));
                if (parsed.kind().equals("CPF")) {
                    for (int attempt = 0; attempt < 1000; attempt++) {
                        String candidate = random.cpf("person:" + attempt);
                        if (TaxDocument.validCpf(candidate) && !candidate.equals(parsed.value())
                                && allocatedDocuments.add("CPF:" + candidate)) {
                            replacement = candidate;
                            break;
                        }
                    }
                } else {
                    String root = parsed.value().substring(0, 8), newRoot = companyRoots.get(root);
                    if (newRoot == null) {
                        Synthetic rootRandom = new Synthetic(
                                Long.parseUnsignedLong(digest("CNPJ_ROOT:" + root).substring(0, 16), 16));
                        for (int attempt = 0; attempt < 1000; attempt++) {
                            String candidate = TaxDocument.root(rootRandom, root, attempt);
                            if (!candidate.equals(root) && allocatedRoots.add(candidate)) {
                                newRoot = candidate;
                                companyRoots.put(root, newRoot);
                                break;
                            }
                        }
                    }
                    if (newRoot != null) {
                        replacement = TaxDocument.cnpj(newRoot + parsed.value().substring(8, 12));
                    }
                }
                if (replacement == null) {
                    throw new IllegalArgumentException("Nao foi possivel produzir documento unico valido");
                }
                documents.put(keyId, replacement);
            }
            if (!(parsed.kind().equals("CPF") ? TaxDocument.validCpf(replacement)
                    : TaxDocument.validCnpj(replacement))) {
                throw new IllegalStateException("Documento sintetico invalido");
            }
            String formatted = parsed.format(replacement);
            if (max > 0 && formatted.length() > max) {
                throw new IllegalArgumentException("Documento sintetico excede campo");
            }
            note(file, path, "REPLACE", action);
            return formatted;
        }
        String normalized = action.equals("DOCUMENT") || action.equals("PHONE") || action.equals("DIGITS")
                || action.equals("CARD") ? value.replaceAll("\\D", "") : value.strip().toLowerCase(Locale.ROOT);
        String digest;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            digest = HexFormat.of()
                    .formatHex(mac.doFinal((action + ":" + normalized).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        if (Set.of("NAME", "EMAIL", "ADDRESS").contains(action)) {
            if (action.equals("ADDRESS") && value.chars().noneMatch(Character::isLetterOrDigit)) {
                note(file, path, "PRESERVE", "EMPTY_ADDRESS_MARKER");
                return value;
            }
            String identity = normalized;
            if (action.equals("EMAIL") && normalized.indexOf('@') > 0) {
                identity = normalized.substring(0, normalized.indexOf('@'));
            }
            String token = action.equals("ADDRESS") ? digest : digest("identity:" + Synthetic.normalized(identity));
            String result = FictionalText.replace(action, name, value, max,
                    Long.parseUnsignedLong(token.substring(0, 16), 16),
                    Long.parseUnsignedLong(digest.substring(0, 16), 16));
            note(file, path, "REPLACE", action);
            return result;
        }
        Synthetic synthetic = new Synthetic(Long.parseUnsignedLong(digest.substring(0, 16), 16));
        String result = switch (action) {
            case "TOKEN" -> digest.repeat((value.length() + 63) / 64).substring(0, value.length());
            case "PHONE" -> digitShape(value, synthetic.digits("value", normalized.length()).replaceFirst("^0", "1"));
            case "CARD" -> {
                String pan = normalized.replaceFirst("^0+(?=[1-9])", "");
                if (pan.length() < 12 || pan.length() > 19) {
                    throw new IllegalArgumentException(
                            "Número de cartão fora da estrutura suportada. Confira se o campo veio mascarado ou truncado.");
                }
                String digits = normalized.substring(0, normalized.length() - pan.length()) + pan.substring(0, 8)
                        + synthetic.digits("card", pan.length() - 8);
                if (digits.length() > 1) {
                    int sum = 0;
                    for (int j = digits.length() - 2, position = 0; j >= 0; j--, position++) {
                        int d = digits.charAt(j) - '0';
                        if (position % 2 == 0) {
                            d *= 2;
                            if (d > 9) {
                                d -= 9;
                            }
                        }
                        sum += d;
                    }
                    digits = digits.substring(0, digits.length() - 1) + (10 - sum % 10) % 10;
                }
                yield digitShape(value, digits);
            }
            default -> digitShape(value, synthetic.digits("value", normalized.length()));
        };
        if (max > 0 && result.length() > max) {
            if (action.equals("DOCUMENT") || action.equals("DIGITS") || action.equals("PHONE")) {
                throw new IllegalArgumentException("Identificador sintetico excede campo");
            }
            result = result.substring(0, max);
            if (result.length() > max) {
                throw new IllegalArgumentException("Campo curto para substituicao segura");
            }
        }
        if (result.equals(value) && Set.of("DIGITS", "PHONE").contains(action)) {
            for (int attempt = 1; attempt <= 100 && result.equals(value); attempt++) {
                result = digitShape(value, synthetic.digits("retry:" + attempt, normalized.length()));
            }
        }
        if (result.equals(value)) {
            throw new IllegalArgumentException(
                    "Substituicao coincide com original no campo " + path + "; tente novo lote");
        }
        note(file, path, "REPLACE", action);
        return result;
    }

    private static String digitShape(String value, String digits) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        for (char c : value.toCharArray()) {
            out.append(c >= '0' && c <= '9' ? digits.charAt(i++) : Character.isLetter(c) ? 'X' : c);
        }
        return out.toString();
    }

    private String digest(String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
