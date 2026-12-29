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

import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.normalizarNome;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.obterPolitica;

/** Handles SOAP fields and nested XML without reserializing the source. */
final class XmlSanitizer {

    private final Catalog catalogoDeContratos;

    XmlSanitizer(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    String sanitizar(String texto, SanitizationContext contexto, int indice) throws Exception {
        Map<String, JsonNode> campos = new HashMap<>();
        for (JsonNode contratoJson : catalogoDeContratos.inventory().path("contracts")) {
            for (JsonNode campoCatalogo : contratoJson.path("fields")) {
                campos.put(normalizarNome(campoCatalogo.path("name").asText()), campoCatalogo);
            }
        }
        // Legacy SOAP uses the Delphi layout names rather than the Java property names.
        for (JsonNode campo : catalogoDeContratos.xmlFields()) {
            campos.putIfAbsent(normalizarNome(campo.path("name").asText()), campo);
        }

        for (JsonNode layout : catalogoDeContratos.layouts()) {
            for (JsonNode registro : layout.path("registros")) {
                for (JsonNode campo : registro.path("campos")) {
                    String nome = campo.path("nome").asText();
                    var metadados = Catalog.JSON.createObjectNode().put("name", nome);
                    campos.putIfAbsent(normalizarNome(nome), metadados);

                    for (JsonNode apelido : campo.path("aliases")) {
                        campos.putIfAbsent(normalizarNome(apelido.asText()), metadados);
                    }
                }
            }
        }

        Document documento = XmlPayloadReader.interpretar(texto);
        percorrerXml(documento.getDocumentElement(), campos, contexto, indice, "");
        if (!contexto.camposXmlDesconhecidos.isEmpty()) {
            throw new IllegalArgumentException("Elementos XML sem regra de sanitização no arquivo " + (indice + 1) + ": "
                    + String.join(", ", contexto.camposXmlDesconhecidos)
                    + ". Confira a versão do contrato XML. O lote não foi exportado.");
        }

        return contexto.finalizarXml(texto, documento);
    }

    private void percorrerXml(Element elemento, Map<String, JsonNode> campos, SanitizationContext contexto,
            int indice, String caminho)
            throws Exception {
        String nome = elemento.getLocalName() == null ? elemento.getTagName() : elemento.getLocalName();
        String alvo = caminho + nome;

        for (int primeiroValor = 0; primeiroValor < elemento.getAttributes().getLength(); primeiroValor++) {
            Node atributo = elemento.getAttributes().item(primeiroValor);
            ExportContracts.xmlAttribute(elemento, atributo);
        }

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
            for (Node noFilho = elemento.getFirstChild(); noFilho != null; noFilho = noFilho.getNextSibling()) {
                if ((noFilho.getNodeType() == Node.TEXT_NODE || noFilho.getNodeType() == Node.CDATA_SECTION_NODE)
                        && !noFilho.getTextContent().isBlank()) {
                    throw new IllegalArgumentException("Texto misturado sem politica de sanitizacao");
                }
            }

            for (Element filho : filhos) {
                percorrerXml(filho, campos, contexto, indice, alvo + ".");
            }
            return;
        }

        String texto = elemento.getTextContent();
        if (nome.equalsIgnoreCase("xmlEntrada") && texto.stripLeading().startsWith("<")) {
            Document interno = XmlPayloadReader.interpretar(texto);
            percorrerXml(interno.getDocumentElement(), campos, contexto, indice, alvo + ".");
            elemento.setTextContent(LiteralPatcher.xml(texto, interno));
            return;
        }

        JsonNode campoCatalogo = campos.get(normalizarNome(nome));
        if (campoCatalogo == null) {
            if (!texto.isBlank() && contexto.camposXmlDesconhecidos.size() < 100) {
                contexto.camposXmlDesconhecidos.add(alvo);
            }
            return;
        }

        String nomeCampo = campoCatalogo.path("name").asText(nome);
        String configurado = contexto.regrasSensiveis.action("XML", "SOAP-SA", null, nome, 0);
        if (configurado == null) {
            configurado = contexto.regrasSensiveis.action("XML", "SOAP-SA", null, nomeCampo, 0);
        }
        elemento.setTextContent(contexto.aplicarRegra(nomeCampo, texto, campoCatalogo.path("maxLength").asInt(0),
                indice, alvo,
                obterPolitica(nomeCampo), configurado));
    }
}
