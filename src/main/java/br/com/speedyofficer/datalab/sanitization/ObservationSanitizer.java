package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.TaxDocument;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.normalizarNome;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.obterPolitica;

/** Processes recognized messages and delegates embedded records to the batch handler. */
final class ObservationSanitizer implements SanitizationContext.Messages {

    private final Catalog catalogoDeContratos;
    private final BatchSanitizer sanitizadorBatch;

    ObservationSanitizer(Catalog catalogo, BatchSanitizer registrosBatch) {
        this.catalogoDeContratos = catalogo;
        this.sanitizadorBatch = registrosBatch;
    }

    @Override
    public String observation(String texto, SanitizationContext contexto, int arquivo, String caminho) {
        if (texto.isBlank()) {
            return texto;
        }
        if (PartnerMessagePolicy.buscarMensagemDeVeiculo(texto) != null) {
            return partnerMessage(texto, contexto, arquivo, caminho);
        }

        var validacoes = ObservationPolicy.validationMessages(texto);
        if (validacoes != null) {
            if (++contexto.profundidadeDaObservacao > 8) {
                throw new IllegalArgumentException("Observacao excede profundidade8");
            }

            try {
                if (texto.contains(". Originado em: ")) {
                    throw new IllegalArgumentException("Causas da excecao exigem politica antes de sanitizar");
                }

                List<LiteralPatcher.Patch> edicoesPontuais = new ArrayList<>();
                int cursor = 0;

                for (int indice = 0; indice < validacoes.size(); indice++) {
                    String parte = validacoes.get(indice),
                            valor = observation(parte, contexto, arquivo, caminho + ".validacao[" + indice + "]");
                    int inicio = texto.indexOf(parte, cursor);
                    if (inicio < 0) {
                        throw new IllegalArgumentException("Envelope de validacao ambiguo");
                    }
                    if (!parte.equals(valor)) {
                        edicoesPontuais.add(new LiteralPatcher.Patch(inicio, inicio + parte.length(), valor));
                    }
                    cursor = inicio + parte.length();
                }
                contexto.registrarAlteracao(arquivo, caminho, "REPLACE", "OBSERVATION_JAVA_ENVELOPE_SANITIZED");
                return LiteralPatcher.apply(texto, edicoesPontuais);
            } finally {
                contexto.profundidadeDaObservacao--;
            }
        }

        var embutido = ObservationPolicy.embedded(texto);
        if (embutido != null) {
            if (contexto.layoutDaObservacao == null) {
                throw new IllegalArgumentException("Observacao com linha embutida exige layout explicito");
            }
            if (!embutido.line().startsWith(embutido.record())) {
                throw new IllegalArgumentException("Registro da observacao contradiz a linha embutida");
            }

            var layout = catalogoDeContratos.layout(contexto.layoutDaObservacao);
            JsonNode registro = null;

            for (JsonNode registroCatalogo : layout.path("registros")) {
                if (registroCatalogo.path("codigo").asText().equals(embutido.record())) {
                    registro = registroCatalogo;
                }
            }
            if (registro == null) {
                throw new IllegalArgumentException("Registro da observacao fora do layout");
            }
            if (embutido.record().equals("13")) {
                registro = BatchSanitizer.obterLayoutDoRegistro13(contexto, contexto.layoutDaObservacao, embutido.line());
            }

            for (JsonNode campoCatalogo : registro.path("campos")) {
                if (Set.of("resto", "conteudo").contains(normalizarNome(campoCatalogo.path("nome").asText()))) {
                    throw new IllegalArgumentException(
                            "Registro da observacao tem estrutura sem politica; selecione outra politica ou remova o texto");
                }
            }

            String linha = sanitizadorBatch.sanitizar(embutido.line(), contexto.layoutDaObservacao, contexto, arquivo);
            if (!ObservationPolicy.technical(embutido.diagnostic())) {
                throw new IllegalArgumentException(
                        "Diagnostico da observacao sem politica; revise ou selecione remocao explicita");
            }

            String diagnostico = embutido.diagnostic();
            contexto.registrarAlteracao(arquivo, caminho, "REPLACE", "OBSERVATION_EMBEDDED_LINE_SANITIZED");
            if (!diagnostico.equals(embutido.diagnostic())) {
                contexto.registrarAlteracao(arquivo, caminho + ".mensagem", "REPLACE", "OBSERVATION_DIAGNOSTIC_CLEARED");
            }

            return texto.substring(0, texto.length() - embutido.line().length() - 1) + linha + "\"";
        }

        var invalido = ObservationPolicy.invalidValue(texto);
        if (invalido != null) {
            String nome = null;
            for (JsonNode layoutCandidato : catalogoDeContratos.layouts()) {
                for (JsonNode registroCatalogo : layoutCandidato.path("registros")) {
                    for (JsonNode campoCatalogo : registroCatalogo.path("campos")) {
                        if (normalizarNome(campoCatalogo.path("nome").asText()).equals(normalizarNome(invalido.field()))) {
                            nome = campoCatalogo.path("nome").asText();
                        }
                    }
                }
            }
            if (nome != null && Set
                    .of("NAME", "DOCUMENT", "EMAIL", "PHONE", "DIGITS", "CARD", "TOKEN", "ADDRESS", "PLATE", "VIN")
                    .contains(obterPolitica(nome))) {
                String valor;
                if (obterPolitica(nome).equals("DOCUMENT")) {
                    try {
                        TaxDocument.parse(contexto.tiposDeDocumento.getOrDefault(normalizarNome(nome), nome),
                                invalido.value());
                        valor = contexto.substituirValor(nome, invalido.value(), 0, arquivo, caminho + ".valor");
                    } catch (IllegalArgumentException excecao) {
                        valor = "[documento invalido removido]";
                        contexto.registrarAlteracao(arquivo, caminho + ".valor", "REPLACE",
                                "OBSERVATION_INVALID_DOCUMENT_CLEARED");
                    }
                } else if (Set.of("NAME", "EMAIL", "ADDRESS").contains(obterPolitica(nome))) {
                    // The validation message itself describes an overlong value.
                    int tamanho = invalido.value().length();
                    valor = contexto.substituirValor(nome, invalido.value(), tamanho, arquivo, caminho + ".valor");
                    valor += " ".repeat(tamanho - valor.length());
                } else {
                    valor = contexto.substituirValor(nome, invalido.value(), 0, arquivo, caminho + ".valor");
                }
                contexto.registrarAlteracao(arquivo, caminho, "REPLACE", "OBSERVATION_VALIDATION_VALUE_SANITIZED");
                int inicio = (texto.startsWith(". ") ? 2 : 0) + "O valor ".length();
                contexto.registrarAlteracao(arquivo, caminho + ".valor", "REPLACE", "ORIGINAL_VALUE_LENGTH_"
                        + invalido.value().length());
                return texto.substring(0, inicio) + valor + texto.substring(inicio + invalido.value().length());
            }
        }
        if (ObservationPolicy.technical(texto)) {
            contexto.registrarAlteracao(arquivo, caminho, "PRESERVE", "OBSERVATION_TECHNICAL_RECOGNIZED");
            return texto;
        }
        throw new IllegalArgumentException("Observação sem regra de sanitização no campo " + caminho
                + ". Confira o layout da observação antes de exportar.");
    }

