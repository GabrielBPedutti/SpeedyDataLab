package br.com.speedyofficer.datalab.identity;

import java.util.*;
import java.security.SecureRandom;
import org.w3c.dom.*;
import com.fasterxml.jackson.databind.JsonNode;

/** Account033 contract from main UValidaDadosBancarios.DVContaBanespa and DeparaParcelas. */
public final class BankAccounts {

    private final SecureRandom geradorAleatorio = new SecureRandom();
    private final Map<String, String> contasPorChave = new HashMap<>();
    private final Set<String> contasAlocadas = new HashSet<>();
    private final Set<String> valoresItau = new HashSet<>();
    private final Set<String> valoresBancoDoBrasil = new HashSet<>();

    static String calcularDigitoBancoDoBrasil(String corpo) {
        String digitos = String.format("%8s", corpo).replace(' ', '0');
        if (digitos.length() != 8 || !digitos.matches("[0-9]+")) {
            throw new IllegalArgumentException("Estrutura de conta001 nao suportada");
        }

        int soma = 0;
        for (int indice = 0; indice < 8; indice++) {
            soma += (digitos.charAt(indice) - '0') * (indice + 2);
        }

        int resto = soma % 11;
        return resto == 10 ? "X" : String.valueOf(resto);
    }

    static String calcularDigitoItau(String ramo, String corpo) {
        String digitos = String.format("%4s", ramo).replace(' ', '0') + String.format("%5s", corpo).replace(' ', '0');
        if (digitos.length() != 9 || !digitos.matches("[0-9]+")) {
            throw new IllegalArgumentException("Estrutura de conta341 nao suportada");
        }

        int soma = 0;
        for (int indice = 0; indice < digitos.length(); indice++) {
            int digitoPonderado = (digitos.charAt(indice) - '0') * (indice % 2 == 0 ? 2 : 1);
            soma += digitoPonderado / 10 + digitoPonderado % 10;
        }

        return String.valueOf((10 - soma % 10) % 10);
    }

    private static String calcularDigitoVerificador(String contexto, String corpo) {
        String[] partes = contexto.split(":");
        return partes[0].equals("1") ? calcularDigitoBancoDoBrasil(corpo)
                : partes[0].equals("341") ? calcularDigitoItau(partes[1], corpo) : dv033(partes[1], corpo);
    }

    public String reason(String value) {
        String normalizado = value.replaceFirst("^0+", "");
        return valoresBancoDoBrasil.contains(normalizado) ? "BANK_ACCOUNT001_DV_STATUS_PRESERVED"
                : valoresItau.contains(normalizado) ? "BANK_ACCOUNT341_DV_STATUS_PRESERVED"
                        : "BANK_ACCOUNT033_DV_STATUS_PRESERVED";
    }

    public static String dv033(String branch, String body) {
        String digitos = String.format("%4s", branch).replace(' ', '0') + String.format("%8s", body).replace(' ', '0');
        if (digitos.length() != 12 || !digitos.matches("[0-9]+")) {
            throw new IllegalArgumentException("Estrutura de conta033 nao suportada");
        }

        int soma = 0;
        String pesos = "973197131973";

        for (int indice = 0; indice < 12; indice++) {
            soma += (digitos.charAt(indice) - '0') * (pesos.charAt(indice) - '0') % 10;
        }

        return String.valueOf((10 - soma % 10) % 10);
    }

    private final Map<String, Map<String, Boolean>> restricoesDeConta = new LinkedHashMap<>();

    void registrarConta(String banco, String ramo, String corpo, String dv) {
        if (corpo == null || corpo.isBlank() || corpo.matches("0+")) {
            return;
        }
        ramo = ramo.replaceFirst("^0+(?=[0-9])", "");
        banco = banco.replaceFirst("^0+", "");
        if (!Set.of("1", "33", "341").contains(banco) || !ramo.matches(banco.equals("1") ? "[0-9]{1,5}" : "[0-9]{1,4}")
                || !corpo.matches("[0-9]+") || !dv.matches(banco.equals("1") ? "[0-9X]" : "[0-9]")) {
            throw new IllegalArgumentException("Conta exige contrato de banco, agencia e DV comprovado");
        }

        String significativo = corpo.replaceFirst("^0+", "");
        if (significativo.length() > (banco.equals("341") ? 5 : 8)) {
            throw new IllegalArgumentException("Conta excede a largura do contrato bancario");
        }

        String identidade = significativo + ":" + dv, contexto = banco + ":" + ramo;
        restricoesDeConta.computeIfAbsent(identidade, chave -> new LinkedHashMap<>())
                .put(contexto, calcularDigitoVerificador(contexto, significativo).equals(dv));
        if (banco.equals("341")) {
            valoresItau.add(significativo);
            valoresItau.add(significativo + dv);
        }
        if (banco.equals("1")) {
            valoresBancoDoBrasil.add(significativo);
            valoresBancoDoBrasil.add(significativo + dv);
        }
    }

