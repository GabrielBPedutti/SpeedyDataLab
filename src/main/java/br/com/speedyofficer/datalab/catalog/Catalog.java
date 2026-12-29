package br.com.speedyofficer.datalab.catalog;

import br.com.speedyofficer.datalab.identity.Synthetic;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

public final class Catalog {

    public static final ObjectMapper JSON = CatalogJson.JSON;
    private final JsonNode inventarioDoCatalogo, definicoesDeLayout;

    public Catalog() {
        try {
            inventarioDoCatalogo = carregar("/catalog/inventory.json");
            definicoesDeLayout = carregar("/catalog/layouts.json");
            RenewalDetails.corrigirLayouts(definicoesDeLayout);
        } catch (IOException excecao) {
            throw new IllegalStateException("Execute python scripts/inventory.py", excecao);
        }
    }

    private JsonNode carregar(String caminho) throws IOException {
        try (InputStream entrada = Catalog.class.getResourceAsStream(caminho)) {
            if (entrada == null) {
                throw new IOException("Catalogo ausente: " + caminho);
            }

            return JSON.readTree(entrada);
        }
    }

    public JsonNode inventory() {
        return inventarioDoCatalogo.deepCopy();
    }

    public JsonNode product(String id) {
        for (JsonNode produtoCatalogo : inventarioDoCatalogo.path("products")) {
            if (produtoCatalogo.path("id").asText().equals(id)) {
                return produtoCatalogo;
            }
        }
        throw new IllegalArgumentException("Produto desconhecido: " + id);
    }

    public JsonNode contract(String id) {
        for (JsonNode contratoCatalogo : inventarioDoCatalogo.path("contracts")) {
            if (contratoCatalogo.path("id").asText().equals(id)) {
                return contratoCatalogo;
            }
        }
        throw new IllegalArgumentException("Contrato desconhecido: " + id);
    }

    public JsonNode layout(String id) {
        for (JsonNode layoutCandidato : definicoesDeLayout.path("layouts")) {
            if (layoutCandidato.path("nome").asText().equals(id)) {
                return layoutCandidato;
            }
        }
        throw new IllegalArgumentException("Layout desconhecido: " + id);
    }

    public String layoutFor(String product, String movement, String direction) {
        if (direction.equals("IDA")) {
            String chave = product + "-TProcesso";
            for (JsonNode layoutCandidato : definicoesDeLayout.path("layouts")) {
                if (layoutCandidato.path("nome").asText().equals(chave)) {
                    return chave;
                }
            }

            return "santander-emissao-propostas";
        }

        String classe = product.equals("SA") ? "TProcessamentoTipado1589"
                : product.equals("ACAllianz") ? "TProcessamentoTipado5177" : "TProcessamentoTipado6572";
        String sufixo = switch (movement) {
            case "PARCELA", "COMISSAO" ->
                product.equals("ACAllianz") ? "ParcelaComissao" : movement.equals("PARCELA") ? "Parcela" : "Comissao";
            case "RECUSA" -> "PropostasRecusadas";
            default -> "Apolice";
        };
        return product + "-" + classe + sufixo;
    }

    public JsonNode domains() {
        return inventarioDoCatalogo.path("domains");
    }

    public JsonNode layouts() {
        return definicoesDeLayout.path("layouts").deepCopy();
    }

    public JsonNode xmlFields() {
        try {
            return carregar("/catalog/xml-sa-fields.json").path("fields");
        } catch (IOException excecao) {
            throw new IllegalStateException("Contrato XML SA ausente", excecao);
        }
    }

    public List<JsonNode> fields(String contract) {
        List<JsonNode> saida = new ArrayList<>();
        contract(contract).path("fields").forEach(saida::add);
        return saida;
    }

