package br.com.speedyofficer.datalab.catalog;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.util.*;
import javax.xml.parsers.*;
import org.w3c.dom.*;

/** Explicit paths observed in Revolution exports; unknown fields never fall back to preservation. */
public final class ExportContracts {

    private final JsonNode perfisDeExportacao;

    public ExportContracts() {
        var todos = Catalog.JSON.createArrayNode();
        for (String recurso : List.of("sanitizer-export-contracts.json", "sanitizer-achdi-contracts.json")) {
            try (var entrada = ExportContracts.class.getResourceAsStream("/catalog/" + recurso)) {
                if (entrada == null) {
                    throw new IOException();
                }

                for (JsonNode perfil : Catalog.JSON.readTree(entrada).path("profiles")) {
                    todos.add(perfil);
                }
            } catch (IOException excecao) {
                throw new IllegalStateException("Contratos de exportacao ausentes", excecao);
            }
        }
        perfisDeExportacao = todos;
    }

    private boolean temCamposObrigatorios(JsonNode perfil, JsonNode json, Document xml) {
        for (JsonNode obrigatorio : perfil.path("requiredPaths")) {
            String caminho = obrigatorio.asText();
            if (json != null) {
                JsonNode valor = json;
                for (String parte : caminho.split("\\.")) {
                    valor = valor.path(parte);
                }
                if (valor.isMissingNode()) {
                    return false;
                }
            } else {
                String[] partes = caminho.split("\\.");
                List<Element> nivel = List.of(xml.getDocumentElement());

                for (int indice = 0; indice < partes.length; indice++) {
                    List<Element> correspondencias = new ArrayList<>();
                    for (Element elemento : nivel) {
                        String nome = elemento.getLocalName() == null ? elemento.getTagName() : elemento.getLocalName();
                        if (nome.equals(partes[indice])) {
                            correspondencias.add(elemento);
                        }
                    }
                    if (correspondencias.isEmpty()) {
                        return false;
                    }
                    if (indice < partes.length - 1) {
                        nivel = new ArrayList<>();
                        for (Element elemento : correspondencias) {
                            for (Node noFilho = elemento.getFirstChild(); noFilho != null; noFilho
                                    = noFilho.getNextSibling()) {
                                if (noFilho instanceof Element filho) {
                                    nivel.add(filho);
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
        return perfisDeExportacao;
    }

    public JsonNode find(String id) {
        for (JsonNode perfil : perfisDeExportacao) {
            if (perfil.path("id").asText().equals(id)) {
                return perfil;
            }
        }

        return null;
    }

    public JsonNode field(JsonNode profile, String path) {
        JsonNode valor = profile.path("fields").get(path);
        if (valor == null) {
            throw new IllegalArgumentException(
                    "Campo fora do contrato de exportacao: " + path + ". Valor nao exposto; lote nao sanitizado");
        }

        return valor;
    }

    public void jsonStructure(JsonNode value, JsonNode profile, String path, int depth) {
        if (depth > 100) {
            throw new IllegalArgumentException("JSON de exportacao excede profundidade100");
        }

        JsonNode recipiente = profile.path("containers").get(path);
        if (value.isObject()) {
            if (recipiente == null || !recipiente.asText().equals("object")) {
                throw new IllegalArgumentException("Objeto fora do contrato de exportacao");
            }

            var itemDoMapa = value.fields();
            while (itemDoMapa.hasNext()) {
                var campoDoObjeto = itemDoMapa.next();
                jsonStructure(campoDoObjeto.getValue(), profile, path.isEmpty() ? campoDoObjeto.getKey() : path + "."
                        + campoDoObjeto.getKey(), depth + 1);
            }
        } else if (value.isArray()) {
            if (recipiente == null || !recipiente.asText().equals("array")) {
                throw new IllegalArgumentException("Colecao fora do contrato de exportacao");
            }

            for (JsonNode noJson : value) {
                jsonStructure(noJson, profile, path + "[]", depth + 1);
            }
        } else if (!value.isNull() || recipiente == null) {
            field(profile, path);
        }
    }

    public void xmlStructure(Element node, JsonNode profile, String parent, int depth) {
        if (depth > 100) {
            throw new IllegalArgumentException("XML de exportacao excede profundidade100");
        }

        String nome = node.getLocalName() == null ? node.getTagName() : node.getLocalName(),
                caminho = parent.isEmpty() ? nome : parent + "." + nome;
        for (int indice = 0; indice < node.getAttributes().getLength(); indice++) {
            xmlAttribute(node, node.getAttributes().item(indice));
        }

        List<Element> filhos = new ArrayList<>();
        for (Node noFilho = node.getFirstChild(); noFilho != null; noFilho = noFilho.getNextSibling()) {
            if (noFilho instanceof Element elemento) {
                filhos.add(elemento);
            }
        }
        if (filhos.isEmpty()) {
            if (profile.path("containers").has(caminho) && node.getTextContent().isBlank()) {
                return;
            }
            field(profile, caminho);
        } else {
            if (!profile.path("containers").has(caminho)) {
                throw new IllegalArgumentException("Secao fora do contrato de exportacao");
            }

            for (Node noFilho = node.getFirstChild(); noFilho != null; noFilho = noFilho.getNextSibling()) {
                if ((noFilho.getNodeType() == Node.TEXT_NODE || noFilho.getNodeType() == Node.CDATA_SECTION_NODE)
                        && !noFilho.getTextContent().isBlank()) {
                    throw new IllegalArgumentException("Texto misturado fora do contrato");
                }
            }

            for (Element elemento : filhos) {
                xmlStructure(elemento, profile, caminho, depth + 1);
            }
        }
    }

    public List<String> candidates(String text, String format) {
        List<String> encontrado = new ArrayList<>();
        try {
            JsonNode json = format.equals("JSON")
                    ? Catalog.JSON.copy()
                            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                            .readTree(text)
                    : null;
            Document xml = format.equals("XML") ? parse(text) : null;
            if (json != null && (!json.isObject() || json.isEmpty())) {
                return encontrado;
            }

            for (JsonNode perfil : perfisDeExportacao) {
                if (perfil.path("format").asText().equals(format)) {
                    try {
                        if (!temCamposObrigatorios(perfil, json, xml)) {
                            continue;
                        }
                        if (json != null) {
                            jsonStructure(json, perfil, "", 0);
                        } else {
                            xmlStructure(xml.getDocumentElement(), perfil, "", 0);
                        }
                        encontrado.add(perfil.path("id").asText());
                    } catch (IllegalArgumentException ignorado) {
                    }
                }
            }
        } catch (Exception ignorado) {
        }

        return encontrado;
    }

    public static void xmlAttribute(Element element, Node attr) {
        String nome = attr.getNodeName();
        if (nome.equals("xmlns") || nome.startsWith("xmlns:")) {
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
        throw new IllegalArgumentException("Atributo XML sem politica: " + nome);
    }

    public static Document parse(String text) throws Exception {
        var fabricaXml = DocumentBuilderFactory.newInstance();
        fabricaXml.setNamespaceAware(true);
        fabricaXml.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        fabricaXml.setFeature("http://xml.org/sax/features/external-general-entities", false);
        fabricaXml.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        fabricaXml.setXIncludeAware(false);
        fabricaXml.setExpandEntityReferences(false);
        var construtorXml = fabricaXml.newDocumentBuilder();
        construtorXml.setErrorHandler(new org.xml.sax.helpers.DefaultHandler());
        return construtorXml.parse(new org.xml.sax.InputSource(new StringReader(text)));
    }
}
