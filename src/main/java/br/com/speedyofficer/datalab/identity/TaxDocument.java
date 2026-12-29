package br.com.speedyofficer.datalab.identity;

import java.util.*;

/** CPF and numeric/alphanumeric CNPJ: syntax, field padding and modulo-11 digits. */
public final class TaxDocument {

    private TaxDocument() {
    }

    public record Parsed(String kind, String value, int padding, String template) {

        public String format(String replacement) {
            String valorLogico = "0".repeat(padding) + replacement;
            StringBuilder textoMontado = new StringBuilder();
            int posicao = 0;

            for (char caractere : template.toCharArray()) {
                if (isCaractereValido(caractere)) {
                    char proximo = valorLogico.charAt(posicao++);
                    textoMontado.append(Character.isLowerCase(caractere) ? Character.toLowerCase(proximo) : proximo);
                } else {
                    textoMontado.append(caractere);
                }
            }
            if (posicao != valorLogico.length()) {
                throw new IllegalArgumentException("Formato de documento divergente");
            }

            return textoMontado.toString();
        }
    }

    static boolean isCaractereValido(char caractere) {
        return caractere >= '0' && caractere <= '9' || caractere >= 'A' && caractere <= 'Z' || caractere >= 'a'
                && caractere <= 'z';
    }

    public static Parsed parse(String field, String source) {
        if (!source.matches("[A-Za-z0-9. /\\-\\t\\r\\n]+")) {
            throw new IllegalArgumentException("Formato CPF/CNPJ nao suportado; revise o campo");
        }

        String valor = source.replaceAll("[. /\\-\\t\\r\\n]", "").toUpperCase(Locale.ROOT),
                nome = Synthetic.normalized(field).replaceFirst("\\d+$", "");
        boolean cpf = nome.contains("cpf") && !nome.contains("cnpj") && !nome.contains("cgc"),
                cnpj = nome.contains("cnpj") && !nome.contains("cpf");
        int preenchimento = 0;
        if (cpf) {
            if (valor.length() > 11 && valor.substring(0, valor.length() - 11).matches("0+")) {
                preenchimento = valor.length() - 11;
                valor = valor.substring(preenchimento);
            }
            if (!valor.matches("[0-9]{11}")) {
                throw new IllegalArgumentException("Campo CPF exige 11 digitos com padding opcional");
            }

            return new Parsed("CPF", valor, preenchimento, source);
        }
        if (cnpj) {
            if (valor.length() > 14 && valor.substring(0, valor.length() - 14).matches("0+")) {
                preenchimento = valor.length() - 14;
                valor = valor.substring(preenchimento);
            }
            if (!valor.matches("[A-Z0-9]{12}[0-9]{2}")) {
                throw new IllegalArgumentException("Campo CNPJ exige 12 caracteres e 2 digitos verificadores");
            }

            return new Parsed("CNPJ", valor, preenchimento, source);
        }
        if (valor.matches("[0-9]{11}")) {
            return new Parsed("CPF", valor, 0, source);
        }
        if (valor.length() > 14) {
            String valorCpf = valor.substring(valor.length() - 11), valorCnpj = valor.substring(valor.length() - 14);
            boolean candidatoCpf = valor.substring(0, valor.length() - 11).matches("0+") && validCpf(valorCpf);
            boolean candidatoCnpj = valor.substring(0, valor.length() - 14).matches("0+") && validCnpj(valorCnpj);
            if (candidatoCpf && candidatoCnpj) {
                throw new IllegalArgumentException(
                        "Documento ambiguo entre CPF e CNPJ com padding; configure documentTypes");
            }
            if (candidatoCpf) {
                return new Parsed("CPF", valorCpf, valor.length() - 11, source);
            }
            if (candidatoCnpj) {
                return new Parsed("CNPJ", valorCnpj, valor.length() - 14, source);
            }
        }
        if (valor.matches("[A-Z0-9]{12}[0-9]{2}")) {
            if (valor.startsWith("000") && validCpf(valor.substring(3))) {
                if (validCnpj(valor)) {
                    throw new IllegalArgumentException(
                            "Documento ambiguo entre CPF com padding e CNPJ; informe um campo com tipo explicito");
                }

                return new Parsed("CPF", valor.substring(3), 3, source);
            }

            return new Parsed("CNPJ", valor, 0, source);
        }
        throw new IllegalArgumentException(
                "Tipo CPF/CNPJ indefinido; documento nao substituido por numeros arbitrarios");
    }

    static String gerarCpf(String base) {
        if (!base.matches("[0-9]{9}")) {
            throw new IllegalArgumentException("Base CPF invalida");
        }

        String saida = base;
        for (int quantidade = 9; quantidade <= 10; quantidade++) {
            int soma = 0;
            for (int indice = 0; indice < quantidade; indice++) {
                soma += (saida.charAt(indice) - '0') * (quantidade + 1 - indice);
            }

            int resto = soma % 11;
            saida += resto < 2 ? 0 : 11 - resto;
        }

        return saida;
    }

    public static String cnpj(String base) {
        if (!base.matches("[A-Z0-9]{12}")) {
            throw new IllegalArgumentException("Base CNPJ invalida");
        }

        String saida = base;
        for (int[] pesos : new int[][] { { 5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2 },
                { 6, 5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2 } }) {
            int soma = 0;
            for (int indice = 0; indice < pesos.length; indice++) {
                soma += (saida.charAt(indice) - 48) * pesos[indice];
            }

            int resto = soma % 11;
            saida += resto < 2 ? 0 : 11 - resto;
        }

        return saida;
    }

    public static boolean validCpf(String value) {
        return value.matches("[0-9]{11}") && value.chars().distinct().count() > 1
                && gerarCpf(value.substring(0, 9)).equals(value);
    }

    public static boolean validCnpj(String value) {
        return value.matches("[A-Z0-9]{12}[0-9]{2}") && value.chars().distinct().count() > 1
                && cnpj(value.substring(0, 12)).equals(value);
    }

    public static String root(Synthetic random, String original, int attempt) {
        StringBuilder textoMontado = new StringBuilder();
        for (int indice = 0; indice < 8; indice++) {
            int numeroBloco = Integer.parseInt(random.digits("root:" + attempt + ":" + indice, 3));
            textoMontado.append(Character.isDigit(original.charAt(indice)) ? (char) ('0' + numeroBloco % 10)
                    : (char) ('A' + numeroBloco % 26));
        }

        return textoMontado.toString();
    }
}