    @Override
    public String partnerMessage(String texto, SanitizationContext contexto, int arquivo, String caminho) {
        var correspondencia = PartnerMessagePolicy.buscarMensagemDeVeiculo(texto);
        if (correspondencia != null) {
            String placa = contexto.substituirComAcao("Placa", correspondencia.group(1), 0, arquivo, caminho
                    + ".placa", "PLATE"),
                    vin = contexto.substituirComAcao("Chassi", correspondencia.group(2), 0, arquivo, caminho
                            + ".chassi", "VIN");
            contexto.registrarAlteracao(arquivo, caminho, "REPLACE", "PARTNER_VEHICLE_MESSAGE_SANITIZED");
            return texto.substring(0, correspondencia.start(1)) + placa + texto.substring(correspondencia.end(1),
                    correspondencia.start(2)) + vin
                    + texto.substring(correspondencia.end(2));
        }
        if (PartnerMessagePolicy.isMensagemDeNegocio(texto) || AchdiPolicies.isMensagemDeNegocioDoParceiro(texto)
                || AchdiPolicies.isMensagemSoapAceita(contexto.contratoAtual, caminho, texto)) {
            contexto.registrarAlteracao(arquivo, caminho, "PRESERVE", "PARTNER_BUSINESS_MESSAGE_RECOGNIZED");
            return texto;
        }
        if (texto.isBlank()) {
            return texto;
        }
        throw new IllegalArgumentException("Mensagem da seguradora sem regra de sanitização no campo " + caminho
                + ". Revise o formato da mensagem antes de exportar.");
    }
}
