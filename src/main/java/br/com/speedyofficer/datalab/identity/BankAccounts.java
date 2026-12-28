package br.com.speedyofficer.datalab.identity;

import java.util.*;
import java.security.SecureRandom;
import org.w3c.dom.*;
import com.fasterxml.jackson.databind.JsonNode;

/** Account033 contract from main UValidaDadosBancarios.DVContaBanespa and DeparaParcelas. */
public final class BankAccounts {

    private final SecureRandom random = new SecureRandom();
    private final Map<String, String> accounts = new HashMap<>();
    private final Set<String> allocated = new HashSet<>();
    private final Set<String> itauValues = new HashSet<>();
    private final Set<String> brasilValues = new HashSet<>();

    static String dv001(String body) {
        String digits = String.format("%8s", body).replace(' ', '0');
        if (digits.length() != 8 || !digits.matches("[0-9]+")) {
            throw new IllegalArgumentException("Estrutura de conta001 nao suportada");
        }
        int sum = 0;
        for (int i = 0; i < 8; i++) {
            sum += (digits.charAt(i) - '0') * (i + 2);
        }
        int remainder = sum % 11;
        return remainder == 10 ? "X" : String.valueOf(remainder);
    }

    static String dv341(String branch, String body) {
        String digits = String.format("%4s", branch).replace(' ', '0') + String.format("%5s", body).replace(' ', '0');
        if (digits.length() != 9 || !digits.matches("[0-9]+")) {
            throw new IllegalArgumentException("Estrutura de conta341 nao suportada");
        }
        int sum = 0;
        for (int i = 0; i < digits.length(); i++) {
            int n = (digits.charAt(i) - '0') * (i % 2 == 0 ? 2 : 1);
            sum += n / 10 + n % 10;
        }
        return String.valueOf((10 - sum % 10) % 10);
    }

    private static String dv(String context, String body) {
        String[] parts = context.split(":");
        return parts[0].equals("1") ? dv001(body)
                : parts[0].equals("341") ? dv341(parts[1], body) : dv033(parts[1], body);
    }

    public String reason(String value) {
        String normalized = value.replaceFirst("^0+", "");
        return brasilValues.contains(normalized) ? "BANK_ACCOUNT001_DV_STATUS_PRESERVED"
                : itauValues.contains(normalized) ? "BANK_ACCOUNT341_DV_STATUS_PRESERVED"
                        : "BANK_ACCOUNT033_DV_STATUS_PRESERVED";
    }

    public static String dv033(String branch, String body) {
        String digits = String.format("%4s", branch).replace(' ', '0') + String.format("%8s", body).replace(' ', '0');
        if (digits.length() != 12 || !digits.matches("[0-9]+")) {
            throw new IllegalArgumentException("Estrutura de conta033 nao suportada");
        }
        int sum = 0;
        String weights = "973197131973";
        for (int i = 0; i < 12; i++) {
            sum += (digits.charAt(i) - '0') * (weights.charAt(i) - '0') % 10;
        }
        return String.valueOf((10 - sum % 10) % 10);
    }

    private final Map<String, Map<String, Boolean>> constraints = new LinkedHashMap<>();

    void register(String bank, String branch, String body, String dv) {
        if (body == null || body.isBlank() || body.matches("0+")) {
            return;
        }
        branch = branch.replaceFirst("^0+(?=[0-9])", "");
        bank = bank.replaceFirst("^0+", "");
        if (!Set.of("1", "33", "341").contains(bank) || !branch.matches(bank.equals("1") ? "[0-9]{1,5}" : "[0-9]{1,4}")
                || !body.matches("[0-9]+") || !dv.matches(bank.equals("1") ? "[0-9X]" : "[0-9]")) {
            throw new IllegalArgumentException("Conta exige contrato de banco, agencia e DV comprovado");
        }
        String significant = body.replaceFirst("^0+", "");
        if (significant.length() > (bank.equals("341") ? 5 : 8)) {
            throw new IllegalArgumentException("Conta excede a largura do contrato bancario");
        }
        String identity = significant + ":" + dv, context = bank + ":" + branch;
        constraints.computeIfAbsent(identity, k -> new LinkedHashMap<>())
                .put(context, dv(context, significant).equals(dv));
        if (bank.equals("341")) {
            itauValues.add(significant);
            itauValues.add(significant + dv);
        }
        if (bank.equals("1")) {
            brasilValues.add(significant);
            brasilValues.add(significant + dv);
        }
    }

