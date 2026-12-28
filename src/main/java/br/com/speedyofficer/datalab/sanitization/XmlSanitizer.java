package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.canonical;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.policy;

/** Handles SOAP fields and nested XML without reserializing the source. */
final class XmlSanitizer {

    private final Catalog catalog;

    XmlSanitizer(Catalog catalog) {
        this.catalog = catalog;
    }

    String sanitize(String text, SanitizationContext ctx, int index) throws Exception {
        Map<String, JsonNode> fields = new HashMap<>();
        for (JsonNode c : catalog.inventory().path("contracts")) {
            for (JsonNode f : c.path("fields")) {
                fields.put(canonical(f.path("name").asText()), f);
            }
        }
        // Legacy SOAP uses the Delphi layout names rather than the Java property names.
        for (JsonNode field : catalog.xmlFields()) {
            fields.putIfAbsent(canonical(field.path("name").asText()), field);
        }
        for (JsonNode layout : catalog.layouts()) {
            for (JsonNode record : layout.path("registros")) {
                for (JsonNode field : record.path("campos")) {
                    String name = field.path("nome").asText();
                    var metadata = Catalog.JSON.createObjectNode().put("name", name);
                    fields.putIfAbsent(canonical(name), metadata);
                    for (JsonNode alias : field.path("aliases")) {
                        fields.putIfAbsent(canonical(alias.asText()), metadata);
                    }
                }
            }
        }
        Document doc = XmlPayloadReader.parse(text);
        walkXml(doc.getDocumentElement(), fields, ctx, index, "");
        if (!ctx.unknownXml.isEmpty()) {
            throw new IllegalArgumentException("Elementos XML sem regra de sanitização no arquivo " + (index + 1) + ": "
                    + String.join(", ", ctx.unknownXml)
                    + ". Confira a versão do contrato XML. O lote não foi exportado.");
        }
        return ctx.finishXml(text, doc);
    }

    private void walkXml(Element element, Map<String, JsonNode> fields, SanitizationContext ctx, int index, String path)
            throws Exception {
        String name = element.getLocalName() == null ? element.getTagName() : element.getLocalName();
        String target = path + name;
        for (int a = 0; a < element.getAttributes().getLength(); a++) {
            Node attr = element.getAttributes().item(a);
            ExportContracts.xmlAttribute(element, attr);
        }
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
            for (Node n = element.getFirstChild(); n != null; n = n.getNextSibling()) {
                if ((n.getNodeType() == Node.TEXT_NODE || n.getNodeType() == Node.CDATA_SECTION_NODE)
                        && !n.getTextContent().isBlank()) {
                    throw new IllegalArgumentException("Texto misturado sem politica de sanitizacao");
                }
            }
            for (Element child : children) {
                walkXml(child, fields, ctx, index, target + ".");
            }
            return;
        }
        String text = element.getTextContent();
        if (name.equalsIgnoreCase("xmlEntrada") && text.stripLeading().startsWith("<")) {
            Document inner = XmlPayloadReader.parse(text);
            walkXml(inner.getDocumentElement(), fields, ctx, index, target + ".");
            element.setTextContent(LiteralPatcher.xml(text, inner));
            return;
        }
        JsonNode f = fields.get(canonical(name));
        if (f == null) {
            if (!text.isBlank() && ctx.unknownXml.size() < 100) {
                ctx.unknownXml.add(target);
            }
            return;
        }
        String fieldName = f.path("name").asText(name);
        String configured = ctx.rules.action("XML", "SOAP-SA", null, name, 0);
        if (configured == null) {
            configured = ctx.rules.action("XML", "SOAP-SA", null, fieldName, 0);
        }
        element.setTextContent(ctx.applyRule(fieldName, text, f.path("maxLength").asInt(0), index, target,
                policy(fieldName), configured));
    }
}
