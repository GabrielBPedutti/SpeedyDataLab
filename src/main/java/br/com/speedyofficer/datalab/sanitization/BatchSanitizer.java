package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.PositionalVariants;
import br.com.speedyofficer.datalab.catalog.Record13Layouts;
import br.com.speedyofficer.datalab.catalog.RenewalDetails;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Arrays;
import java.util.Set;

import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.normalizarNome;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.obterPolitica;

/** Applies fixed-width layouts while preserving line endings and untouched columns. */
final class BatchSanitizer {

    private final Catalog catalogoDeContratos;

    BatchSanitizer(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    static boolean hasCamposBancariosCt(String layout) {
        return "SA-TProcessamentoTipado1589Apolice".equals(layout)
                || "ACHDI-TProcessamentoTipado6572Apolice".equals(layout);
    }

    static JsonNode obterLayoutDoRegistro13(SanitizationContext contexto, String layout, String linha) {
        if (!Record13Layouts.LAYOUTS.contains(layout) || linha.length() < 14) {
            throw new IllegalArgumentException("Registro13 exige contrato PF/PJ comprovado");
        }

        Set<String> tipos = contexto.tiposDePessoa.get(layout + ":" + linha.substring(2, 14));
        if (tipos == null || tipos.size() != 1 || tipos.contains("UNKNOWN")) {
            throw new IllegalArgumentException(
                    "Registro13 exige tipo PF/PJ original inequivoco no registro05 da mesma proposta e layout");
        }

        return Record13Layouts.view(layout, tipos.iterator().next(), linha);
    }

    String sanitizar(String texto, String identificadorLayout, SanitizationContext contexto, int indice) {
        if (identificadorLayout == null) {
            throw new IllegalArgumentException("Layout batch obrigatorio");
        }

        JsonNode layout = catalogoDeContratos.layout(identificadorLayout);
        boolean bom = texto.startsWith("\uFEFF");
        String corpo = bom ? texto.substring(1) : texto;
        StringBuilder textoMontado = new StringBuilder(bom ? "\uFEFF" : "");
        int numeroLinha = 0;
        var correspondencia = java.util.regex.Pattern.compile("([^\\r\\n]*)(\\r\\n|\\r|\\n|$)").matcher(corpo);

        while (correspondencia.find() && correspondencia.start() < corpo.length()) {
            String linha = correspondencia.group(1), terminador = correspondencia.group(2);
            numeroLinha++;
            if (linha.isBlank()) {
                contexto.registrarAlteracao(indice, "linha[" + numeroLinha + "]", "PRESERVE", "BLANK_BATCH_LINE");
                textoMontado.append(linha).append(terminador);
                continue;
            }
            if (PositionalVariants.literalMarker(identificadorLayout, linha)) {
                contexto.registrarAlteracao(indice, "linha[" + numeroLinha + "]", "PRESERVE",
                        "LITERAL_BATCH_MARKER_PRESERVED");
                textoMontado.append(linha).append(terminador);
                continue;
            }
            if (linha.length() < 2) {
                throw new IllegalArgumentException("Registro vazio ou curto; base nao sanitizada");
            }
            if (!PositionalVariants.insurerMatches(identificadorLayout, linha)) {
                throw new IllegalArgumentException("SUSEP do HE ou seguradora CT/IT contradiz o layout selecionado");
            }

            JsonNode registro = null;
            for (JsonNode registroCatalogo : layout.path("registros")) {
                if (registroCatalogo.path("codigo").asText().equals(RenewalDetails.code(identificadorLayout, linha))) {
                    registro = registroCatalogo;
                }
            }
            if (registro == null) {
                throw new IllegalArgumentException("Registro fora do layout; base nao sanitizada");
            }

            boolean especializado = linha.startsWith("13") && Record13Layouts.LAYOUTS.contains(identificadorLayout);
            if (especializado) {
                registro = obterLayoutDoRegistro13(contexto, identificadorLayout, linha);
            }
            if (!especializado) {
                registro = PositionalVariants.record(identificadorLayout, registro, linha);
            }

            int largura = 0;
            for (JsonNode campoCatalogo : registro.path("campos")) {
                largura = Math.max(largura, campoCatalogo.path("fim").asInt());
            }
            if (especializado) {
                if (!linha.substring(largura).isBlank()) {
                    throw new IllegalArgumentException("Colunas adicionais do registro13 sem politica");
                }
                largura = linha.length();
            }
            if (largura != linha.length()) {
                throw new IllegalArgumentException("Comprimento divergente do layout; base nao sanitizada");
            }
            if (linha.startsWith("10") && Record13Layouts.LAYOUTS.contains(identificadorLayout)) {
                Set<String> tipos = contexto.tiposDePessoa.get(identificadorLayout + ":" + linha.substring(2, 14));
                if (tipos != null && tipos.size() == 1 && !tipos.contains("UNKNOWN")) {
                    for (JsonNode campoCatalogo : registro.path("campos")) {
                        if (Set.of("numerodocpfoucgc", "numerocpfcgc")
                                .contains(normalizarNome(campoCatalogo.path("nome").asText()))) {
                            contexto.registrarTipoDeDocumento(indice, "linha[" + numeroLinha + "]."
                                    + campoCatalogo.path("nome").asText(),
                                    tipos.contains("F") ? "CPF" : "CNPJ");
                        }
                    }
                }
            }
            char[] caracteres = linha.toCharArray();
            boolean[] coberto = new boolean[largura];

            for (JsonNode campoCatalogo : registro.path("campos")) {
                int inicio = campoCatalogo.path("inicio").asInt() - 1, fim = campoCatalogo.path("fim").asInt();
                Arrays.fill(coberto, inicio, fim, true);
                String nome = campoCatalogo.path("nome").asText(), anterior = linha.substring(inicio, fim);
                String acaoBase = hasCamposBancariosCt(identificadorLayout) && linha.startsWith("CT")
                        && Set.of("numeroDaContaParaDebito", "numeroDaContaParaDebitoPos535").contains(nome)
                                ? "BANK_ACCOUNT"
                                : campoCatalogo.path("action").asText(obterPolitica(nome));
                String configurado = contexto.regrasSensiveis.action("BATCH", identificadorLayout, linha.substring(0,
                        2), nome,
                        inicio + 1);
                String valor = contexto.aplicarRegra(nome, anterior.trim(), fim - inicio, indice, "linha[" + numeroLinha
                        + "]." + nome,
                        acaoBase, configurado);
                if (!valor.equals(anterior.trim())) {
                    if (valor.length() > fim - inicio) {
                        throw new IllegalArgumentException("Substituicao excede campo");
                    }

                    String preenchido = valor.length() == anterior.trim().length()
                            ? anterior.substring(0, anterior.indexOf(anterior.trim())) + valor
                                    + anterior.substring(anterior.indexOf(anterior.trim()) + anterior.trim().length())
                            : campoCatalogo.path("tipo").asText().equals("NUMERO")
                                    ? "0".repeat(fim - inicio - valor.length()) + valor
                                    : valor + " ".repeat(fim - inicio - valor.length());
                    preenchido.getChars(0, preenchido.length(), caracteres, inicio);
                    contexto.edicoesDoLote.add(new LiteralPatcher.Patch(correspondencia.start() + inicio + (bom ? 1 : 0),
                            correspondencia.start() + fim + (bom ? 1 : 0), preenchido));
                }
            }

            for (int chave = 2; chave < largura; chave++) {
                if (!coberto[chave] && !Character.isWhitespace(caracteres[chave])) {
                    throw new IllegalArgumentException("Dados em colunas sem politica; revise o layout");
                }
            }
            textoMontado.append(caracteres).append(terminador);
        }
        if (numeroLinha == 0) {
            throw new IllegalArgumentException("Arquivo vazio");
        }

        return textoMontado.toString();
    }
}
