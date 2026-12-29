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

import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.normalizarNome;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.obterPolitica;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.isDadoSensivelPreservado;

/** Per-request state. Never share mappings, keys or pending patches between batches. */
final class SanitizationContext {

    @FunctionalInterface
    interface ChangeSink {

        void add(int arquivo, String campo, String acao, String motivo);
    }

    interface Messages {

        String observation(String texto, SanitizationContext contexto, int arquivo, String caminho);

        String partnerMessage(String texto, SanitizationContext contexto, int arquivo, String caminho);
    }

    List<LiteralPatcher.Patch> edicoesDoLote = new ArrayList<>();

    String layoutDaObservacao;
    String contratoAtual;
    String projetoAtual;
    final SensitiveRules regrasSensiveis;
    final Set<String> valoresDeLogAprovados = new HashSet<>();
    final Set<String> caminhosPreservados = new HashSet<>();
    final Map<String, Set<String>> tiposDePessoa = new HashMap<>();
    private final Map<String, String> veiculosPorChave = new HashMap<>();
    private final Set<String> veiculosAlocados = new HashSet<>();
    int profundidadeDaObservacao;
    private final byte[] chaveDoLote = new byte[32];
    private final Set<String> camposPreservados = new HashSet<>();
    private final ChangeSink registroDeAlteracoes;
    private final Messages tratamentoDeMensagens;
    private final Map<String, String> tiposPorDocumento = new HashMap<>();

    final BankAccounts contasBancarias = new BankAccounts();
    final Set<String> camposXmlDesconhecidos = new LinkedHashSet<>();
    final List<String> errosDeDocumento = new ArrayList<>();
    private final Map<String, String> documentosPorChave = new HashMap<>(), raizesDeCnpj = new HashMap<>();
    final Map<String, String> tiposDeDocumento;
    private final Set<String> documentosAlocados = new HashSet<>(), raizesAlocadas = new HashSet<>();

    SanitizationContext(List<String> campos, Map<String, String> tipos, SensitiveRules regras, Messages mensagens,
            ChangeSink alteracoes) {
        this.tratamentoDeMensagens = mensagens;
        this.registroDeAlteracoes = alteracoes;
        this.regrasSensiveis = regras;
        tiposDeDocumento = tipos;
        new SecureRandom().nextBytes(chaveDoLote);
        if (campos != null) {
            campos.forEach(nomeCampo -> camposPreservados.add(normalizarNome(nomeCampo)));
        }
    }

    String finalizarJson(String texto, JsonNode resolvido) throws Exception {
        edicoesDoLote = LiteralPatcher.jsonPatches(texto, resolvido);
        return LiteralPatcher.apply(texto, edicoesDoLote);
    }

    String finalizarXml(String texto, Document resolvido) throws Exception {
        edicoesDoLote = LiteralPatcher.xmlPatches(texto, resolvido);
        return LiteralPatcher.apply(texto, edicoesDoLote);
    }

    void registrarTipoDeDocumento(int arquivo, String caminho, String tipo) {
        if (tipo != null) {
            tiposPorDocumento.put(arquivo + ":" + caminho, tipo);
        }
    }

    void registrarAlteracao(int arquivo, String campo, String acao, String motivo) {
        registroDeAlteracoes.add(arquivo + 1, campo, acao, motivo);
    }

    void exigirRegraSensivel(String nome, String caminho) {
        if (camposPreservados.contains(normalizarNome(nome))
                || caminhosPreservados.contains(contratoAtual + ":" + caminho.replaceAll("\\[[0-9]+\\]", "[]"))) {
            throw new IllegalArgumentException("Preservacao conflita com regra de campo sensivel");
        }
    }

