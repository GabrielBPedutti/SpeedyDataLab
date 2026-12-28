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
    private final JsonNode inventory, layouts;

    public Catalog() {
        try {
            inventory = load("/catalog/inventory.json");
            layouts = load("/catalog/layouts.json");
            RenewalDetails.correctLayouts(layouts);
        } catch (IOException e) {
            throw new IllegalStateException("Execute python scripts/inventory.py", e);
        }
    }

    private JsonNode load(String path) throws IOException {
        try (InputStream in = Catalog.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IOException("Catalogo ausente: " + path);
            }
            return JSON.readTree(in);
        }
    }

    public JsonNode inventory() {
        return inventory.deepCopy();
    }

    public JsonNode product(String id) {
        for (JsonNode p : inventory.path("products")) {
            if (p.path("id").asText().equals(id)) {
                return p;
            }
        }
        throw new IllegalArgumentException("Produto desconhecido: " + id);
    }

    public JsonNode contract(String id) {
        for (JsonNode c : inventory.path("contracts")) {
            if (c.path("id").asText().equals(id)) {
                return c;
            }
        }
        throw new IllegalArgumentException("Contrato desconhecido: " + id);
    }

    public JsonNode layout(String id) {
        for (JsonNode l : layouts.path("layouts")) {
            if (l.path("nome").asText().equals(id)) {
                return l;
            }
        }
        throw new IllegalArgumentException("Layout desconhecido: " + id);
    }

    public String layoutFor(String product, String movement, String direction) {
        if (direction.equals("IDA")) {
            String key = product + "-TProcesso";
            for (JsonNode l : layouts.path("layouts")) {
                if (l.path("nome").asText().equals(key)) {
                    return key;
                }
            }
            return "santander-emissao-propostas";
        }
        String clazz = product.equals("SA") ? "TProcessamentoTipado1589"
                : product.equals("ACAllianz") ? "TProcessamentoTipado5177" : "TProcessamentoTipado6572";
        String suffix = switch (movement) {
            case "PARCELA", "COMISSAO" ->
                product.equals("ACAllianz") ? "ParcelaComissao" : movement.equals("PARCELA") ? "Parcela" : "Comissao";
            case "RECUSA" -> "PropostasRecusadas";
            default -> "Apolice";
        };
        return product + "-" + clazz + suffix;
    }

    public JsonNode domains() {
        return inventory.path("domains");
    }

    public JsonNode layouts() {
        return layouts.path("layouts").deepCopy();
    }

    public JsonNode xmlFields() {
        try {
            return load("/catalog/xml-sa-fields.json").path("fields");
        } catch (IOException e) {
            throw new IllegalStateException("Contrato XML SA ausente", e);
        }
    }

    public List<JsonNode> fields(String contract) {
        List<JsonNode> out = new ArrayList<>();
        contract(contract).path("fields").forEach(out::add);
        return out;
    }

    public JsonNode generationFields(String product, String movement, String channel) {
        JsonNode p = product(product);
        if (!has(p.path("movements"), movement) || !has(p.path("channels"), channel)) {
            throw new IllegalArgumentException("Movimento ou canal indisponivel");
        }
        var out = JSON.createArrayNode();
        if (channel.equals("JSON") || channel.equals("XML")) {
            String root = switch (movement) {
                case "COTACAO" -> "CotacaoRequest";
                case "CRIVO" -> "CrivoRequest";
                case "VISTORIA" -> "VistoriaRequest";
                default -> "PropostaRequest";
            };
            for (String id : root.equals("PropostaRequest")
                    ? List.of(root, "PropostaParcelaRequest", "PropostaCoberturaRequest")
                    : List.of(root)) {
                for (JsonNode f : fields(id)) {
                    var item = f.deepCopy();
                    var o = (com.fasterxml.jackson.databind.node.ObjectNode) item;
                    boolean collection = !id.equals(root);
                    o.put("key", "request." + id + "." + (collection ? "*." : "") + f.path("name").asText());
                    o.put("group", collection ? id : "Passo 01 · " + root);
                    o.put("label", f.path("name").asText());
                    o.put("collection", collection);
                    out.add(o);
                }
            }
        }
        if (!channel.equals("JSON") || movement.equals("EMISSAO") && !product.equals("ACZurich")) {
            List<String> directions = movement.equals("EMISSAO") && channel.equals("BATCH") ? List.of("IDA", "VOLTA")
                    : List.of("VOLTA");
            for (String direction : directions) {
                String id = layoutFor(product, movement, direction);
                for (JsonNode r : layout(id).path("registros")) {
                    for (JsonNode f : r.path("codigo").asText().equals("13") && Record13Layouts.supports(id)
                            ? Record13Layouts.fields(id)
                            : r.path("campos")) {
                        var o = JSON.createObjectNode();
                        o.put("key",
                                "batch." + direction + "." + r.path("codigo").asText() + "." + f.path("nome").asText());
                        o.put("group", (direction.equals("IDA") ? "Passo 01 · " : "Passo 02 / movimento · ") + id
                                + " · " + r.path("codigo").asText());
                        o.put("label", f.path("aliases").isEmpty() ? f.path("nome").asText()
                                : f.path("aliases").get(0).asText());
                        o.put("type", f.path("tipo").asText());
                        o.put("maxLength", f.path("fim").asInt() - f.path("inicio").asInt() + 1);
                        for (String key : List.of("policy", "required", "format", "source")) {
                            o.set(key, f.path(key));
                        }
                        o.set("allowedValues", f.path("valoresPermitidos"));
                        out.add(o);
                        if (product.equals("SA") && direction.equals("VOLTA")) {
                            String field = Synthetic.normalized(f.path("nome").asText());
                            if (r.path("codigo").asText().equals("HE") && field.contains("susep")) {
                                o.put("required", true);
                                o.put("policy", "DERIVED");
                                o.put("rule",
                                        "Parser V4: SUSEP1589 nas posicoes11-20, 10 digitos com zeros a esquerda.");
                            }
                            if (r.path("codigo").asText().equals("CT") && field.startsWith("codigodotipodecontrato")) {
                                o.put("required", true);
                                o.put("policy", "OPERATOR");
                                o.set("allowedValues", JSON.valueToTree(List.of("01", "02", "03", "05", "06")));
                                o.put("rule",
                                        "Contrato DOC SA:01 emissao,02 renovacao,03 endosso,05 cancelamento,06 endosso sem movimento. Dominio distinto do pedido IDA.");
                            }
                        }
                        if (product.equals("SA") && direction.equals("IDA")
                                && List.of("06", "15").contains(r.path("codigo").asText())
                                && f.path("nome").asText().equals("codigoFormaPagamento")) {
                            o.put("required", true);
                            o.put("maxLength", 2);
                            o.put("policy", "OPERATOR");
                            o.set("allowedValues", JSON.valueToTree(List.of("02", "05", "06")));
                            o.put("rule",
                                    "SA batch:02 debito,05 boleto,06 financiamento. Depara Santander->MCS:2/5/20. Proposta e parcelas devem concordar; default05.");
                        }
                        if (product.equals("SA") && direction.equals("IDA") && r.path("codigo").asText().equals("05")
                                && f.path("nome").asText().equals("codigoCanalVenda")) {
                            o.put("required", true);
                            o.put("maxLength", 3);
                            o.put("policy", "OPERATOR");
                            for (JsonNode contractField : fields("PropostaRequest")) {
                                if (contractField.path("name").asText().equals("CodigoCanalVenda05")) {
                                    o.set("allowedValues", contractField.path("allowedValues"));
                                }
                            }
                            o.put("rule",
                                    "Canal com 3 digitos do dominio CanalDeVenda; SP_SPD_GravaProposta exige cadastro por Sistema. Default SA financiado:936 (SITE). Cadastro SQL depende do ambiente.");
                        }
                    }
                }
            }
        }
        if (channel.equals("XML") && movement.equals("EMISSAO")) {
            for (JsonNode f : xmlFields()) {
                if (!f.path("name").asText().matches(".*\\d{2}$")) {
                    continue;
                }
                var o = f.deepCopy();
                var obj = (com.fasterxml.jackson.databind.node.ObjectNode) o;
                obj.put("key", "xml." + f.path("name").asText());
                obj.put("group", "Passo 01 · XML SA");
                obj.put("label", f.path("name").asText());
                obj.put("type", "String");
                out.add(obj);
            }
        }
        return out;
    }

    private boolean has(JsonNode array, String value) {
        for (JsonNode n : array) {
            if (n.asText().equals(value)) {
                return true;
            }
        }
        return false;
    }

    public String hash() {
        try {
            return Synthetic.hash(JSON.writeValueAsBytes(inventory));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