    private void prepararContas() {
        if (!contasPorChave.isEmpty()) {
            return;
        }

        for (var grupo : restricoesDeConta.entrySet()) {
            String[] identidade = grupo.getKey().split(":");
            String significativo = identidade[0], dv = identidade[1], proximo = null;

            for (int tentativa = 0; tentativa < 100000; tentativa++) {
                StringBuilder candidato = new StringBuilder();
                candidato.append(1 + geradorAleatorio.nextInt(9));

                for (int indice = 1; indice < significativo.length(); indice++) {
                    candidato.append(geradorAleatorio.nextInt(10));
                }

                String gerado = candidato.toString();
                boolean preservaValidacao = grupo.getValue()
                        .entrySet()
                        .stream()
                        .allMatch(regra -> calcularDigitoVerificador(regra.getKey(),
                            gerado).equals(dv) == regra.getValue());
                if (!gerado.equals(significativo) && preservaValidacao && contasAlocadas.add(gerado)) {
                    proximo = gerado;
                    break;
                }
            }
            if (proximo == null) {
                throw new IllegalArgumentException(
                        "Nao foi possivel preservar os vinculos/validacoes da conta bancaria");
            }
            registrarConta(significativo, proximo);
            registrarConta(significativo + dv, proximo + dv);
        }
    }

    private void registrarConta(String anterior, String proximo) {
        String contaJaRegistrada = contasPorChave.putIfAbsent(anterior, proximo);
        if (contaJaRegistrada != null && !contaJaRegistrada.equals(proximo)) {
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
        prepararContas();
        String significativo = value.replaceFirst("^0+", "");
        String proximo = contasPorChave.get(significativo);
        if (proximo == null) {
            throw new IllegalArgumentException("Conta sem banco/agencia/DV reconhecidos no lote");
        }

        return "0".repeat(value.length() - significativo.length()) + proximo;
    }

    public void collect(JsonNode root) {
        if (root.has("NumeroContaCorrenteCliente05")) {
            String combinado = root.path("NumeroContaCorrenteCliente05").asText("");
            if (!combinado.isBlank() && !combinado.matches("0+")) {
                if (combinado.length() < 2) {
                    throw new IllegalArgumentException("Conta combinada sem DV");
                }
                registrarConta(root.path("NumeroBancoContaCorrenteCliente05").asText(),
                        root.path("NumeroAgenciaContaCorrenteCliente05").asText(),
                        combinado.substring(0, combinado.length() - 1), combinado.substring(combinado.length() - 1));
            }
        }
    }

    /** SA DOC CT binds combined account/DV from535, falling back to279 (renewal); other movements invert preference. */
    public void collectCtAccounts(String text) {
        for (String linha : text.lines().toList()) {
            if (linha.startsWith("CT")) {
                if (linha.length() < 549) {
                    throw new IllegalArgumentException("CT incompleto para contexto bancario");
                }

                String banco = linha.substring(270, 273).strip(), ramo = linha.substring(273, 278).strip();
                if (ramo.matches("0[0-9]{4}")) {
                    ramo = ramo.substring(1);
                }

                for (String conta : List.of(linha.substring(278, 285).strip(), linha.substring(534, 549).strip())) {
                    if (conta.isBlank() || conta.matches("0+")) {
                        continue;
                    }
                    if (!conta.matches("[0-9]{2,15}")) {
                        throw new IllegalArgumentException("Conta combinada CT sem DV comprovado");
                    }
                    registrarConta(banco, ramo, conta.substring(0, conta.length() - 1),
                            conta.substring(conta.length() - 1));
                }
            }
        }
    }

    public void collect(Document document) {
        for (String secao : List.of("FINANCEIROPROP", "CONTACORRENTE", "Parcelas")) {
            NodeList grupos = document.getElementsByTagNameNS("*", secao);
            for (int indice = 0; indice < grupos.getLength(); indice++) {
                Map<String, String> campos = new HashMap<>();
                for (Node noFilho = grupos.item(indice).getFirstChild(); noFilho != null; noFilho
                        = noFilho.getNextSibling()) {
                    if (noFilho instanceof Element elemento) {
                        campos.put(elemento.getLocalName() == null ? elemento.getTagName() : elemento.getLocalName(),
                                elemento.getTextContent());
                    }
                }

                String banco = campos.getOrDefault(secao.equals("FINANCEIROPROP") ? "PROPOSTA_BANCOPARADEBITO"
                        : secao.equals("CONTACORRENTE") ? "Banco" : "CodBanco", "");
                String ramo = campos.getOrDefault(secao.equals("FINANCEIROPROP") ? "PROPOSTA_AGENCIAPARADEBITO"
                        : secao.equals("CONTACORRENTE") ? "Agencia" : "NumAgencia", "");
                String corpo = campos.getOrDefault(secao.equals("FINANCEIROPROP") ? "PROPOSTA_CONTAPARADEBITO"
                        : secao.equals("CONTACORRENTE") ? "Conta" : "NumConta", "");
                String dv = campos.getOrDefault(secao.equals("FINANCEIROPROP") ? "PROPOSTA_CONTAPARADEBITO_DIGITO"
                        : secao.equals("CONTACORRENTE") ? "Digito_Conta" : "DigConta", "");
                registrarConta(banco, ramo, corpo, dv);
            }
        }
    }
}
