package br.com.speedyofficer.datalab.scenario;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.catalog.PositionalVariants;
import br.com.speedyofficer.datalab.catalog.Record13Layouts;
import br.com.speedyofficer.datalab.files.MassaImporter;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.identity.TaxDocument;
import br.com.speedyofficer.datalab.payload.CoBrokerFields;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.charset.Charset;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static br.com.speedyofficer.datalab.scenario.ScenarioErrors.error;

final class ScenarioPayloadParser {

    record Value(String record, String name, String value, String key, JsonNode definition) {

        String normalized() {
            return Synthetic.normalized(name).replaceFirst("\\d+$", "");
        }
    }

    record Item(String product, String movement, String channel, String profile, String step, boolean returned,
            Map<String, Object> options, Map<String, Object> overrides, String previousPolicy) {
    }

    private final Catalog catalog;

    ScenarioPayloadParser(Catalog catalog) {
        this.catalog = catalog;
    }

    List<Item> parse(MassaImporter.FileOutput file, PayloadSource source, String hint) {
        String text = new String(Base64.getDecoder().decode(file.contentBase64()), Charset.forName(file.encoding()));
        String bom = text.startsWith("\uFEFF") ? "\uFEFF" : "";
        if (!bom.isEmpty()) {
            text = text.substring(1);
        }
        if (file.format().equals("BATCH")) {
            var envelopes = new ArrayList<Integer>();
            var headers = java.util.regex.Pattern.compile("(?m)^(?:HE|01)").matcher(text);
            while (headers.find()) {
                envelopes.add(headers.start());
            }
            if (envelopes.size() > 1) {
                var parsed = new ArrayList<Item>();
                for (int i = 0; i < envelopes.size(); i++) {
                    String part = bom + text.substring(envelopes.get(i),
                            i + 1 < envelopes.size() ? envelopes.get(i + 1) : text.length());
                    var child = new MassaImporter.FileOutput(file.name(), file.format(), file.encoding(),
                            file.contract(), file.layout(),
                            Base64.getEncoder().encodeToString(part.getBytes(Charset.forName(file.encoding()))));
                    var childSource = new PayloadSource(source.name(),
                            (source.step() == null ? "arquivo" : source.step()) + "-lote-" + (i + 1), source.movement(),
                            source.direction());
                    parsed.addAll(parse(child, childSource, hint));
                }
                return parsed;
            }
            List<String> lines = text.lines().toList();
            String root = file.layout().equals("santander-emissao-propostas") || file.layout().endsWith("-TProcesso")
                    || file.layout().contains("5177Apolice") ? "05"
                            : file.layout().endsWith("Parcela") ? "P2"
                                    : file.layout().endsWith("Comissao") ? "C4" : "CT";
            long count = lines.stream().filter(line -> line.startsWith(root)).count();
            if (count > 1) {
                long customers = lines.stream().filter(line -> line.startsWith("CL")).count();
                if (customers > 1 && customers != count) {
                    throw error("Agrupamento de segurados e apolices ambiguo");
                }
                String boundary = customers == count ? "CL" : root;
                var starts = new ArrayList<Integer>();
                var lineStarts = java.util.regex.Pattern.compile("(?m)^" + java.util.regex.Pattern.quote(boundary))
                        .matcher(text);
                while (lineStarts.find()) {
                    starts.add(lineStarts.start());
                }
                var parsed = new ArrayList<Item>();
                String header = bom + text.substring(0, starts.get(0));
                for (int i = 0; i < starts.size(); i++) {
                    String part = header
                            + text.substring(starts.get(i), i + 1 < starts.size() ? starts.get(i + 1) : text.length());
                    var child = new MassaImporter.FileOutput(file.name(), file.format(), file.encoding(),
                            file.contract(), file.layout(),
                            Base64.getEncoder().encodeToString(part.getBytes(Charset.forName(file.encoding()))));
                    var childSource = new PayloadSource(source.name(),
                            (source.step() == null
                                    ? (ScenarioNames.ordinal(source.name()) == null ? "arquivo"
                                            : "passo-" + ScenarioNames.ordinal(source.name()))
                                    : source.step()) + "-registro-" + (i + 1),
                            source.movement(), source.direction());
                    parsed.addAll(parse(child, childSource, hint));
                }
                return parsed;
            }
        }
        var values = new ArrayList<Value>();
        String product, movement, channel = file.format(), profile;
        boolean returned = false;
        try {
            if (channel.equals("JSON")) {
                String contract = switch (file.contract() == null ? "" : file.contract()) {
                    case "AC-PropostaRequest" -> "PropostaRequest";
                    case "ACHDI-CotacaoRequest" -> "CotacaoRequest";
                    default -> file.contract();
                };
                movement = switch (contract == null ? "" : contract) {
                    case "CotacaoRequest" -> "COTACAO";
                    case "PropostaRequest" -> "EMISSAO";
                    case "CrivoRequest" -> "CRIVO";
                    case "VistoriaRequest" -> "VISTORIA";
                    default -> throw error("Contrato JSON sem movimento de cenario");
                };
                JsonNode root = Catalog.JSON.readTree(text);
                jsonValues(root, contract, 0, values);
                product = requestProduct(value(values, "codigoseguradora"));
            } else if (channel.equals("XML")) {
                Document doc = ExportContracts.parse(text);
                Element root = doc.getDocumentElement();
                if (!local(root).equals("xmlEntrada")) {
                    var entries = doc.getElementsByTagNameNS("*", "xmlEntrada");
                    if (entries.getLength() != 1) {
                        throw error("XML sem proposta SA inequivoca");
                    }
                    Element entry = (Element) entries.item(0);
                    if (entry.getFirstChild() instanceof Element) {
                        root = entry;
                    } else {
                        root = ExportContracts.parse(entry.getTextContent()).getDocumentElement();
                    }
                }
                if (!local(root).equals("xmlEntrada")) {
                    throw error("Contrato XML sem movimento de cenario");
                }
                xmlValues(root, values);
                movement = "EMISSAO";
                product = "SA";
                if (!"0142".equals(pad(value(values, "codigoseguradora"), 4))) {
                    throw error("Seguradora do XML contradiz SA");
                }
            } else if (channel.equals("BATCH")) {
                JsonNode layout = catalog.layout(file.layout());
                product = layoutProduct(file.layout(), hint);
                returned = !file.layout().endsWith("-TProcesso")
                        && !file.layout().equals("santander-emissao-propostas");
                var counts = new HashMap<String, Integer>();
                int roots = 0;
                var personTypes = Record13Layouts.originalTypes(text);
                for (String line : text.lines().toList()) {
                    if (line.isBlank() || PositionalVariants.literalMarker(file.layout(), line)) {
                        continue;
                    }
                    if (line.length() < 2) {
                        throw error("Registro posicional incompleto");
                    }
                    String code = line.substring(0, 2);
                    int occurrence = counts.merge(code, 1, Integer::sum);
                    if (code.equals(returned && !product.equals("ACAllianz") ? "CT" : "05")) {
                        roots++;
                    }
                    JsonNode record = null;
                    for (JsonNode r : layout.path("registros")) {
                        if (r.path("codigo").asText().equals(code)) {
                            record = r;
                        }
                    }
                    if (record == null) {
                        throw error("Registro fora do layout");
                    }
                    record = code.equals("13") && Record13Layouts.supports(file.layout())
                            ? Record13Layouts.view(file.layout(),
                                    personTypes.getOrDefault(line.substring(2, 14), "UNKNOWN"), line)
                            : PositionalVariants.record(file.layout(), record, line);
                    for (JsonNode f : record.path("campos")) {
                        int from = f.path("inicio").asInt() - 1, to = f.path("fim").asInt();
                        if (to > line.length()) {
                            throw error("Registro menor que o layout");
                        }
                        String name = f.path("nome").asText();
                        values.add(new Value(code, name, line.substring(from, to).strip(),
                                "batch." + (returned ? "VOLTA" : "IDA") + "." + code + "." + name
                                        + (occurrence > 1 ? "[" + occurrence + "]" : ""),
                                f));
                    }
                }
                if (roots > 1) {
                    throw error("Arquivo com varias propostas/apolices exige separacao por passos");
                }
                String insurer = values.stream()
                        .filter(v -> v.normalized().contains("susep") || v.normalized().equals("codigodaseguradora")
                                || v.normalized().equals("codigoseguradora"))
                        .map(Value::value)
                        .filter(v -> !v.isBlank())
                        .findFirst()
                        .orElse("");
                if (!insurer.isBlank() && !pad(insurer, 4).equals(
                        Map.of("SA", "1589", "ACSA", "1589", "ACAllianz", "5177", "ACHDI", "6572").get(product))) {
                    throw error("Seguradora do arquivo contradiz o produto");
                }
                if (!returned) {
                    movement = "EMISSAO";
                } else if (file.layout().endsWith("PropostasRecusadas")) {
                    movement = "RECUSA";
                } else if (file.layout().endsWith("Parcela")) {
                    movement = "PARCELA";
                } else if (file.layout().endsWith("Comissao")) {
                    movement = "COMISSAO";
                } else if (file.layout().endsWith("ParcelaComissao")) {
                    movement = ScenarioNames.filenameMovement(source.name());
                    if (movement == null) {
                        throw error("Parcela/comissao sem identificacao inequivoca");
                    }
                } else {
                    String type = values.stream()
                            .filter(v -> v.normalized().startsWith("codigodotipodecontrato")
                                    || v.normalized().equals("tipocontrato")
                                    || v.normalized().equals("codigooperacaoorigem"))
                            .map(Value::value)
                            .findFirst()
                            .orElse("");
                    int code = integer(type);
                    movement = product.equals("SA") ? switch (code) {
                        case 1 -> "EMISSAO";
                        case 2 -> "RENOVACAO";
                        case 3, 6 -> "ENDOSSO";
                        case 5 -> "CANCELAMENTO";
                        default -> throw error("Tipo de contrato DOC SA desconhecido");
                    } : switch (code) {
                        case 1 -> "EMISSAO";
                        case 4 -> "ENDOSSO";
                        case 12 -> "CANCELAMENTO";
                        case 15 -> "RENOVACAO";
                        default -> throw error("Tipo de contrato desconhecido");
                    };
                }
            } else {
                throw error("Arquivo sem movimento de cenario");
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw error("Estrutura de movimento invalida");
        }
        if (source.movement() != null && !source.movement().equals(movement)) {
            throw error("Passo e conteudo indicam movimentos diferentes");
        }
        String filenameMovement = ScenarioNames.filenameMovement(source.name());
        if (filenameMovement != null && !filenameMovement.equals(movement)) {
            throw error("Nome e conteudo indicam movimentos diferentes");
        }
        var options = options(values, returned, product);
        if (returned && product.equals("SA") && movement.equals("EMISSAO") && options.containsKey("proposal")) {
            String proposal = pad(options.get("proposal").toString(), 12);
            options.put("proposal", proposal);
            // The SA positional parser only accepts proposals beginning with zero.
            // A DOC carrying a twelve-digit nonzero prefix can only be regenerated via XML.
            if (proposal.charAt(0) != '0') {
                channel = "XML";
            }
        }
        for (Value v : values) {
            if (List.of("dataatual", "datatransmissaoproposta").contains(v.normalized()) && !v.value().isBlank()) {
                options.put("__referenceDate", date(v.value()).toString());
                break;
            }
        }
        var coverages = values.stream()
                .filter(v -> v.normalized().contains("codigocobertura") || v.normalized().equals("codigodacobertura"))
                .filter(v -> !v.value().isBlank())
                .map(v -> integer(v.value()))
                .toList();
        profile = product.equals("SA") ? (coverages.contains(1) || coverages.contains(198) ? "CASCO" : "RCF")
                : "PADRAO";
        var overrides = new LinkedHashMap<String, Object>();
        var fields = new HashSet<String>();
        for (JsonNode f : catalog.generationFields(product, movement, channel)) {
            fields.add(f.path("key").asText());
        }
        for (Value v : values) {
            String n = v.normalized();
            if (controlled(n) && !CoBrokerFields.key(v.key()) || n.startsWith("tipoderegistro")
                    || n.equals("tiporegistro") || n.contains("filler") || n.equals("fill") || n.startsWith("ignorar")
                    || n.contains("sequencial") || n.contains("quantidade") && n.contains("registro")) {
                continue;
            }
            if (n.startsWith("data") && n.contains("vencimento")
                    && List.of("CR", "15", "PropostaParcelaRequest").contains(v.record())
                    && options.containsKey("startDate")) {
                int occurrence = v.key().startsWith("batch.") ? Integer.parseInt(index(v.key()))
                        : Integer.parseInt(v.key().split("\\.")[2]);
                if (date(v.value())
                        .equals(LocalDate.parse(options.get("startDate").toString()).plusMonths(occurrence - 1))) {
                    continue;
                }
            }
            String normalizedKey = v.key()
                    .replaceAll("\\[\\d+\\]$", "")
                    .replaceAll("(request\\.[^.]+\\.)\\d+\\.", "$1*.");
            if (!fields.contains(normalizedKey)) {
                throw error("Campo importado sem equivalente na geracao: " + v.name());
            }
            Object content = v.value();
            String positionalType = v.definition().path("tipo").asText();
            if (List.of("NUMERO", "DECIMAL").contains(positionalType) && v.value().matches("[0-9]+")) {
                boolean literalDomain = false;
                for (JsonNode allowed : v.definition().path("valoresPermitidos")) {
                    if (allowed.asText().equals(v.value())) {
                        literalDomain = true;
                    }
                }
                if (!literalDomain) {
                    content = v.value().replaceFirst("^0+(?!$)", "");
                }
            }
            String type = v.definition().path("type").asText();
            if (List.of("Long", "Integer", "Double", "BigDecimal").contains(type) && !v.value().isBlank()) {
                content = new java.math.BigDecimal(v.value());
            }
            overrides.put(v.key(), content);
        }
        collapseRepeated(overrides);
        String previous = values.stream()
                .filter(v -> List.of("numeroapoliceanterior", "apoliceanterior").contains(v.normalized()))
                .map(Value::value)
                .filter(v -> !v.isBlank() && !v.matches("0+"))
                .findFirst()
                .orElse("");
        if (!previous.isBlank()) {
            previous = fullPolicy(previous, options);
        }
        String step = source.step() == null ? (ScenarioNames.ordinal(source.name()) == null ? null
                : "passo-" + ScenarioNames.ordinal(source.name())) : source.step();
        var template = new LinkedHashMap<String, Object>();
        template.put("name", file.name());
        template.put("format", file.format());
        template.put("encoding", file.encoding());
        template.put("layout", file.layout());
        template.put("contract", file.contract());
        template.put("movement", movement);
        template.put("direction", source.direction() != null ? source.direction()
                : channel.equals("XML") ? "SOAP" : channel.equals("JSON") ? "JAVA" : returned ? "VOLTA" : "IDA");
        template.put("contentBase64", file.contentBase64());
        options.put("__sourceArtifacts", List.of(template));
        return List.of(new Item(product, movement, channel, profile, step, returned, options, overrides, previous));
    }

    private static void collapseRepeated(Map<String, Object> overrides) {
        var groups = new LinkedHashMap<String, List<String>>();
        for (String key : overrides.keySet()) {
            if (key.startsWith("batch.") || key.matches("request\\.[^.]+\\.\\d+\\..*")) {
                groups.computeIfAbsent(key.startsWith("batch.") ? key.replaceFirst("\\[\\d+\\]$", "")
                        : key.replaceFirst("(request\\.[^.]+\\.)\\d+\\.", "$1*."), unused -> new ArrayList<>())
                        .add(key);
            }
        }
        for (var group : groups.entrySet()) {
            if (group.getValue().size() > 1) {
                Object value = overrides.get(group.getValue().get(0));
                if (group.getValue().stream().allMatch(key -> Objects.equals(value, overrides.get(key)))) {
                    group.getValue().forEach(overrides::remove);
                    overrides.put(group.getKey(), value);
                }
            }
        }
    }

    private void jsonValues(JsonNode root, String contract, int index, List<Value> out) {
        for (JsonNode f : catalog.fields(contract)) {
            String name = f.path("name").asText();
            JsonNode value = root.get(name);
            if (value == null || value.isNull()) {
                continue;
            }
            if (name.equals("ListaParcelas") || name.equals("ListaCoberturas")) {
                String child = name.equals("ListaParcelas") ? "PropostaParcelaRequest" : "PropostaCoberturaRequest";
                int i = 0;
                for (JsonNode row : value) {
                    jsonValues(row, child, ++i, out);
                }
                continue;
            }
            if (value.isArray() && value.isEmpty()) {
                continue;
            }
            if (value.isContainerNode()) {
                throw error("Colecao sem mapeamento de cenario: " + name);
            }
            out.add(new Value(contract, name, value.asText(),
                    "request." + contract + "." + (index > 0 ? index + "." : "") + name, f));
        }
        if (contract.equals("PropostaRequest")) {
            for (String name : List.of("ListaParcelas", "ListaCoberturas")) {
                JsonNode array = root.path(name);
                if (!array.isMissingNode() && !array.isArray()) {
                    throw error("Colecao de proposta invalida");
                }
                String child = name.equals("ListaParcelas") ? "PropostaParcelaRequest" : "PropostaCoberturaRequest";
                int i = 0;
                for (JsonNode row : array) {
                    jsonValues(row, child, ++i, out);
                }
            }
        }
    }

    private void xmlValues(Element root, List<Value> out) {
        for (JsonNode field : catalog.xmlFields()) {
            if (CoBrokerFields.NAMES.contains(field.path("name").asText())) {
                String name = field.path("name").asText();
                NodeList nodes = root.getElementsByTagNameNS("*", name);
                if (nodes.getLength() > 1) {
                    throw error("Campo XML de corretor duplicado");
                }
                if (nodes.getLength() == 1) {
                    out.add(new Value("XML", name, nodes.item(0).getTextContent(), "xml." + name, field));
                }
            }
        }
        for (String contract : List.of("PropostaRequest", "PropostaParcelaRequest", "PropostaCoberturaRequest")) {
            String group = contract.equals("PropostaParcelaRequest") ? "registro15Parcelas"
                    : contract.equals("PropostaCoberturaRequest") ? "registro50Cobertura" : null;
            NodeList groups = group == null ? null : root.getElementsByTagNameNS("*", group);
            int count = groups == null ? 1 : groups.getLength();
            for (int i = 0; i < count; i++) {
                for (JsonNode f : catalog.fields(contract)) {
                    String name = f.path("name").asText();
                    if (f.path("type").asText().startsWith("List")) {
                        continue;
                    }
                    String tag = Character.toLowerCase(name.charAt(0)) + name.substring(1);
                    Element scope = groups == null ? root : (Element) groups.item(i);
                    NodeList nodes = scope.getElementsByTagNameNS("*", tag);
                    // Sanitizer already checks each message policy. Repeated messages remain in the literal template.
                    if (nodes.getLength() > 1
                            && Set.of("numeroItemSeguro90", "numeroSequenciaMensagem90", "textoMensagem90")
                                    .contains(tag)) {
                        for (int j = 0; j < nodes.getLength(); j++) {
                            if (!nodes.item(j).getParentNode().getNodeName().equals("registro90Mensagens")) {
                                throw error("Mensagem XML fora da estrutura");
                            }
                        }
                        continue;
                    }
                    if (nodes.getLength() > 1) {
                        throw error("Campo XML duplicado");
                    }
                    if (nodes.getLength() == 1) {
                        out.add(new Value(contract, name, nodes.item(0).getTextContent(),
                                "request." + contract + "." + (groups != null ? (i + 1) + "." : "") + name, f));
                    }
                }
            }
        }
        for (JsonNode field : catalog.xmlFields()) {
            String name = field.path("name").asText();
            if (!name.matches(".*\\d{2}$") || out.stream().anyMatch(value -> value.name().equalsIgnoreCase(name))) {
                continue;
            }
            NodeList nodes = root.getElementsByTagNameNS("*", name);
            if (nodes.getLength() == 1 && nodes.item(0).getChildNodes().getLength() <= 1) {
                out.add(new Value("XML", name, nodes.item(0).getTextContent(), "xml." + name, field));
            }
        }
    }

    private Map<String, Object> options(List<Value> values, boolean returned, String product) {
        var out = new LinkedHashMap<String, Object>();
        for (Value v : values) {
            String n = v.normalized(), raw = v.value();
            if (raw.isBlank()) {
                continue;
            }
            String key = null;
            if (n.equals("numeroproposta") || n.equals("numerodaproposta") || n.equals("codigodaproposta")) {
                key = "proposal";
            } else if (n.contains("sucursal")) {
                key = "branch";
            } else if (n.equals("carteira")) {
                key = "portfolio";
            } else if (n.equals("apolice") || n.equals("numeroapolice") || n.equals("numerodaapolice")) {
                key = "policyNumber";
            } else if (n.startsWith("tipopessoa") || n.equals("tipodepessoa") || n.equals("codigotipopessoa")) {
                key = "personType";
            } else if (n.contains("chassi") && !n.startsWith("indicador")) {
                key = "chassis";
            } else if (n.equals("placa") || n.equals("numeroplacaauto")) {
                key = "plate";
            } else if (n.contains("fipe")) {
                key = "fipe";
            } else if (n.contains("cep") && !n.contains("logradouro")) {
                key = "postalCode";
            } else if (n.contains("anomodelo")) {
                key = "modelYear";
            } else if ((n.contains("formapagamento") || n.contains("formadepagamento")) && !n.contains("descricao")) {
                key = "paymentCode";
            } else if (n.contains("numeroendosso") || n.equals("endosso") || n.contains("numerodeendosso")) {
                key = "endorsementNumber";
            } else if (n.contains("motivo") && n.contains("cancelamento")) {
                key = "cancelReason";
            } else if (n.contains("numeroparcela") && !v.record().equals("15") && !v.record().equals("CR")
                    && !v.record().equals("PropostaParcelaRequest")) {
                key = "parcelNumber";
            } else if (List.of("datanascimento", "datadenascimento", "datanascimentosegurado").contains(n)) {
                key = "birthDate";
            } else if (n.startsWith("data") && (n.contains("iniciovigencia") || n.contains("iniciodavigencia"))) {
                key = "startDate";
            } else if (n.startsWith("data")
                    && (n.contains("fimvigencia") || n.contains("finaldavigencia") || n.contains("terminovigencia"))) {
                key = "endDate";
            } else if (n.startsWith("data") && (n.contains("cancelamento") || n.contains("emissaoendosso"))) {
                key = "effectDate";
            } else if ((n.contains("valorpremioliquido") || n.equals("valordopremioliquido"))
                    && !List.of("15", "CR", "PropostaParcelaRequest").contains(v.record())) {
                key = "premiumCents";
            } else if (n.equals("quantidadeparcelas") || n.equals("numerodeparcelas")) {
                key = "installments";
            } else if (n.equals("percentualdecomissaocorretagem") || n.equals("percentualcomissaocalculopremio")
                    || n.equals("percentualcomissao") && v.record().equals("CotacaoRequest")) {
                key = "commissionBasisPoints";
            } else if (n.equals("danosmateriais")) {
                key = "materialLimitCents";
            } else if (n.equals("danoscorporais")) {
                key = "bodilyLimitCents";
            } else if (n.equals("numerocpfcgc") || n.equals("numerodocpfoucgc") || n.equals("cpfcnpjdocliente")
                    || n.equals("numerodocumento")) {
                key = "document";
            }
            if (key == null) {
                continue;
            }
            Object value = raw;
            if (key.equals("proposal") && raw.matches("[0-9]+")) {
                value = raw.replaceFirst("^0+(?!$)", "");
            }
            if (List.of("branch", "portfolio", "policyNumber").contains(key)) {
                value = pad(raw, key.equals("policyNumber") ? 6 : 3);
            } else if (key.endsWith("Cents") || List.of("installments", "commissionBasisPoints").contains(key)) {
                value = Long.parseLong(raw);
            } else if (key.endsWith("Date")) {
                if (raw.replace("/", "").replace("-", "").matches("0+")) {
                    continue;
                }
                value = date(raw).toString();
            } else if (key.equals("paymentCode")) {
                value = returned && product.equals("SA") && integer(raw) == 20 ? "06" : pad(raw, 2);
            } else if (key.equals("personType")) {
                if (raw.equalsIgnoreCase("F")) {
                    value = "1";
                } else if (raw.equalsIgnoreCase("J")) {
                    value = "2";
                } else {
                    int type = integer(raw);
                    value = type == 13 ? "1" : type == 14 ? "2" : String.valueOf(type);
                }
            } else if (key.equals("document")) {
                String person = values.stream()
                        .filter(field -> Set.of("tipopessoa", "tipodepessoa", "tipopessoasegurado", "codigotipopessoa")
                                .contains(field.normalized()))
                        .map(Value::value)
                        .filter(type -> !type.isBlank())
                        .findFirst()
                        .orElse("");
                String kind = Set.of("1", "13", "F").contains(person.toUpperCase(Locale.ROOT)) ? "CPF"
                        : Set.of("2", "14", "J").contains(person.toUpperCase(Locale.ROOT)) ? "CNPJ" : v.name();
                value = TaxDocument.parse(kind, raw).value();
            }
            if (key.equals("commissionBasisPoints") && n.equals("percentualcomissaocalculopremio")
                    && v.record().equals("PropostaRequest")) {
                value = new java.math.BigDecimal(raw)
                        .divide(java.math.BigDecimal.valueOf(1_000_000), 0, java.math.RoundingMode.HALF_UP)
                        .longValueExact();
            }
            out.putIfAbsent(key, value);
        }
        if (!out.containsKey("installments")) {
            long count = values.stream()
                    .filter(v -> v.record().equals("PropostaParcelaRequest")
                            && v.normalized().contains("numeroparcela"))
                    .count();
            if (count > 0) {
                out.put("installments", count);
            }
        }
        for (Value v : values) {
            if (v.normalized().contains("codigocobertura") || v.normalized().equals("codigodacobertura")) {
                if (v.value().isBlank()) {
                    continue;
                }
                int coverage = integer(v.value());
                String key = coverage == 2 || coverage == 203 ? "materialLimitCents"
                        : coverage == 3 || coverage == 204 ? "bodilyLimitCents" : null;
                if (key != null) {
                    String prefix = v.key().substring(0, v.key().lastIndexOf('.') + 1);
                    for (Value limit : values) {
                        if (limit.record().equals(v.record())
                                && (limit.normalized().contains("valorseguradocobertura")
                                        || limit.normalized().equals("valordaimportanciasegurada"))
                                && (limit.key().startsWith(prefix))
                                && (!v.key().startsWith("batch.") || index(v.key()).equals(index(limit.key())))) {
                            out.putIfAbsent(key, Long.parseLong(limit.value()));
                            break;
                        }
                    }
                }
            }
        }
        return out;
    }

    private boolean controlled(String n) {
        if (Set.of("danosmateriais", "danoscorporais").contains(n)) {
            return true;
        }
        if (n.contains("cpf") || n.contains("cnpj") || n.contains("cgc")) {
            return Set.of("numerocpfcgc", "numerodocpfoucgc", "cpfcnpjdocliente").contains(n);
        }
        if (n.contains("percentual") && n.contains("comissao")) {
            return Set.of("percentualcomissao", "percentualcomissaocalculopremio", "percentualdecomissaocorretagem")
                    .contains(n);
        }
        if (Set.of("numerodocumento", "codigotipopessoa").contains(n)) {
            return true;
        }
        return n.contains("proposta") && n.startsWith("numero") || n.equals("codigodaproposta")
                || n.contains("sucursal") || n.equals("carteira") || n.contains("apolice") && !n.contains("custo")
                || n.startsWith("tipo") && n.contains("pessoa") || n.contains("chassi") && !n.startsWith("indicador")
                || n.contains("placa") || n.contains("fipe") || n.contains("cep") || n.contains("anomodelo")
                || n.contains("formapagamento") || n.contains("formadepagamento")
                || n.contains("endosso") && n.contains("numero") || n.equals("endosso")
                || n.contains("motivo") && n.contains("cancelamento") || coreDate(n) || n.contains("valorpremio")
                || n.contains("valordopremio") || n.contains("valoriof") || n.equals("valordoiof")
                || n.contains("valortotalpremio") || n.contains("valortotalparcela") || n.contains("quantidadeparcelas")
                || n.equals("numerodeparcelas") || n.contains("numeroparcela") || n.contains("numerodaparcela")
                || n.contains("valordaprimeiraparcela") || n.contains("valordasdemaisparcelas")
                || n.equals("valordovencimento") || n.equals("valorliquido") || n.contains("valorseguradocobertura")
                || n.equals("valordaimportanciasegurada") || n.contains("codigocobertura")
                || n.equals("codigodacobertura") || n.startsWith("codigodotipodecontrato") || n.equals("tipocontrato")
                || n.equals("tipopacote") || n.contains("cpf") || n.contains("cnpj") || n.contains("cgc")
                || n.contains("percentual") && n.contains("comissao");
    }

    private boolean coreDate(String n) {
        return n.startsWith("data")
                && (n.contains("iniciovigencia") || n.contains("iniciodavigencia") || n.contains("fimvigencia")
                        || n.contains("finaldavigencia") || n.contains("terminovigencia")
                        || List.of("datanascimento", "datadenascimento", "datanascimentosegurado",
                                "datatransmissaoproposta", "dataatual").contains(n)
                        || n.contains("cancelamento") || n.contains("emissaoendosso"));
    }

    private static String index(String key) {
        var match = java.util.regex.Pattern.compile("\\[(\\d+)\\]$").matcher(key);
        return match.find() ? match.group(1) : "1";
    }

    private static String fullPolicy(String value, Map<String, Object> options) {
        if (value.matches("04\\.\\d{3}\\.\\d{3}\\.\\d{6}")) {
            return value;
        }
        String digits = value.replace(".", "");
        while (digits.length() > 14 && digits.startsWith("0")) {
            digits = digits.substring(1);
        }
        if (digits.length() == 14 && digits.startsWith("04")) {
            return "04." + digits.substring(2, 5) + "." + digits.substring(5, 8) + "." + digits.substring(8);
        }
        if (digits.matches("0*\\d{6}")) {
            return "04." + options.getOrDefault("branch", "001") + "." + options.getOrDefault("portfolio", "904") + "."
                    + pad(digits, 6);
        }
        throw error("Referencia de apolice invalida");
    }

    private static String layoutProduct(String layout, String hint) {
        for (String product : List.of("SA", "ACSA", "ACAllianz", "ACHDI")) {
            if (layout.startsWith(product + "-")) {
                return product;
            }
        }
        if (layout.startsWith("hdi-") || layout.equals("santander-emissao-propostas")) {
            return "SA";
        }
        throw error("Layout sem produto inequivoco");
    }

    private static String requestProduct(String value) {
        return switch (pad(value, 4)) {
            case "0142" -> "ACSA";
            case "0002" -> "ACAllianz";
            case "0046" -> "ACHDI";
            case "0107" -> "ACZurich";
            default -> throw error("Seguradora JSON desconhecida");
        };
    }

    private static String value(List<Value> values, String normalized) {
        return values.stream().filter(v -> v.normalized().equals(normalized)).map(Value::value).findFirst().orElse("");
    }

    private static String local(Element element) {
        return element.getLocalName() == null ? element.getTagName() : element.getLocalName();
    }

    private static int integer(String value) {
        try {
            return Integer.parseInt(value);
        } catch (Exception e) {
            throw error("Codigo numerico de movimento invalido");
        }
    }

    private static String pad(String value, int width) {
        if (value == null || !value.matches("\\d+")) {
            throw error("Identificador numerico invalido");
        }
        if (value.length() > width) {
            if (!value.substring(0, value.length() - width).matches("0+")) {
                throw error("Identificador excede tamanho");
            }
            value = value.substring(value.length() - width);
        }
        return "0".repeat(width - value.length()) + value;
    }

    private static LocalDate date(String value) {
        try {
            if (value.matches("\\d{8}")) {
                return LocalDate.parse(value,
                        DateTimeFormatter.ofPattern("ddMMuuuu").withResolverStyle(ResolverStyle.STRICT));
            }
            if (value.matches("\\d{2}/\\d{2}/\\d{4}")) {
                return LocalDate.parse(value,
                        DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT));
            }
            return LocalDate.parse(value.substring(0, 10));
        } catch (Exception e) {
            throw error("Data do movimento invalida");
        }
    }
}
