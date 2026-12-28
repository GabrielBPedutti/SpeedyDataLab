package br.com.speedyofficer.datalab.catalog;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.util.*;
import javax.xml.parsers.*;
import org.w3c.dom.*;

/** Explicit paths observed in Revolution exports; unknown fields never fall back to preservation. */
public final class ExportContracts {

    private final JsonNode profiles;

    public ExportContracts() {
        var all = Catalog.JSON.createArrayNode();
        for (String resource : List.of("sanitizer-export-contracts.json", "sanitizer-achdi-contracts.json")) {
            try (var in = ExportContracts.class.getResourceAsStream("/catalog/" + resource)) {
                if (in == null) {
                    throw new IOException();
                }
                for (JsonNode profile : Catalog.JSON.readTree(in).path("profiles")) {
                    all.add(profile);
                }
            } catch (IOException e) {
                throw new IllegalStateException("Contratos de exportacao ausentes", e);
            }
        }
        profiles = all;
    }

    private boolean required(JsonNode profile, JsonNode json, Document xml) {
        for (JsonNode required : profile.path("requiredPaths")) {
            String path = required.asText();
            if (json != null) {
                JsonNode value = json;
                for (String part : path.split("\\.")) {
                    value = value.path(part);
                }
                if (value.isMissingNode()) {
                    return false;
                }
            } else {
                String[] parts = path.split("\\.");
                List<Element> level = List.of(xml.getDocumentElement());
                for (int i = 0; i < parts.length; i++) {
                    List<Element> matches = new ArrayList<>();
                    for (Element e : level) {
                        String name = e.getLocalName() == null ? e.getTagName() : e.getLocalName();
                        if (name.equals(parts[i])) {
                            matches.add(e);
                        }
                    }
                    if (matches.isEmpty()) {
                        return false;
                    }
                    if (i < parts.length - 1) {
                        level = new ArrayList<>();
                        for (Element e : matches) {
                            for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
                                if (n instanceof Element child) {
                                    level.add(child);
                                }
                            }
                        }
                    }
                }
            }
        }
        return true;
    }

    public JsonNode profiles() {
        return profiles;
    }

    public JsonNode find(String id) {
        for (JsonNode p : profiles) {
            if (p.path("id").asText().equals(id)) {
                return p;
            }
        }
        return null;
    }

    public JsonNode field(JsonNode profile, String path) {
        JsonNode value = profile.path("fields").get(path);
        if (value == null) {
            throw new IllegalArgumentException(
                    "Campo fora do contrato de exportacao: " + path + ". Valor nao exposto; lote nao sanitizado");
        }
        return value;
    }

    public void jsonStructure(JsonNode value, JsonNode profile, String path, int depth) {
        if (depth > 100) {
            throw new IllegalArgumentException("JSON de exportacao excede profundidade100");
        }
        JsonNode container = profile.path("containers").get(path);
        if (value.isObject()) {
            if (container == null || !container.asText().equals("object")) {
                throw new IllegalArgumentException("Objeto fora do contrato de exportacao");
            }
            var it = value.fields();
            while (it.hasNext()) {
                var e = it.next();
                jsonStructure(e.getValue(), profile, path.isEmpty() ? e.getKey() : path + "." + e.getKey(), depth + 1);
            }
        } else if (value.isArray()) {
            if (container == null || !container.asText().equals("array")) {
                throw new IllegalArgumentException("Colecao fora do contrato de exportacao");
            }
            for (JsonNode v : value) {
                jsonStructure(v, profile, path + "[]", depth + 1);
            }
        } else if (!value.isNull() || container == null) {
            field(profile, path);
        }
    }

    public void xmlStructure(Element node, JsonNode profile, String parent, int depth) {
        if (depth > 100) {
            throw new IllegalArgumentException("XML de exportacao excede profundidade100");
        }
        String name = node.getLocalName() == null ? node.getTagName() : node.getLocalName(),
                path = parent.isEmpty() ? name : parent + "." + name;
        for (int i = 0; i < node.getAttributes().getLength(); i++) {
            xmlAttribute(node, node.getAttributes().item(i));
        }
        List<Element> children = new ArrayList<>();
        for (Node n = node.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) {
                children.add(e);
            }
        }
        if (children.isEmpty()) {
            if (profile.path("containers").has(path) && node.getTextContent().isBlank()) {
                return;
            }
            field(profile, path);
        } else {
            if (!profile.path("containers").has(path)) {
                throw new IllegalArgumentException("Secao fora do contrato de exportacao");
            }
            for (Node n = node.getFirstChild(); n != null; n = n.getNextSibling()) {
                if ((n.getNodeType() == Node.TEXT_NODE || n.getNodeType() == Node.CDATA_SECTION_NODE)
                        && !n.getTextContent().isBlank()) {
                    throw new IllegalArgumentException("Texto misturado fora do contrato");
                }
            }
            for (Element e : children) {
                xmlStructure(e, profile, path, depth + 1);
            }
        }
    }

    public List<String> candidates(String text, String format) {
        List<String> found = new ArrayList<>();
        try {
            JsonNode json = format.equals("JSON")
                    ? Catalog.JSON.copy()
                            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                            .readTree(text)
                    : null;
            Document xml = format.equals("XML") ? parse(text) : null;
            if (json != null && (!json.isObject() || json.isEmpty())) {
                return found;
            }
            for (JsonNode p : profiles) {
                if (p.path("format").asText().equals(format)) {
                    try {
                        if (!required(p, json, xml)) {
                            continue;
                        }
                        if (json != null) {
                            jsonStructure(json, p, "", 0);
                        } else {
                            xmlStructure(xml.getDocumentElement(), p, "", 0);
                        }
                        found.add(p.path("id").asText());
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return found;
    }

    public static void xmlAttribute(Element element, Node attr) {
        String name = attr.getNodeName();
        if (name.equals("xmlns") || name.startsWith("xmlns:")) {
            return;
        }
        if ("http://www.w3.org/2001/XMLSchema-instance".equals(attr.getNamespaceURI())
                && "nil".equals(attr.getLocalName())
                && Set.of("true", "false", "0", "1").contains(attr.getNodeValue())) {
            if (Set.of("true", "1").contains(attr.getNodeValue())
                    && (!element.getTextContent().isBlank() || element.getElementsByTagName("*").getLength() > 0)) {
                throw new IllegalArgumentException("xsi:nil=true com conteudo nao vazio");
            }
            return;
        }
        throw new IllegalArgumentException("Atributo XML sem politica: " + name);
    }

    public static Document parse(String text) throws Exception {
        var f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setFeature("http://xml.org/sax/features/external-general-entities", false);
        f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        var b = f.newDocumentBuilder();
        b.setErrorHandler(new org.xml.sax.helpers.DefaultHandler());
        return b.parse(new org.xml.sax.InputSource(new StringReader(text)));
    }
}