    private void prepare() {
        if (!accounts.isEmpty()) {
            return;
        }
        for (var group : constraints.entrySet()) {
            String[] identity = group.getKey().split(":");
            String significant = identity[0], dv = identity[1], next = null;
            for (int attempt = 0; attempt < 100000; attempt++) {
                StringBuilder candidate = new StringBuilder();
                candidate.append(1 + random.nextInt(9));
                for (int i = 1; i < significant.length(); i++) {
                    candidate.append(random.nextInt(10));
                }
                String generated = candidate.toString();
                boolean valid = group.getValue()
                        .entrySet()
                        .stream()
                        .allMatch(rule -> dv(rule.getKey(), generated).equals(dv) == rule.getValue());
                if (!generated.equals(significant) && valid && allocated.add(generated)) {
                    next = generated;
                    break;
                }
            }
            if (next == null) {
                throw new IllegalArgumentException(
                        "Nao foi possivel preservar os vinculos/validacoes da conta bancaria");
            }
            put(significant, next);
            put(significant + dv, next + dv);
        }
    }

    private void put(String old, String next) {
        String previous = accounts.putIfAbsent(old, next);
        if (previous != null && !previous.equals(next)) {
            throw new IllegalArgumentException("Conta com contexto ambiguo no lote");
        }
    }

    public String replace(String value) {
        if (value.isBlank() || value.matches("0+")) {
            return value;
        }
        if (!value.matches("[0-9]+")) {
            throw new IllegalArgumentException("Conta fora da estrutura comprovada");
        }
        prepare();
        String significant = value.replaceFirst("^0+", "");
        String next = accounts.get(significant);
        if (next == null) {
            throw new IllegalArgumentException("Conta sem banco/agencia/DV reconhecidos no lote");
        }
        return "0".repeat(value.length() - significant.length()) + next;
    }

    public void collect(JsonNode root) {
        if (root.has("NumeroContaCorrenteCliente05")) {
            String combined = root.path("NumeroContaCorrenteCliente05").asText("");
            if (!combined.isBlank() && !combined.matches("0+")) {
                if (combined.length() < 2) {
                    throw new IllegalArgumentException("Conta combinada sem DV");
                }
                register(root.path("NumeroBancoContaCorrenteCliente05").asText(),
                        root.path("NumeroAgenciaContaCorrenteCliente05").asText(),
                        combined.substring(0, combined.length() - 1), combined.substring(combined.length() - 1));
            }
        }
    }

    /** SA DOC CT binds combined account/DV from535, falling back to279 (renewal); other movements invert preference. */
    public void collectCtAccounts(String text) {
        for (String line : text.lines().toList()) {
            if (line.startsWith("CT")) {
                if (line.length() < 549) {
                    throw new IllegalArgumentException("CT incompleto para contexto bancario");
                }
                String bank = line.substring(270, 273).strip(), branch = line.substring(273, 278).strip();
                if (branch.matches("0[0-9]{4}")) {
                    branch = branch.substring(1);
                }
                for (String account : List.of(line.substring(278, 285).strip(), line.substring(534, 549).strip())) {
                    if (account.isBlank() || account.matches("0+")) {
                        continue;
                    }
                    if (!account.matches("[0-9]{2,15}")) {
                        throw new IllegalArgumentException("Conta combinada CT sem DV comprovado");
                    }
                    register(bank, branch, account.substring(0, account.length() - 1),
                            account.substring(account.length() - 1));
                }
            }
        }
    }

    public void collect(Document document) {
        for (String section : List.of("FINANCEIROPROP", "CONTACORRENTE", "Parcelas")) {
            NodeList groups = document.getElementsByTagNameNS("*", section);
            for (int i = 0; i < groups.getLength(); i++) {
                Map<String, String> fields = new HashMap<>();
                for (Node n = groups.item(i).getFirstChild(); n != null; n = n.getNextSibling()) {
                    if (n instanceof Element e) {
                        fields.put(e.getLocalName() == null ? e.getTagName() : e.getLocalName(), e.getTextContent());
                    }
                }
                String bank = fields.getOrDefault(section.equals("FINANCEIROPROP") ? "PROPOSTA_BANCOPARADEBITO"
                        : section.equals("CONTACORRENTE") ? "Banco" : "CodBanco", "");
                String branch = fields.getOrDefault(section.equals("FINANCEIROPROP") ? "PROPOSTA_AGENCIAPARADEBITO"
                        : section.equals("CONTACORRENTE") ? "Agencia" : "NumAgencia", "");
                String body = fields.getOrDefault(section.equals("FINANCEIROPROP") ? "PROPOSTA_CONTAPARADEBITO"
                        : section.equals("CONTACORRENTE") ? "Conta" : "NumConta", "");
                String dv = fields.getOrDefault(section.equals("FINANCEIROPROP") ? "PROPOSTA_CONTAPARADEBITO_DIGITO"
                        : section.equals("CONTACORRENTE") ? "Digito_Conta" : "DigConta", "");
                register(bank, branch, body, dv);
            }
        }
    }
}