    public JsonNode generationFields(String product, String movement, String channel) {
        JsonNode produtoCatalogo = product(product);
        if (!contemValor(produtoCatalogo.path("movements"), movement)
                || !contemValor(produtoCatalogo.path("channels"), channel)) {
            throw new IllegalArgumentException("Movimento ou canal indisponivel");
        }

        var saida = JSON.createArrayNode();
        if (channel.equals("JSON") || channel.equals("XML")) {
            String raiz = switch (movement) {
                case "COTACAO" -> "CotacaoRequest";
                case "CRIVO" -> "CrivoRequest";
                case "VISTORIA" -> "VistoriaRequest";
                default -> "PropostaRequest";
            };

            for (String identificador : raiz.equals("PropostaRequest")
                    ? List.of(raiz, "PropostaParcelaRequest", "PropostaCoberturaRequest")
                    : List.of(raiz)) {
                for (JsonNode campoCatalogo : fields(identificador)) {
                    var item = campoCatalogo.deepCopy();
                    var objetoJson = (com.fasterxml.jackson.databind.node.ObjectNode) item;
                    boolean colecao = !identificador.equals(raiz);
                    objetoJson.put("key", "request." + identificador + "." + (colecao ? "*." : "")
                            + campoCatalogo.path("name").asText());
                    objetoJson.put("group", colecao ? identificador : "Passo 01 · " + raiz);
                    objetoJson.put("label", campoCatalogo.path("name").asText());
                    objetoJson.put("collection", colecao);
                    saida.add(objetoJson);
                }
            }
        }
        if (!channel.equals("JSON") || movement.equals("EMISSAO") && !product.equals("ACZurich")) {
            List<String> direcoes = movement.equals("EMISSAO") && channel.equals("BATCH") ? List.of("IDA", "VOLTA")
                    : List.of("VOLTA");
            for (String direcao : direcoes) {
                String identificador = layoutFor(product, movement, direcao);
                for (JsonNode registroCatalogo : layout(identificador).path("registros")) {
                    for (JsonNode campoCatalogo : registroCatalogo.path("codigo").asText().equals("13")
                            && Record13Layouts.supports(identificador)
                            ? Record13Layouts.obterCampos(identificador)
                            : registroCatalogo.path("campos")) {
                        var objetoJson = JSON.createObjectNode();
                        objetoJson.put("key",
                                "batch." + direcao + "." + registroCatalogo.path("codigo").asText() + "."
                                        + campoCatalogo.path("nome").asText());
                        objetoJson.put("group", (direcao.equals("IDA") ? "Passo 01 · " : "Passo 02 / movimento · ")
                                + identificador
                                + " · " + registroCatalogo.path("codigo").asText());
                        objetoJson.put("label", campoCatalogo.path("aliases").isEmpty()
                                ? campoCatalogo.path("nome").asText()
                                : campoCatalogo.path("aliases").get(0).asText());
                        objetoJson.put("type", campoCatalogo.path("tipo").asText());
                        objetoJson.put("maxLength", campoCatalogo.path("fim").asInt() - campoCatalogo.path("inicio").asInt() + 1);

                        for (String chave : List.of("policy", "required", "format", "source")) {
                            objetoJson.set(chave, campoCatalogo.path(chave));
                        }
                        objetoJson.set("allowedValues", campoCatalogo.path("valoresPermitidos"));
                        saida.add(objetoJson);
                        if (product.equals("SA") && direcao.equals("VOLTA")) {
                            String campo = Synthetic.normalized(campoCatalogo.path("nome").asText());
                            if (registroCatalogo.path("codigo").asText().equals("HE") && campo.contains("susep")) {
                                objetoJson.put("required", true);
                                objetoJson.put("policy", "DERIVED");
                                objetoJson.put("rule",
                                        "Parser V4: SUSEP1589 nas posicoes11-20, 10 digitos com zeros a esquerda.");
                            }
                            if (registroCatalogo.path("codigo").asText().equals("CT")
                                    && campo.startsWith("codigodotipodecontrato")) {
                                objetoJson.put("required", true);
                                objetoJson.put("policy", "OPERATOR");
                                objetoJson.set("allowedValues", JSON.valueToTree(List.of("01", "02", "03", "05", "06")));
                                objetoJson.put("rule",
                                        "Contrato DOC SA:01 emissao,02 renovacao,03 endosso,05 cancelamento,06 endosso sem movimento. Dominio distinto do pedido IDA.");
                            }
                        }
                        if (product.equals("SA") && direcao.equals("IDA")
                                && List.of("06", "15").contains(registroCatalogo.path("codigo").asText())
                                && campoCatalogo.path("nome").asText().equals("codigoFormaPagamento")) {
                            objetoJson.put("required", true);
                            objetoJson.put("maxLength", 2);
                            objetoJson.put("policy", "OPERATOR");
                            objetoJson.set("allowedValues", JSON.valueToTree(List.of("02", "05", "06")));
                            objetoJson.put("rule",
                                    "SA batch:02 debito,05 boleto,06 financiamento. Depara Santander->MCS:2/5/20. Proposta e parcelas devem concordar; default05.");
                        }
                        if (product.equals("SA") && direcao.equals("IDA")
                                && registroCatalogo.path("codigo").asText().equals("05")
                                && campoCatalogo.path("nome").asText().equals("codigoCanalVenda")) {
                            objetoJson.put("required", true);
                            objetoJson.put("maxLength", 3);
                            objetoJson.put("policy", "OPERATOR");

                            for (JsonNode campoContrato : fields("PropostaRequest")) {
                                if (campoContrato.path("name").asText().equals("CodigoCanalVenda05")) {
                                    objetoJson.set("allowedValues", campoContrato.path("allowedValues"));
                                }
                            }
                            objetoJson.put("rule",
                                    "Canal com 3 digitos do dominio CanalDeVenda; SP_SPD_GravaProposta exige cadastro por Sistema. Default SA financiado:936 (SITE). Cadastro SQL depende do ambiente.");
                        }
                    }
                }
            }
        }
        if (channel.equals("XML") && movement.equals("EMISSAO")) {
            for (JsonNode campoCatalogo : xmlFields()) {
                if (!campoCatalogo.path("name").asText().matches(".*\\d{2}$")) {
                    continue;
                }

                var noJson = campoCatalogo.deepCopy();
                var objeto = (com.fasterxml.jackson.databind.node.ObjectNode) noJson;
                objeto.put("key", "xml." + campoCatalogo.path("name").asText());
                objeto.put("group", "Passo 01 · XML SA");
                objeto.put("label", campoCatalogo.path("name").asText());
                objeto.put("type", "String");
                saida.add(objeto);
            }
        }

        return saida;
    }

    private boolean contemValor(JsonNode vetor, String valor) {
        for (JsonNode noJson : vetor) {
            if (noJson.asText().equals(valor)) {
                return true;
            }
        }

        return false;
    }

    public String hash() {
        try {
            return Synthetic.hash(JSON.writeValueAsBytes(inventarioDoCatalogo));
        } catch (IOException excecao) {
            throw new IllegalStateException(excecao);
        }
    }
}
