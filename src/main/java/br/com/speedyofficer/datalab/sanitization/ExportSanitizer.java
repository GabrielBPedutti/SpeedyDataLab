package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.LongNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.util.ArrayList;
import java.util.List;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/** Applies the declared JSON or XML export profile, including structured business logs. */
final class ExportSanitizer {

    private final ExportContracts contratosDeExportacao;

    ExportSanitizer(ExportContracts contratos) {
        this.contratosDeExportacao = contratos;
    }

    String sanitizar(String texto, String formato, JsonNode perfil, SanitizationContext contexto,
            int indice) throws Exception {
        if (!perfil.path("format").asText().equals(formato)) {
            throw new IllegalArgumentException("Formato contradiz contrato de exportacao");
        }
        if (formato.equals("JSON")) {
            var mapeador = Catalog.JSON.copy()
                    .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS);
            JsonNode raiz = mapeador.readTree(texto.startsWith("\uFEFF") ? texto.substring(1) : texto);
            if (raiz == null) {
                throw new IllegalArgumentException("JSON de exportacao vazio");
            }
            contratosDeExportacao.jsonStructure(raiz, perfil, "", 0);
            prepararLogsJson(raiz, perfil, contexto, indice);
            return contexto.finalizarJson(texto, exportarJson(raiz, perfil, contexto, indice, "", ""));
        }

