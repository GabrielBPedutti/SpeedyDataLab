package br.com.speedyofficer.datalab.sanitization;

import java.io.StringReader;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Node;

/** Shared XML parsing and annotation checks for SOAP and export contracts. */
final class XmlPayloadReader {

    private XmlPayloadReader() {
    }

    static Document interpretar(String texto) throws Exception {
        var fabrica = DocumentBuilderFactory.newInstance();
        fabrica.setNamespaceAware(true);
        fabrica.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        fabrica.setFeature("http://xml.org/sax/features/external-general-entities", false);
        fabrica.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        fabrica.setXIncludeAware(false);
        fabrica.setExpandEntityReferences(false);
        var construtor = fabrica.newDocumentBuilder();
        construtor.setErrorHandler(new org.xml.sax.helpers.DefaultHandler());
        Document documento = construtor.parse(
                new org.xml.sax.InputSource(new StringReader(texto.startsWith("\uFEFF") ? texto.substring(1) : texto)));
        validarAnotacoes(documento);
        return documento;
    }

    private static void validarAnotacoes(Node no) {
        if (no.getNodeType() == Node.PROCESSING_INSTRUCTION_NODE) {
            throw new IllegalArgumentException("Processing instruction XML sem politica; revise ou exclua a entrada");
        }
        if (no.getNodeType() == Node.COMMENT_NODE && !no.getNodeValue().isBlank()
                && !ObservationPolicy.technical(no.getNodeValue().trim())) {
            throw new IllegalArgumentException("Comentario XML sem politica; revise ou exclua a entrada");
        }

        for (Node filho = no.getFirstChild(); filho != null; filho = filho.getNextSibling()) {
            validarAnotacoes(filho);
        }
    }
}
