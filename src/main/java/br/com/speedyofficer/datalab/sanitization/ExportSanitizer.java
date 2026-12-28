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

    private final ExportContracts exports;

    ExportSanitizer(ExportContracts exports) {
        this.exports = exports;
    }

    String sanitize(String text, String format, JsonNode profile, SanitizationContext ctx, int index) throws Exception {
        if (!profile.path("format").asText().equals(format)) {
            throw new IllegalArgumentException("Formato contradiz contrato de exportacao");
        }
        if (format.equals("JSON")) {
            var mapper = Catalog.JSON.copy()
                    .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS);
            JsonNode root = mapper.readTree(text.startsWith("\uFEFF") ? text.substring(1) : text);
            if (root == null) {
                throw new IllegalArgumentException("JSON de exportacao vazio");
            }
            exports.jsonStructure(root, profile, "", 0);
            prepareJsonLogs(root, profile, ctx, index);
            return ctx.finishJson(text, exportJson(root, profile, ctx, index, "", ""));
        }
        Document doc = XmlPayloadReader.parse(text);
        exports.xmlStructure(doc.getDocumentElement(), profile, "", 0);
        prepareXmlLogs(doc, profile, ctx, index);
        exportXml(doc.getDocumentElement(), profile, ctx, index, "");
        return ctx.finishXml(text, doc);
    }

    private void prepareJsonLogs(JsonNode root, JsonNode profile, SanitizationContext ctx, int index) {
        if (!profile.path("id").asText().equals("SA-HDI-PropostaRequest")) {
            return;
        }
        JsonNode logs = root.path("LogWebservice");
        if (!logs.isArray() || logs.isEmpty()) {
            return;
        }
        List<String> values = new ArrayList<>(), sequences = new ArrayList<>();
        for (JsonNode log : logs) {
            values.add(log.path("Observacao").asText());
            sequences.add(log.path("NomPrograma").asText());
        }
        prepareBusinessLogs(values, sequences, ctx, index, "LogWebservice.concatenado");
    }

    private void prepareXmlLogs(Document doc, JsonNode profile, SanitizationContext ctx, int index) throws Exception {
        if (!profile.path("id").asText().equals("Speedy-Multicalculo")) {
            return;
        }
        var xpath = javax.xml.xpath.XPathFactory.newInstance().newXPath();
        var groups = (NodeList) xpath.evaluate("/MULTICALCULO/PRODUTOS/PRODUTO/COMPLEMENTO_PROPOSTA/MENSAGENS_PROPOSTA",
                doc, javax.xml.xpath.XPathConstants.NODESET);
        for (int j = 0; j < groups.getLength(); j++) {
            List<String> values = new ArrayList<>(), sequences = new ArrayList<>();
            for (Node n = groups.item(j).getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element e && e.getTagName().equals("MENSAGENS_PROPOSTA")) {
                    var value = e.getElementsByTagName("CONTEUDO_MSG");
                    var sequence = e.getElementsByTagName("SEQUENCIAL_MSG");
                    if (value.getLength() == 0 && sequence.getLength() == 0) {
                        continue;
                    }
                    if (value.getLength() != 1 || sequence.getLength() != 1) {
                        throw new IllegalArgumentException("Registro90 exige sequencia e conteudo inequivocos");
                    }
                    values.add(value.item(0).getTextContent());
                    sequences.add("Registro90" + sequence.item(0).getTextContent());
                }
            }
            if (!values.isEmpty()) {
                prepareBusinessLogs(values, sequences, ctx, index, "CONTEUDO_MSG.concatenado[" + j + "]");
            }
        }
    }

    private void prepareBusinessLogs(List<String> values, List<String> sequences, SanitizationContext ctx, int index,
            String path) {
        if (values.stream().allMatch(v -> v.isBlank() || v.matches("[0-9]{1,5};{5}[0-9]{1,3}:[0-9.,+-]+:[0-9.,+-]+"))) {
            return;
        }
        var fields = StructuredBusinessLog.classify(values, sequences);
        fields.forEach((key, kind) -> ctx.note(index, path + "." + key, "PRESERVE",
                kind.equals("RISK_DATE") || kind.equals("RISK_POSTAL_CODE") ? "REVIEWED_RISK_VALUE_PRESERVED"
                        : "CLASSIFIED_BUSINESS_LOG_" + kind));
        ctx.approvedBusinessLogValues.addAll(values);
    }

    private JsonNode exportJson(JsonNode node, JsonNode profile, SanitizationContext ctx, int index, String schema,
            String target) {
        if (node.isObject()) {
            var object = (ObjectNode) node;
            var keys = new ArrayList<String>();
            object.fieldNames().forEachRemaining(keys::add);
            for (String key : keys) {
                object.set(key, exportJson(object.get(key), profile, ctx, index,
                        schema.isEmpty() ? key : schema + "." + key, target.isEmpty() ? key : target + "." + key));
            }
            return object;
        }
        if (node.isArray()) {
            var array = (ArrayNode) node;
            for (int j = 0; j < array.size(); j++) {
                array.set(j, exportJson(array.get(j), profile, ctx, index, schema + "[]", target + "[" + j + "]"));
            }
            return array;
        }
        if (node.isNull()) {
            return node;
        }
        JsonNode field = exports.field(profile, schema);
        String action = field.path("action").asText(), name = field.path("name").asText();
        String configured = ctx.rules.action("JSON", profile.path("id").asText(), null, schema, 0);
        if (configured != null) {
            ctx.requireSensitive(name, target);
            action = configured;
        }
        if (action.equals("PRESERVE")) {
            ctx.note(index, target, "PRESERVE", "EXPORT_BUSINESS_FIELD_REQUIRES_REVIEW");
            return node;
        }
        if (node.isIntegralNumber() && action.equals("PHONE") && field.path("jsonType").asText().equals("integer")) {
            String replacement = ctx.applyRule(name, node.asText(), 0, index, target, action, configured);
            if (!replacement.matches("[0-9]{1,18}")) {
                throw new IllegalArgumentException("Telefone numerico fora do contrato");
            }
            return LongNode.valueOf(Long.parseLong(replacement));
        }
        if (!node.isTextual() && !action.equals("CLEAR")) {
            throw new IllegalArgumentException("Campo pessoal no contrato de exportacao exige texto: " + target);
        }
        return TextNode.valueOf(ctx.applyRule(name, node.asText(), 0, index, target, action, configured));
    }

    private void exportXml(Element element, JsonNode profile, SanitizationContext ctx, int index, String parent) {
        String name = element.getLocalName() == null ? element.getTagName() : element.getLocalName(),
                path = parent.isEmpty() ? name : parent + "." + name;
        List<Element> children = new ArrayList<>();
        for (Node n = element.getFirstChild(); n != null;) {
            Node next = n.getNextSibling();
            if (n.getNodeType() == Node.COMMENT_NODE || n.getNodeType() == Node.PROCESSING_INSTRUCTION_NODE) {
            } else if (n instanceof Element e) {
                children.add(e);
            }
            n = next;
        }
        if (!children.isEmpty()) {
            for (Element child : children) {
                exportXml(child, profile, ctx, index, path);
            }
            return;
        }
        if (profile.path("containers").has(path) && element.getTextContent().isBlank()) {
            return;
        }
        JsonNode field = exports.field(profile, path);
        String action = field.path("action").asText();
        String configured = ctx.rules.action("XML", profile.path("id").asText(), null, path, 0);
        if (configured == null && action.equals("PRESERVE")) {
            ctx.note(index, path, "PRESERVE", "EXPORT_BUSINESS_FIELD_REQUIRES_REVIEW");
        }
        element.setTextContent(ctx.applyRule(field.path("name").asText(), element.getTextContent(), 0, index, path,
                action, configured));
    }
}