        Document documento = XmlPayloadReader.interpretar(texto);
        contratosDeExportacao.xmlStructure(documento.getDocumentElement(), perfil, "", 0);
        prepararLogsXml(documento, perfil, contexto, indice);
        exportarXml(documento.getDocumentElement(), perfil, contexto, indice, "");
        return contexto.finalizarXml(texto, documento);
    }

    private void prepararLogsJson(JsonNode raiz, JsonNode perfil, SanitizationContext contexto, int indice) {
        if (!perfil.path("id").asText().equals("SA-HDI-PropostaRequest")) {
            return;
        }

        JsonNode logs = raiz.path("LogWebservice");
        if (!logs.isArray() || logs.isEmpty()) {
            return;
        }

        List<String> valores = new ArrayList<>(), sequencias = new ArrayList<>();
        for (JsonNode log : logs) {
            valores.add(log.path("Observacao").asText());
            sequencias.add(log.path("NomPrograma").asText());
        }
        prepararLogsDeNegocio(valores, sequencias, contexto, indice, "LogWebservice.concatenado");
    }

    private void prepararLogsXml(Document documento, JsonNode perfil, SanitizationContext contexto,
            int indice) throws Exception {
        if (!perfil.path("id").asText().equals("Speedy-Multicalculo")) {
            return;
        }

        var xpath = javax.xml.xpath.XPathFactory.newInstance().newXPath();
        var grupos = (NodeList) xpath.evaluate("/MULTICALCULO/PRODUTOS/PRODUTO/COMPLEMENTO_PROPOSTA/MENSAGENS_PROPOSTA",
                documento, javax.xml.xpath.XPathConstants.NODESET);
        for (int indiceInterno = 0; indiceInterno < grupos.getLength(); indiceInterno++) {
            List<String> valores = new ArrayList<>(), sequencias = new ArrayList<>();
            for (Node noFilho = grupos.item(indiceInterno).getFirstChild(); noFilho != null; noFilho
                    = noFilho.getNextSibling()) {
                if (noFilho instanceof Element elemento && elemento.getTagName().equals("MENSAGENS_PROPOSTA")) {
                    var valor = elemento.getElementsByTagName("CONTEUDO_MSG");
                    var sequencia = elemento.getElementsByTagName("SEQUENCIAL_MSG");
                    if (valor.getLength() == 0 && sequencia.getLength() == 0) {
                        continue;
                    }
                    if (valor.getLength() != 1 || sequencia.getLength() != 1) {
                        throw new IllegalArgumentException("Registro90 exige sequencia e conteudo inequivocos");
                    }
                    valores.add(valor.item(0).getTextContent());
                    sequencias.add("Registro90" + sequencia.item(0).getTextContent());
                }
            }
            if (!valores.isEmpty()) {
                prepararLogsDeNegocio(valores, sequencias, contexto, indice, "CONTEUDO_MSG.concatenado["
                        + indiceInterno + "]");
            }
        }
    }

    private void prepararLogsDeNegocio(List<String> valores, List<String> sequencias, SanitizationContext contexto,
            int indice,
            String caminho) {
        if (valores.stream().allMatch(valor -> valor.isBlank()
                || valor.matches("[0-9]{1,5};{5}[0-9]{1,3}:[0-9.,+-]+:[0-9.,+-]+"))) {
            return;
        }

        var campos = StructuredBusinessLog.classificar(valores, sequencias);
        campos.forEach((chave, tipo) -> contexto.registrarAlteracao(indice, caminho + "." + chave, "PRESERVE",
                tipo.equals("RISK_DATE") || tipo.equals("RISK_POSTAL_CODE") ? "REVIEWED_RISK_VALUE_PRESERVED"
                        : "CLASSIFIED_BUSINESS_LOG_" + tipo));
        contexto.valoresDeLogAprovados.addAll(valores);
    }

    private JsonNode exportarJson(JsonNode no, JsonNode perfil, SanitizationContext contexto, int indice, String schema,
            String alvo) {
        if (no.isObject()) {
            var objeto = (ObjectNode) no;
            var chaves = new ArrayList<String>();
            objeto.fieldNames().forEachRemaining(chaves::add);

            for (String chave : chaves) {
                objeto.set(chave, exportarJson(objeto.get(chave), perfil, contexto, indice,
                        schema.isEmpty() ? chave : schema + "." + chave, alvo.isEmpty() ? chave : alvo + "." + chave));
            }

            return objeto;
        }
        if (no.isArray()) {
            var vetor = (ArrayNode) no;
            for (int indiceInterno = 0; indiceInterno < vetor.size(); indiceInterno++) {
                vetor.set(indiceInterno, exportarJson(vetor.get(indiceInterno), perfil, contexto, indice, schema
                        + "[]", alvo + "[" + indiceInterno + "]"));
            }

            return vetor;
        }
        if (no.isNull()) {
            return no;
        }

        JsonNode campo = contratosDeExportacao.field(perfil, schema);
        String acao = campo.path("action").asText(), nome = campo.path("name").asText();
        String configurado = contexto.regrasSensiveis.action("JSON", perfil.path("id").asText(), null, schema, 0);
        if (configurado != null) {
            contexto.exigirRegraSensivel(nome, alvo);
            acao = configurado;
        }
        if (acao.equals("PRESERVE")) {
            contexto.registrarAlteracao(indice, alvo, "PRESERVE", "EXPORT_BUSINESS_FIELD_REQUIRES_REVIEW");
            return no;
        }
        if (no.isIntegralNumber() && acao.equals("PHONE") && campo.path("jsonType").asText().equals("integer")) {
            String substituicao = contexto.aplicarRegra(nome, no.asText(), 0, indice, alvo, acao, configurado);
            if (!substituicao.matches("[0-9]{1,18}")) {
                throw new IllegalArgumentException("Telefone numerico fora do contrato");
            }

            return LongNode.valueOf(Long.parseLong(substituicao));
        }
        if (!no.isTextual() && !acao.equals("CLEAR")) {
            throw new IllegalArgumentException("Campo pessoal no contrato de exportacao exige texto: " + alvo);
        }

        return TextNode.valueOf(contexto.aplicarRegra(nome, no.asText(), 0, indice, alvo, acao, configurado));
    }

    private void exportarXml(Element elemento, JsonNode perfil, SanitizationContext contexto, int indice, String pai) {
        String nome = elemento.getLocalName() == null ? elemento.getTagName() : elemento.getLocalName(),
                caminho = pai.isEmpty() ? nome : pai + "." + nome;
        List<Element> filhos = new ArrayList<>();

        for (Node noFilho = elemento.getFirstChild(); noFilho != null;) {
            Node proximo = noFilho.getNextSibling();
            if (noFilho.getNodeType() == Node.COMMENT_NODE || noFilho.getNodeType() == Node.PROCESSING_INSTRUCTION_NODE) {
            } else if (noFilho instanceof Element elementoFilho) {
                filhos.add(elementoFilho);
            }
            noFilho = proximo;
        }
        if (!filhos.isEmpty()) {
            for (Element filho : filhos) {
                exportarXml(filho, perfil, contexto, indice, caminho);
            }
            return;
        }
        if (perfil.path("containers").has(caminho) && elemento.getTextContent().isBlank()) {
            return;
        }

        JsonNode campo = contratosDeExportacao.field(perfil, caminho);
        String acao = campo.path("action").asText();
        String configurado = contexto.regrasSensiveis.action("XML", perfil.path("id").asText(), null, caminho, 0);
        if (configurado == null && acao.equals("PRESERVE")) {
            contexto.registrarAlteracao(indice, caminho, "PRESERVE", "EXPORT_BUSINESS_FIELD_REQUIRES_REVIEW");
        }
        elemento.setTextContent(contexto.aplicarRegra(campo.path("name").asText(), elemento.getTextContent(), 0, indice,
                caminho,
                acao, configurado));
    }
}
