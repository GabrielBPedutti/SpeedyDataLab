package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.obterPolitica;

/** Walks contract fields and applies literal JSON patches. */
final class JsonSanitizer {

    private final Catalog catalogoDeContratos;

    JsonSanitizer(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    String sanitizar(String texto, String contrato, SanitizationContext contexto, int indice) throws Exception {
        if (contrato == null) {
            throw new IllegalArgumentException("Contrato JSON obrigatorio");
        }

        var mapeador = Catalog.JSON.copy()
                .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS);
        JsonNode raiz = mapeador.readTree(texto.startsWith("\uFEFF") ? texto.substring(1) : texto);
        if (raiz == null || !raiz.isObject()) {
            throw new IllegalArgumentException("JSON deve ser um objeto");
        }
        percorrerJson((ObjectNode) raiz, contrato, contexto, indice, "");
        return contexto.finalizarJson(texto, raiz);
    }

    private void percorrerJson(ObjectNode objeto, String contrato, SanitizationContext contexto, int indice,
            String caminho) {
        Map<String, JsonNode> campos = new HashMap<>();
        catalogoDeContratos.fields(contrato).forEach(campoCatalogo -> campos.put(campoCatalogo.path("name").asText(),
                campoCatalogo));
        // Generator and the API define these two typed child contracts on PropostaRequest.
        if (contrato.equals("PropostaRequest")) {
            for (String colecao : List.of("ListaParcelas", "ListaCoberturas")) {
                campos.put(colecao, Catalog.JSON.createObjectNode().put("name", colecao));
            }
        }

        for (var itemDoMapa = objeto.fields(); itemDoMapa.hasNext();) {
            var entrada = itemDoMapa.next();
            String nome = entrada.getKey();
            String configurado = contexto.regrasSensiveis.jsonAction(contexto.projetoAtual, contrato, nome);
            JsonNode campo = campos.get(nome);
            if (configurado != null && entrada.getValue().isContainerNode()) {
                throw new IllegalArgumentException("Regra de campo sensivel exige valor simples");
            }
            if (campo == null && configurado != null) {
                campo = Catalog.JSON.createObjectNode().put("name", nome);
            }
            if (campo == null) {
                throw new IllegalArgumentException("JSON contem campo fora do contrato; revise antes de sanitizar");
            }

            String alvo = caminho + nome;
            JsonNode noJson = entrada.getValue();
            if (noJson.isArray()) {
                String aninhado = switch (nome) {
                    case "ListaParcelas" -> "PropostaParcelaRequest";
                    case "ListaCoberturas" -> "PropostaCoberturaRequest";
                    default -> null;
                };
                if (aninhado == null && !noJson.isEmpty()) {
                    throw new IllegalArgumentException("Colecao sem politica de sanitizacao");
                }
                if (aninhado != null) {
                    for (int indiceInterno = 0; indiceInterno < noJson.size(); indiceInterno++) {
                        if (!noJson.get(indiceInterno).isObject()) {
                            throw new IllegalArgumentException("Item de colecao invalido");
                        }
                        percorrerJson((ObjectNode) noJson.get(indiceInterno), aninhado, contexto, indice, alvo + "["
                                + indiceInterno + "].");
                    }
                }
                continue;
            }
            if (noJson.isObject()) {
                throw new IllegalArgumentException("Objeto sem politica de sanitizacao");
            }

            String acao = Objects.requireNonNullElse(configurado, obterPolitica(nome));
            // The Java DTO explicitly declares TelefoneContato22 as Long, unlike textual phones.
            if (contrato.equals("PropostaRequest") && nome.equals("TelefoneContato22")
                    && campo.path("type").asText().equals("Long") && noJson.isIntegralNumber() && noJson.canConvertToLong()
                    && noJson.longValue() >= 0) {
                String substituicao = contexto.aplicarRegra(nome, noJson.asText(), 0, indice, alvo, acao, configurado);
                if (!substituicao.matches("[0-9]{1,18}")) {
                    throw new IllegalArgumentException("Telefone numerico fora do contrato");
                }
                objeto.put(nome, Long.parseLong(substituicao));
                continue;
            }
            if (!noJson.isNull() && !noJson.isTextual() && !acao.equals("PRESERVE")) {
                throw new IllegalArgumentException("Campo pessoal exige texto para preservar zeros e formato");
            }
            if (noJson.isNull()) {
                contexto.registrarAlteracao(indice, alvo, acao, "NULL_PRESERVED");
                continue;
            }

            String valor = contexto.aplicarRegra(nome, noJson.asText(), campo.path("maxLength").asInt(0), indice, alvo, acao,
                    configurado);
            if (!valor.equals(noJson.asText())) {
                objeto.put(nome, valor);
            }
        }
    }
}
