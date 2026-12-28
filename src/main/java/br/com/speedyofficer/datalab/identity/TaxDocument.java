package br.com.speedyofficer.datalab.identity;

import java.util.*;

/** CPF and numeric/alphanumeric CNPJ: syntax, field padding and modulo-11 digits. */
public final class TaxDocument {

    private TaxDocument() {
    }

    public record Parsed(String kind, String value, int padding, String template) {

        public String format(String replacement) {
            String logical = "0".repeat(padding) + replacement;
            StringBuilder out = new StringBuilder();
            int pos = 0;
            for (char c : template.toCharArray()) {
                if (isCharacter(c)) {
                    char next = logical.charAt(pos++);
                    out.append(Character.isLowerCase(c) ? Character.toLowerCase(next) : next);
                } else {
                    out.append(c);
                }
            }
            if (pos != logical.length()) {
                throw new IllegalArgumentException("Formato de documento divergente");
            }
            return out.toString();
        }
    }

    static boolean isCharacter(char c) {
        return c >= '0' && c <= '9' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z';
    }

    public static Parsed parse(String field, String source) {
        if (!source.matches("[A-Za-z0-9. /\\-\\t\\r\\n]+")) {
            throw new IllegalArgumentException("Formato CPF/CNPJ nao suportado; revise o campo");
        }
        String value = source.replaceAll("[. /\\-\\t\\r\\n]", "").toUpperCase(Locale.ROOT),
                name = Synthetic.normalized(field).replaceFirst("\\d+$", "");
        boolean cpf = name.contains("cpf") && !name.contains("cnpj") && !name.contains("cgc"),
                cnpj = name.contains("cnpj") && !name.contains("cpf");
        int padding = 0;
        if (cpf) {
            if (value.length() > 11 && value.substring(0, value.length() - 11).matches("0+")) {
                padding = value.length() - 11;
                value = value.substring(padding);
            }
            if (!value.matches("[0-9]{11}")) {
                throw new IllegalArgumentException("Campo CPF exige 11 digitos com padding opcional");
            }
            return new Parsed("CPF", value, padding, source);
        }
        if (cnpj) {
            if (value.length() > 14 && value.substring(0, value.length() - 14).matches("0+")) {
                padding = value.length() - 14;
                value = value.substring(padding);
            }
            if (!value.matches("[A-Z0-9]{12}[0-9]{2}")) {
                throw new IllegalArgumentException("Campo CNPJ exige 12 caracteres e 2 digitos verificadores");
            }
            return new Parsed("CNPJ", value, padding, source);
        }
        if (value.matches("[0-9]{11}")) {
            return new Parsed("CPF", value, 0, source);
        }
        if (value.length() > 14) {
            String cpfValue = value.substring(value.length() - 11), cnpjValue = value.substring(value.length() - 14);
            boolean cpfCandidate = value.substring(0, value.length() - 11).matches("0+") && validCpf(cpfValue);
            boolean cnpjCandidate = value.substring(0, value.length() - 14).matches("0+") && validCnpj(cnpjValue);
            if (cpfCandidate && cnpjCandidate) {
                throw new IllegalArgumentException(
                        "Documento ambiguo entre CPF e CNPJ com padding; configure documentTypes");
            }
            if (cpfCandidate) {
                return new Parsed("CPF", cpfValue, value.length() - 11, source);
            }
            if (cnpjCandidate) {
                return new Parsed("CNPJ", cnpjValue, value.length() - 14, source);
            }
        }
        if (value.matches("[A-Z0-9]{12}[0-9]{2}")) {
            if (value.startsWith("000") && validCpf(value.substring(3))) {
                if (validCnpj(value)) {
                    throw new IllegalArgumentException(
                            "Documento ambiguo entre CPF com padding e CNPJ; informe um campo com tipo explicito");
                }
                return new Parsed("CPF", value.substring(3), 3, source);
            }
            return new Parsed("CNPJ", value, 0, source);
        }
        throw new IllegalArgumentException(
                "Tipo CPF/CNPJ indefinido; documento nao substituido por numeros arbitrarios");
    }

    static String cpf(String base) {
        if (!base.matches("[0-9]{9}")) {
            throw new IllegalArgumentException("Base CPF invalida");
        }
        String out = base;
        for (int count = 9; count <= 10; count++) {
            int sum = 0;
            for (int i = 0; i < count; i++) {
                sum += (out.charAt(i) - '0') * (count + 1 - i);
            }
            int rem = sum % 11;
            out += rem < 2 ? 0 : 11 - rem;
        }
        return out;
    }

    public static String cnpj(String base) {
        if (!base.matches("[A-Z0-9]{12}")) {
            throw new IllegalArgumentException("Base CNPJ invalida");
        }
        String out = base;
        for (int[] weights : new int[][] { { 5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2 },
                { 6, 5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2 } }) {
            int sum = 0;
            for (int i = 0; i < weights.length; i++) {
                sum += (out.charAt(i) - 48) * weights[i];
            }
            int rem = sum % 11;
            out += rem < 2 ? 0 : 11 - rem;
        }
        return out;
    }

    public static boolean validCpf(String value) {
        return value.matches("[0-9]{11}") && value.chars().distinct().count() > 1
                && cpf(value.substring(0, 9)).equals(value);
    }

    public static boolean validCnpj(String value) {
        return value.matches("[A-Z0-9]{12}[0-9]{2}") && value.chars().distinct().count() > 1
                && cnpj(value.substring(0, 12)).equals(value);
    }

    public static String root(Synthetic random, String original, int attempt) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            int n = Integer.parseInt(random.digits("root:" + attempt + ":" + i, 3));
            out.append(Character.isDigit(original.charAt(i)) ? (char) ('0' + n % 10) : (char) ('A' + n % 26));
        }
        return out.toString();
    }
}