    String aplicarRegra(String nome, String valor, int maximo, int arquivo, String caminho, String base, String configurado) {
        if (configurado == null) {
            return substituirComAcao(nome, valor, maximo, arquivo, caminho, base);
        }
        exigirRegraSensivel(nome, caminho);
        if (configurado.equals("REVIEW") && !valor.isBlank()) {
            throw new IllegalArgumentException("Regra de campo sensivel exige revisao antes de exportar");
        }
        if ((configurado.equals("DIGITS") || configurado.equals("PHONE")) && !valor.isBlank()
                && !valor.matches("[0-9 +()./\\-]+")) {
            throw new IllegalArgumentException("Campo sensivel incompativel com tratamento numerico");
        }

        String resultado = substituirComAcao(nome, valor, maximo, arquivo, caminho, configurado);
        if (resultado.equals(valor) && !valor.isBlank() && !valor.matches("[0 ./\\-]+")) {
            throw new IllegalArgumentException("Campo sensivel sem substituicao segura");
        }

        return resultado;
    }

    String substituirValor(String nome, String valor, int maximo, int arquivo, String caminho) {
        return substituirComAcao(nome, valor, maximo, arquivo, caminho, obterPolitica(nome));
    }

    String substituirComAcao(String nome, String valor, int maximo, int arquivo, String caminho, String acao) {
        if (caminhosPreservados.contains(contratoAtual + ":" + caminho.replaceAll("\\[[0-9]+\\]", "[]"))) {
            registrarAlteracao(arquivo, caminho, "PRESERVE", "OPERATOR_PATH_OVERRIDE");
            return valor;
        }
        if (camposPreservados.contains(normalizarNome(nome))) {
            registrarAlteracao(arquivo, caminho, "PRESERVE", "OPERATOR_OVERRIDE");
            return valor;
        }

        if (acao.equals("OBSERVATION")) {
            String resultado = tratamentoDeMensagens.observation(valor, this, arquivo, caminho);
            if (maximo > 0 && resultado.length() > maximo) {
                throw new IllegalArgumentException("Substituicao da observacao excede campo; revise antes de exportar");
            }

            return resultado;
        }

        if (acao.equals("BANK_ACCOUNT")) {
            if (valor.isBlank() || valor.matches("0+")) {
                registrarAlteracao(arquivo, caminho, "PRESERVE", "EMPTY_BANK_ACCOUNT");
                return valor;
            }

            String substituicao = contasBancarias.replace(valor);
            registrarAlteracao(arquivo, caminho, "REPLACE", contasBancarias.reason(valor));
            return substituicao;
        }
        if (acao.startsWith("ACHDI_")) {
            if (!AchdiPolicies.isValorAceito(acao, valor)) {
                throw new IllegalArgumentException("O texto do campo " + caminho
                        + " não segue um padrão reconhecido da HDI. Revise a regra desse campo antes de exportar.");
            }
            registrarAlteracao(arquivo, caminho, "PRESERVE", "CLASSIFIED_" + acao);
            return valor;
        }
        if (acao.equals("BUSINESS_LOG")) {
            if (valoresDeLogAprovados.contains(valor)) {
                registrarAlteracao(arquivo, caminho, "PRESERVE", "CLASSIFIED_LOG_FRAGMENT");
                return valor;
            }
            if (valor.isBlank() || valor.matches("[0-9]{1,5};{5}[0-9]{1,3}:[0-9.,+-]+:[0-9.,+-]+")) {
                registrarAlteracao(arquivo, caminho, "PRESERVE", "STRUCTURED_PAYMENT_LOG");
                return valor;
            }
            throw new IllegalArgumentException(
                    "Registro90/log de negocio sem gramatica comprovada; revise ou exclua a entrada");
        }
        if (acao.equals("PARTNER_MESSAGE")) {
            return tratamentoDeMensagens.partnerMessage(valor, this, arquivo, caminho);
        }
        if (acao.equals("REVIEW")) {
            if ("SA-HDI-PropostaRequest".equals(contratoAtual) && caminho.equals("Documento.NomeArquivo")
                    && valor.equals("Cotação On-Line")) {
                registrarAlteracao(arquivo, caminho, "PRESERVE", "SYSTEM_ONLINE_ORIGIN_LABEL");
                return valor;
            }
            if (valor.isBlank() || valor.replaceAll("[\\s.\\-/]", "").matches("0+")) {
                return valor;
            }
            throw new IllegalArgumentException("Campo exige revisao contextual antes de sanitizar: " + caminho);
        }
        if (acao.equals("CLEAR")) {
            registrarAlteracao(arquivo, caminho, "REPLACE", "FREE_TEXT_OR_CREDENTIAL_CLEARED");
            return "";
        }
        if (normalizarNome(nome).equals("filler")) {
            if (!valor.matches("[\\s\\x00\\x30]*")) {
                registrarAlteracao(arquivo, caminho, "PRESERVE", "NONEMPTY_FILLER_PRESERVED");
            }

            return valor;
        }

        if (acao.equals("PRESERVE")) {
            if (isDadoSensivelPreservado(nome)) {
                registrarAlteracao(arquivo, caminho, acao, "BUSINESS_FIELD_REQUIRES_REVIEW");
            }

            return valor;
        }
        if (acao.equals("NAME") && Set.of("N\u00e3o informado", "Nao informado").contains(valor)) {
            registrarAlteracao(arquivo, caminho, "PRESERVE", "SYSTEM_NO_PERSON_PLACEHOLDER");
            return valor;
        }
        if (valor.isBlank()) {
            registrarAlteracao(arquivo, caminho, "PRESERVE", "EMPTY");
            return valor;
        }
        if (valor.replaceAll("[\\s.\\-/]", "").matches("0+")) {
            registrarAlteracao(arquivo, caminho, "PRESERVE", "EMPTY_PLACEHOLDER");
            return valor;
        }
        if (acao.equals("CARD") && valor.matches("[Xx*\\s.\\-]+")) {
            registrarAlteracao(arquivo, caminho, "PRESERVE", "FULLY_MASKED_CARD");
            return valor;
        }
        if (Set.of("PLATE", "VIN").contains(acao)) {
            String valorVeiculo = valor.strip();
            String normalizado = (acao.equals("PLATE") ? valorVeiculo.replace("-", "") : valorVeiculo)
                    .toUpperCase(Locale.ROOT);
            if (acao.equals("PLATE") && Set.of("S/PLACA", "SEMPLACA", "SEM PLACA").contains(normalizado)) {
                registrarAlteracao(arquivo, caminho, "PRESERVE", "UNPLATED_VEHICLE");
                return valor;
            }

            String identificadorChave = acao + ":" + normalizado, substituicao = veiculosPorChave.get(identificadorChave);
            if (substituicao == null) {
                Synthetic aleatorio = new Synthetic(Long.parseUnsignedLong(calcularResumo(identificadorChave).substring(0, 16), 16));
                for (int tentativa = 0; tentativa < 1000; tentativa++) {
                    String candidato;
                    try {
                        candidato = acao.equals("PLATE") ? VehicleIdentifiers.plate(normalizado, aleatorio, tentativa)
                                : VehicleIdentifiers.vin(normalizado, aleatorio, tentativa);
                    } catch (IllegalArgumentException excecao) {
                        throw new IllegalArgumentException(excecao.getMessage() + " Campo: " + caminho);
                    }
                    if (!candidato.equals(normalizado) && veiculosAlocados.add(acao + ":" + candidato)) {
                        substituicao = candidato;
                        veiculosPorChave.put(identificadorChave, candidato);
                        break;
                    }
                }
                if (substituicao == null) {
                    throw new IllegalArgumentException("Nao foi possivel gerar identificador de veiculo unico");
                }
            }
            if (acao.equals("PLATE")) {
                substituicao = VehicleIdentifiers.formatPlate(valorVeiculo, substituicao);
            } else {
                substituicao = valorVeiculo.substring(0, 11) + substituicao.substring(11);
            }

            int inicioVeiculo = valor.indexOf(valorVeiculo);
            substituicao = valor.substring(0, inicioVeiculo) + substituicao
                    + valor.substring(inicioVeiculo + valorVeiculo.length());
            if (maximo > 0 && substituicao.length() > maximo) {
                throw new IllegalArgumentException("Identificador de veiculo excede campo");
            }
            registrarAlteracao(arquivo, caminho, "REPLACE", acao);
            return substituicao;
        }
        if (acao.equals("DOCUMENT")) {
            String inferido = tiposPorDocumento.get(arquivo + ":" + caminho), personalizado =
                    tiposDeDocumento.get(normalizarNome(nome));
            if (inferido != null && personalizado != null && !inferido.equals(personalizado)) {
                throw new IllegalArgumentException("Tipo de documento contradiz PF/PJ original: " + caminho);
            }
            TaxDocument.Parsed interpretado;
            try {
                interpretado = TaxDocument.parse(tiposDeDocumento.getOrDefault(normalizarNome(nome),
                        tiposPorDocumento.getOrDefault(arquivo + ":" + caminho, nome)), valor);
            } catch (IllegalArgumentException excecao) {
                if (errosDeDocumento.size() < 100) {
                    errosDeDocumento.add("arquivo " + (arquivo + 1) + " · " + caminho + " · "
                            + valor.replaceAll("[^A-Za-z0-9]", "").length() + " caracteres · " + excecao.getMessage());
                }

                return valor;
            }

            String identificadorChave = interpretado.kind() + ":" + interpretado.value();
            String substituicao = documentosPorChave.get(identificadorChave);
            if (substituicao == null) {
                Synthetic aleatorio = new Synthetic(Long.parseUnsignedLong(calcularResumo(identificadorChave).substring(0, 16), 16));
                if (interpretado.kind().equals("CPF")) {
                    for (int tentativa = 0; tentativa < 1000; tentativa++) {
                        String candidato = aleatorio.cpf("person:" + tentativa);
                        if (TaxDocument.validCpf(candidato) && !candidato.equals(interpretado.value())
                                && documentosAlocados.add("CPF:" + candidato)) {
                            substituicao = candidato;
                            break;
                        }
                    }
                } else {
                    String raiz = interpretado.value().substring(0, 8), novaRaiz = raizesDeCnpj.get(raiz);
                    if (novaRaiz == null) {
                        Synthetic aleatorioRaiz = new Synthetic(
                                Long.parseUnsignedLong(calcularResumo("CNPJ_ROOT:" + raiz).substring(0, 16), 16));
                        for (int tentativa = 0; tentativa < 1000; tentativa++) {
                            String candidato = TaxDocument.root(aleatorioRaiz, raiz, tentativa);
                            if (!candidato.equals(raiz) && raizesAlocadas.add(candidato)) {
                                novaRaiz = candidato;
                                raizesDeCnpj.put(raiz, novaRaiz);
                                break;
                            }
                        }
                    }
                    if (novaRaiz != null) {
                        substituicao = TaxDocument.cnpj(novaRaiz + interpretado.value().substring(8, 12));
                    }
                }
                if (substituicao == null) {
                    throw new IllegalArgumentException("Nao foi possivel produzir documento unico valido");
                }
                documentosPorChave.put(identificadorChave, substituicao);
            }
            if (!(interpretado.kind().equals("CPF") ? TaxDocument.validCpf(substituicao)
                    : TaxDocument.validCnpj(substituicao))) {
                throw new IllegalStateException("Documento sintetico invalido");
            }

            String formatado = interpretado.format(substituicao);
            if (maximo > 0 && formatado.length() > maximo) {
                throw new IllegalArgumentException("Documento sintetico excede campo");
            }
            registrarAlteracao(arquivo, caminho, "REPLACE", acao);
            return formatado;
        }

        String normalizado = acao.equals("DOCUMENT") || acao.equals("PHONE") || acao.equals("DIGITS")
                || acao.equals("CARD") ? valor.replaceAll("\\D", "") : valor.strip().toLowerCase(Locale.ROOT);
        String resumo;

        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(chaveDoLote, "HmacSHA256"));
            resumo = HexFormat.of()
                    .formatHex(mac.doFinal((acao + ":" + normalizado).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception excecao) {
            throw new IllegalStateException(excecao);
        }
        if (Set.of("NAME", "EMAIL", "ADDRESS").contains(acao)) {
            if (acao.equals("ADDRESS") && valor.chars().noneMatch(Character::isLetterOrDigit)) {
                registrarAlteracao(arquivo, caminho, "PRESERVE", "EMPTY_ADDRESS_MARKER");
                return valor;
            }

            String identidade = normalizado;
            if (acao.equals("EMAIL") && normalizado.indexOf('@') > 0) {
                identidade = normalizado.substring(0, normalizado.indexOf('@'));
            }

            String token = acao.equals("ADDRESS") ? resumo : calcularResumo("identity:"
                    + Synthetic.normalized(identidade));
            String resultado = FictionalText.substituirValor(acao, nome, valor, maximo,
                    Long.parseUnsignedLong(token.substring(0, 16), 16),
                    Long.parseUnsignedLong(resumo.substring(0, 16), 16));
            registrarAlteracao(arquivo, caminho, "REPLACE", acao);
            return resultado;
        }

        Synthetic sintetico = new Synthetic(Long.parseUnsignedLong(resumo.substring(0, 16), 16));
        String resultado = switch (acao) {
            case "TOKEN" -> resumo.repeat((valor.length() + 63) / 64).substring(0, valor.length());
            case "PHONE" -> aplicarFormatoDeDigitos(valor, sintetico.digits("value",
                    normalizado.length()).replaceFirst("^0", "1"));
            case "CARD" -> {
                String pan = normalizado.replaceFirst("^0+(?=[1-9])", "");
                if (pan.length() < 12 || pan.length() > 19) {
                    throw new IllegalArgumentException(
                            "Número de cartão fora da estrutura suportada. Confira se o campo veio mascarado ou truncado.");
                }

                String digitos = normalizado.substring(0, normalizado.length() - pan.length()) + pan.substring(0, 8)
                        + sintetico.digits("card", pan.length() - 8);
                if (digitos.length() > 1) {
                    int soma = 0;
                    for (int indiceDigito = digitos.length() - 2, posicao
                            = 0; indiceDigito >= 0; indiceDigito--, posicao++) {
                        int digito = digitos.charAt(indiceDigito) - '0';
                        if (posicao % 2 == 0) {
                            digito *= 2;
                            if (digito > 9) {
                                digito -= 9;
                            }
                        }
                        soma += digito;
                    }
                    digitos = digitos.substring(0, digitos.length() - 1) + (10 - soma % 10) % 10;
                }
                yield aplicarFormatoDeDigitos(valor, digitos);
            }
            default -> aplicarFormatoDeDigitos(valor, sintetico.digits("value", normalizado.length()));
        };
        if (maximo > 0 && resultado.length() > maximo) {
            if (acao.equals("DOCUMENT") || acao.equals("DIGITS") || acao.equals("PHONE")) {
                throw new IllegalArgumentException("Identificador sintetico excede campo");
            }
            resultado = resultado.substring(0, maximo);
            if (resultado.length() > maximo) {
                throw new IllegalArgumentException("Campo curto para substituicao segura");
            }
        }
        if (resultado.equals(valor) && Set.of("DIGITS", "PHONE").contains(acao)) {
            for (int tentativa = 1; tentativa <= 100 && resultado.equals(valor); tentativa++) {
                resultado = aplicarFormatoDeDigitos(valor, sintetico.digits("retry:" + tentativa, normalizado.length()));
            }
        }
        if (resultado.equals(valor)) {
            throw new IllegalArgumentException(
                    "Substituicao coincide com original no campo " + caminho + "; tente novo lote");
        }
        registrarAlteracao(arquivo, caminho, "REPLACE", acao);
        return resultado;
    }

    private static String aplicarFormatoDeDigitos(String valor, String digitos) {
        StringBuilder textoMontado = new StringBuilder();
        int indice = 0;

        for (char caractere : valor.toCharArray()) {
            textoMontado.append(caractere >= '0' && caractere <= '9' ? digitos.charAt(indice++)
                    : Character.isLetter(caractere) ? 'X' : caractere);
        }

        return textoMontado.toString();
    }

    private String calcularResumo(String texto) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(chaveDoLote, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(texto.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception excecao) {
            throw new IllegalStateException(excecao);
        }
    }
}
