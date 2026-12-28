package br.com.speedyofficer.datalab.sanitization;

import java.io.StringReader;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Node;

/** Shared XML parsing and annotation checks for SOAP and export contracts. */
final class XmlPayloadReader {

    private XmlPayloadReader() {
    }

    static Document parse(String text) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        var builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler());
        Document doc = builder.parse(
                new org.xml.sax.InputSource(new StringReader(text.startsWith("\uFEFF") ? text.substring(1) : text)));
        validateAnnotations(doc);
        return doc;
    }

    private static void validateAnnotations(Node node) {
        if (node.getNodeType() == Node.PROCESSING_INSTRUCTION_NODE) {
            throw new IllegalArgumentException("Processing instruction XML sem politica; revise ou exclua a entrada");
        }
        if (node.getNodeType() == Node.COMMENT_NODE && !node.getNodeValue().isBlank()
                && !ObservationPolicy.technical(node.getNodeValue().trim())) {
            throw new IllegalArgumentException("Comentario XML sem politica; revise ou exclua a entrada");
        }
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            validateAnnotations(child);
        }
    }
}
