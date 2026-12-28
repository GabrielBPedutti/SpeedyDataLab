package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.catalog.PositionalVariants;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.payload.CoBrokerFields;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import static br.com.speedyofficer.datalab.generation.ImportedValues.error;
import static br.com.speedyofficer.datalab.generation.ImportedValues.map;
import static br.com.speedyofficer.datalab.generation.ImportedValues.normal;
import static br.com.speedyofficer.datalab.generation.ImportedValues.text;
import static br.com.speedyofficer.datalab.generation.ImportedValues.union;
import static br.com.speedyofficer.datalab.model.Model.MovementSpec;

/** Validates and applies edits to the original XML, JSON and positional data. */
final class ImportedArtifactEditor {

    private final Catalog catalog;

    ImportedArtifactEditor(Catalog catalog) {
        this.catalog = catalog;
    }

    byte[] edit(byte[] bytes, Charset charset, String format, Map<String, Object> template, Map<String, Object> options,
            Map<String, Object> baseline, Set<String> changed, Set<String> handled) {
        try {
            options = new LinkedHashMap<>(options);
            String source = charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            String result = switch (format) {
                case "XML" -> xml(source, options, baseline, changed, handled);
                case "JSON" -> json(source, options, baseline, changed, handled);
                case "BATCH" -> batch(source, text(template, "layout"), options, baseline, changed, handled);
                default -> throw error("Formato importado sem edicao");
            };
            ByteBuffer encoded = charset.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(result));
            byte[] out = new byte[encoded.remaining()];
            encoded.get(out);
            return out;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw error("Nao foi possivel editar os intervalos da massa importada");
        }
    }

    private String xml(String original, Map<String, Object> options, Map<String, Object> baseline, Set<String> changed,
            Set<String> handled) throws Exception {
        Document document = ExportContracts.parse(original.startsWith("\uFEFF") ? original.substring(1) : original);
        NodeList entries = document.getElementsByTagNameNS("*", "xmlEntrada");
        if (!"xmlEntrada".equals(document.getDocumentElement().getLocalName()) && entries.getLength() == 1) {
            Element entry = (Element) entries.item(0);
            if (entry.getFirstChild() instanceof Element) {
                throw error("XML composto sem mapeamento de edicao");
            }
            String inner = xml(entry.getTextContent(), options, baseline, changed, handled);
            return soapLeaf(original, entry.getTextContent(), inner);
        }
        String source = brokerXml(original, map(options.get("__coBrokerEdits")));
        document = ExportContracts.parse(source.startsWith("\uFEFF") ? source.substring(1) : source);
        if (changed.contains("installments")) {
            var rows = Pattern.compile("(?s)<registro15Parcelas(?:\\s[^>]*)?>.*?</registro15Parcelas>").matcher(source);
            var matches = new ArrayList<String>();
            int start = -1, end = -1;
            while (rows.find()) {
                if (start < 0) {
                    start = rows.start();
                }
                end = rows.end();
                matches.add(rows.group());
            }
            if (matches.isEmpty()) {
                throw error("Parcelas XML sem estrutura revisada");
            }
            int count = integer(options, "installments");
            String separator = source.substring(start, end).contains("\r\n") ? "\r\n" : "";
            var rebuilt = new ArrayList<String>();
            for (int i = 0; i < count; i++) {
                rebuilt.add(editXmlRow(matches.get(Math.min(i, matches.size() - 1)), options, i + 1));
            }
            source = LiteralPatcher.apply(source,
                    List.of(new LiteralPatcher.Patch(start, end, String.join(separator, rebuilt))));
            document = ExportContracts.parse(source.startsWith("\uFEFF") ? source.substring(1) : source);
        }
        NodeList nodes = document.getElementsByTagName("*");
        var weights = new ArrayList<Long>();
        for (int i = 0; i < nodes.getLength(); i++) {
            Element e = (Element) nodes.item(i);
            String name = normalized(e.getLocalName() == null ? e.getTagName() : e.getLocalName());
            if (ancestor(e, "registro50Cobertura") && coveragePremium(name)) {
                weights.add(Long.parseLong(e.getTextContent()));
            }
        }
        prepareCoverage(options, changed, weights);
        int installment = 0;
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            if (element.getFirstChild() instanceof Element) {
                continue;
            }
            String name = normalized(element.getLocalName() == null ? element.getTagName() : element.getLocalName());
            boolean parcel = ancestor(element, "registro15Parcelas"),
                    coverage = ancestor(element, "registro50Cobertura");
            if (name.equals("numeroparcelaproposta")) {
                installment++;
            }
            String value = replacement(name, element.getTextContent(), options, baseline, changed, parcel, coverage,
                    Math.max(1, installment), handled);
            if (value != null) {
                element.setTextContent(value);
            }
        }
        return LiteralPatcher.xml(source, document);
    }

    Map<String, Object> changedBrokerOverrides(MovementSpec item) {
        if (!item.options().containsKey("__sourceOverrides")) {
            return Map.of();
        }
        var before = normalizedMap(map(item.options().get("__sourceOverrides")));
        var after = normalizedMap(item.overrides());
        var edits = new LinkedHashMap<String, Object>();
        for (String key : union(before.keySet(), after.keySet())) {
            if (!Objects.equals(before.get(key), after.get(key))) {
                if (!CoBrokerFields.key(key)) {
                    throw error("Edicao avancada da massa importada ainda sem mapeamento literal");
                }
                String value = after.containsKey(key) ? String.valueOf(after.get(key)) : "";
                if (!value.isEmpty() && key.startsWith("xml.percentual") && !value.matches("[0-9]+")) {
                    throw error("Percentual de co-corretor exige valor na escala do XML: " + key);
                }
                edits.put(key.substring(4), value);
            }
        }
        return edits;
    }

    private String brokerXml(String source, Map<String, Object> edits) throws Exception {
        for (var edit : edits.entrySet()) {
            String name = edit.getKey(), value = edit.getValue().toString();
            Document doc = ExportContracts.parse(source.startsWith("\uFEFF") ? source.substring(1) : source);
            NodeList nodes = doc.getElementsByTagNameNS("*", name);
            if (nodes.getLength() > 1) {
                throw error("Campo XML de corretor duplicado");
            }
            var field = Pattern.compile("(?s)<(" + Pattern.quote(name) + ")(?:\\s[^>]*)?(?:/\\s*>|>.*?</\\1\\s*>)")
                    .matcher(source);
            String escaped = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            String tag = "<" + name + ">" + escaped + "</" + name + ">";
            if (nodes.getLength() == 1) {
                if (!ancestor((Element) nodes.item(0), "registro28CoCorretorAssemelhado") || !field.find()) {
                    throw error("Campo de corretor fora do registro28");
                }
                int start = field.start(), end = field.end();
                String raw = field.group();
                if (field.find()) {
                    throw error("Intervalo de corretor ambiguo");
                }
                if (raw.matches("(?s).*?/\\s*>")) {
                    String expanded = raw.substring(0, raw.lastIndexOf('/')) + ">" + escaped + "</" + name + ">";
                    source = LiteralPatcher.apply(source, List.of(new LiteralPatcher.Patch(start, end, expanded)));
                } else {
                    nodes.item(0).setTextContent(value);
                    source = LiteralPatcher.xml(source, doc);
                }
            } else if (!value.isEmpty()) {
                NodeList groups = doc.getElementsByTagNameNS("*", "registro28CoCorretorAssemelhado");
                if (groups.getLength() > 1) {
                    throw error("Registro28 duplicado");
                }
                var group = Pattern.compile(
                        "(?s)<registro28CoCorretorAssemelhado(?:\\s[^>]*)?(?:/\\s*>|>.*?</registro28CoCorretorAssemelhado\\s*>)")
                        .matcher(source);
                if (groups.getLength() == 1) {
                    if (!group.find()) {
                        throw error("Registro28 sem intervalo literal");
                    }
                    String raw = group.group();
                    if (raw.matches("(?s).*?/\\s*>")) {
                        String next = raw.substring(0, raw.lastIndexOf('/')) + ">" + tag
                                + "</registro28CoCorretorAssemelhado>";
                        source = LiteralPatcher.apply(source,
                                List.of(new LiteralPatcher.Patch(group.start(), group.end(), next)));
                    } else {
                        int end = group.start() + raw.lastIndexOf("</registro28CoCorretorAssemelhado");
                        source = LiteralPatcher.apply(source, List.of(new LiteralPatcher.Patch(end, end, tag)));
                    }
                } else {
                    if (!"xmlEntrada".equals(doc.getDocumentElement().getTagName())) {
                        throw error("Raiz XML sem intervalo para corretor");
                    }
                    int end = source.lastIndexOf("</xmlEntrada>");
                    if (end < 0) {
                        throw error("Raiz XML sem fechamento");
                    }
                    source = LiteralPatcher.apply(source, List.of(new LiteralPatcher.Patch(end, end,
                            "<registro28CoCorretorAssemelhado>" + tag + "</registro28CoCorretorAssemelhado>")));
                }
            }
        }
        return source;
    }

    private String editXmlRow(String source, Map<String, Object> options, int number) throws Exception {
        Document doc = ExportContracts.parse(source.startsWith("\uFEFF") ? source.substring(1) : source);
        NodeList nodes = doc.getElementsByTagName("*");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element e = (Element) nodes.item(i);
            if (e.getFirstChild() instanceof Element) {
                continue;
            }
            String n = normalized(e.getTagName());
            String value = installmentValue(n, options, number, e.getTextContent());
            if (value != null) {
                e.setTextContent(value);
            }
        }
        return LiteralPatcher.xml(source, doc);
    }

    private static String soapLeaf(String source, String before, String after) {
        var matcher = Pattern.compile(
                "(?s)<(?:[A-Za-z_][\\w.-]*:)?xmlEntrada(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z_][\\w.-]*:)?xmlEntrada\\s*>")
                .matcher(source);
        if (!matcher.find() || matcher.find()) {
            throw error("Folha SOAP sem intervalo inequivoco");
        }
        matcher.reset();
        matcher.find();
        String raw = matcher.group(1);
        int base = matcher.start(1);
        if (raw.contains("<")) {
            throw error("Folha SOAP composta exige politica literal");
        }
        var offsets = new ArrayList<Integer>();
        var decoded = new StringBuilder();
        for (int i = 0; i < raw.length();) {
            int start = i;
            char c = raw.charAt(i++);
            String value;
            if (c == '&') {
                int end = raw.indexOf(';', i);
                if (end < 0) {
                    throw error("Entidade SOAP invalida");
                }
                String entity = raw.substring(i, end);
                value = switch (entity) {
                    case "amp" -> "&";
                    case "lt" -> "<";
                    case "gt" -> ">";
                    case "quot" -> "\"";
                    case "apos" -> "'";
                    default -> {
                        try {
                            int code = entity.startsWith("#x") ? Integer.parseInt(entity.substring(2), 16)
                                    : Integer.parseInt(entity.substring(1));
                            yield new String(Character.toChars(code));
                        } catch (Exception e) {
                            throw error("Entidade SOAP nao reconhecida");
                        }
                    }
                };
                i = end + 1;
            } else if (c == '\r') {
                if (i < raw.length() && raw.charAt(i) == '\n') {
                    i++;
                }
                value = "\n";
            } else {
                value = String.valueOf(c);
            }
            for (int j = 0; j < value.length(); j++) {
                offsets.add(start);
            }
            decoded.append(value);
        }
        offsets.add(raw.length());
        if (!decoded.toString().equals(before)) {
            throw error("SOAP sem mapa lexical coerente");
        }
        var oldTokens = tokens(before);
        var newTokens = tokens(after);
        int n = oldTokens.size(), m = newTokens.size();
        if ((long) n * m > 4_000_000) {
            throw error("Edicao SOAP excede limite literal");
        }
        int[][] lengths = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                lengths[i][j] = oldTokens.get(i).equals(newTokens.get(j)) ? 1 + lengths[i + 1][j + 1]
                        : Math.max(lengths[i + 1][j], lengths[i][j + 1]);
            }
        }
        var patches = new ArrayList<LiteralPatcher.Patch>();
        int i = 0, j = 0, position = 0, start = -1;
        var replacement = new StringBuilder();
        while (i < n || j < m) {
            if (i < n && j < m && oldTokens.get(i).equals(newTokens.get(j))) {
                if (start >= 0) {
                    patches.add(new LiteralPatcher.Patch(base + offsets.get(start), base + offsets.get(position),
                            escape(replacement.toString())));
                    start = -1;
                    replacement.setLength(0);
                }
                position += oldTokens.get(i++).length();
                j++;
            } else {
                if (start < 0) {
                    start = position;
                }
                if (j < m && (i == n || lengths[i][j + 1] >= lengths[i + 1][j])) {
                    replacement.append(newTokens.get(j++));
                } else {
                    position += oldTokens.get(i++).length();
                }
            }
        }
        if (start >= 0) {
            patches.add(new LiteralPatcher.Patch(base + offsets.get(start), base + offsets.get(position),
                    escape(replacement.toString())));
        }
        return LiteralPatcher.apply(source, patches);
    }

    private static List<String> tokens(String text) {
        var out = new ArrayList<String>();
        var matcher = Pattern.compile("<[^>]*>|[^<]+").matcher(text);
        while (matcher.find()) {
            out.add(matcher.group());
        }
        if (!String.join("", out).equals(text)) {
            throw error("XML sem tokens completos");
        }
        return out;
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private String json(String source, Map<String, Object> options, Map<String, Object> baseline, Set<String> changed,
            Set<String> handled) throws Exception {
        if (changed.contains("installments")) {
            throw error("Alteracao da quantidade de parcelas JSON ainda sem politica literal");
        }
        JsonNode root = Catalog.JSON.readTree(source.startsWith("\uFEFF") ? source.substring(1) : source);
        var weights = new ArrayList<Long>();
        for (JsonNode row : root.path("ListaCoberturas")) {
            row.fields().forEachRemaining(field -> {
                if (coveragePremium(normalized(field.getKey()))) {
                    weights.add(field.getValue().asLong());
                }
            });
        }
        prepareCoverage(options, changed, weights);
        walkJson(root, options, baseline, changed, false, false, 0, handled);
        return LiteralPatcher.json(source, root);
    }

    private void walkJson(JsonNode node, Map<String, Object> options, Map<String, Object> baseline, Set<String> changed,
            boolean parcel, boolean coverage, int number, Set<String> handled) {
        if (!node.isObject()) {
            return;
        }
        ObjectNode object = (ObjectNode) node;
        var names = new ArrayList<String>();
        object.fieldNames().forEachRemaining(names::add);
        for (String field : names) {
            JsonNode value = object.get(field);
            if (value.isArray()) {
                int i = 0;
                for (JsonNode child : value) {
                    walkJson(child, options, baseline, changed, field.equals("ListaParcelas"),
                            field.equals("ListaCoberturas"), ++i, handled);
                }
                continue;
            }
            if (value.isContainerNode()) {
                throw error("Objeto JSON sem mapeamento");
            }
            String replacement = replacement(normalized(field), value.asText(), options, baseline, changed, parcel,
                    coverage, Math.max(1, number), handled);
            if (replacement != null) {
                if (value.isNumber()) {
                    if (replacement.matches("-?[0-9]+")) {
                        object.put(field, Long.parseLong(replacement));
                    } else {
                        throw error("Edicao numerica JSON sem tipo integral comprovado");
                    }
                } else {
                    object.put(field, replacement);
                }
            }
        }
    }

    private String batch(String source, String layoutId, Map<String, Object> options, Map<String, Object> baseline,
            Set<String> changed, Set<String> handled) {
        JsonNode layout = catalog.layout(layoutId);
        var matcher = Pattern.compile("([^\\r\\n]+)(\\r\\n|\\r|\\n|$)").matcher(source);
        var lines = new ArrayList<String>();
        var endings = new ArrayList<String>();
        while (matcher.find()) {
            lines.add(matcher.group(1));
            endings.add(matcher.group(2));
        }
        if (lines.isEmpty()) {
            throw error("Arquivo posicional vazio");
        }
        String parcelCode = lines.stream().anyMatch(l -> l.startsWith("CR")) ? "CR" : "15";
        if (changed.contains("installments")) {
            var positions = new ArrayList<Integer>();
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).startsWith(parcelCode)) {
                    positions.add(i);
                }
            }
            if (positions.isEmpty()) {
                throw error("Arquivo sem parcelas editaveis");
            }
            int count = integer(options, "installments"), first = positions.get(0);
            var rows = new ArrayList<String>();
            var eols = new ArrayList<String>();
            for (int p : positions) {
                rows.add(lines.get(p));
                eols.add(endings.get(p));
            }
            for (int i = positions.size() - 1; i >= 0; i--) {
                lines.remove((int) positions.get(i));
                endings.remove((int) positions.get(i));
            }
            for (int i = 0; i < count; i++) {
                lines.add(first + i, rows.get(Math.min(i, rows.size() - 1)));
                endings.add(first + i, eols.get(Math.min(i, eols.size() - 1)));
            }
        }
        var weights = new ArrayList<Long>();
        for (String line : lines) {
            if (line.startsWith("CC") || line.startsWith("50")) {
                for (JsonNode record : layout.path("registros")) {
                    if (line.startsWith(record.path("codigo").asText())) {
                        for (JsonNode field : record.path("campos")) {
                            if (coveragePremium(normalized(field.path("nome").asText()))) {
                                weights.add(Long.parseLong(
                                        line.substring(field.path("inicio").asInt() - 1, field.path("fim").asInt())
                                                .strip()));
                            }
                        }
                    }
                }
            }
        }
        prepareCoverage(options, changed, weights);
        var out = new StringBuilder();
        int parcel = 0;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i), code = line.substring(0, 2);
            JsonNode record = null;
            for (JsonNode candidate : layout.path("registros")) {
                if (candidate.path("codigo").asText().equals(code)) {
                    record = candidate;
                }
            }
            if (record == null) {
                throw error("Registro sem contrato");
            }
            record = PositionalVariants.record(layoutId, record, line);
            boolean installment = code.equals("CR") || code.equals("15"),
                    coverage = code.equals("CC") || code.equals("50");
            if (installment) {
                parcel++;
            }
            var patches = new ArrayList<LiteralPatcher.Patch>();
            for (JsonNode field : record.path("campos")) {
                String name = normalized(field.path("nome").asText());
                int start = field.path("inicio").asInt() - 1, end = field.path("fim").asInt();
                String old = line.substring(start, end);
                String value = replacement(name, old.strip(), options, baseline, changed, installment, coverage,
                        Math.max(1, parcel), handled);
                if (changed.contains("installments") && code.equals("TR")
                        && name.equals("quantidadederegistrosdemovimento")) {
                    value = String.valueOf(lines.size());
                }
                if (value != null) {
                    patches.add(new LiteralPatcher.Patch(start, end, padded(value, old, field.path("tipo").asText())));
                }
            }
            out.append(LiteralPatcher.apply(line, patches)).append(endings.get(i));
        }
        return out.toString();
    }

    private String replacement(String name, String old, Map<String, Object> options, Map<String, Object> baseline,
            Set<String> changed, boolean parcel, boolean coverage, int number, Set<String> handled) {
        if (changed.contains("paymentCode") && name.contains("descricao")
                && (name.contains("formapagamento") || name.contains("formadepagamento")) && !old.isBlank()) {
            throw error("Descricao do pagamento importado exige mapeamento antes de alterar o codigo");
        }
        String key = fieldOption(name);
        if (key != null && changed.contains(key)) {
            handled.add(key);
            return optionValue(name, key, options, old);
        }
        if (changed.contains("installments")
                && (name.contains("quantidadeparcelas") || name.equals("numerodeparcelas"))) {
            handled.add("installments");
            return String.valueOf(integer(options, "installments"));
        }
        if (parcel && (changed.contains("premiumCents") || changed.contains("installments")
                || changed.contains("startDate"))) {
            String value = installmentValue(name, options, number, old);
            if (value != null) {
                if (changed.contains("premiumCents")) {
                    handled.add("premiumCents");
                }
                if (changed.contains("installments")) {
                    handled.add("installments");
                }
                if (changed.contains("startDate") && name.contains("vencimento")) {
                    handled.add("startDate");
                }
                return value;
            }
        }
        if ((changed.contains("premiumCents") || changed.contains("installments"))
                && (name.equals("valordaprimeiraparcela") || name.equals("valordasdemaisparcelas"))) {
            int count = integer(options, "installments");
            long premium = number(options, "premiumCents"), iof = premium * 738 / 10000;
            int index = name.equals("valordaprimeiraparcela") ? 1 : 2;
            return String.valueOf(index > count ? 0 : share(premium, count, index) + share(iof, count, index));
        }
        if (changed.contains("premiumCents")) {
            long premium = number(options, "premiumCents"), iof = premium * 738 / 10000;
            if (coverage && coveragePremium(name)) {
                handled.add("premiumCents");
                Allocation allocation = (Allocation) options.get("__coverageAllocation");
                if (allocation == null) {
                    throw error("Premios de cobertura sem base proporcional");
                }
                return String.valueOf(allocation.next(Long.parseLong(old)));
            }
            if (name.contains("valorpremioliquido") || name.equals("valordopremioliquido")) {
                handled.add("premiumCents");
                return String.valueOf(premium);
            }
            if (name.contains("valoriof") || name.equals("valordoiof")) {
                return String.valueOf(iof);
            }
            if (name.startsWith("valordopremiototal") || name.contains("valortotalpremio") || name.equals("valortotal")
                    || name.equals("valortotalparcela")) {
                return String.valueOf(premium + iof);
            }
        }
        return null;
    }

    private String installmentValue(String name, Map<String, Object> options, int index, String old) {
        int count = integer(options, "installments");
        long premium = number(options, "premiumCents"), iof = premium * 738 / 10000, p = share(premium, count, index),
                tax = share(iof, count, index);
        if (name.contains("numeroparcela") || name.contains("numerodaparcela")) {
            return String.format("%04d", index);
        }
        if (name.startsWith("data") && name.contains("vencimento")) {
            return dateValue(LocalDate.parse(String.valueOf(options.get("startDate"))).plusMonths(index - 1), old);
        }
        if (name.contains("valorpremioliquido") || name.equals("valorliquido")) {
            return String.valueOf(p);
        }
        if (name.contains("valoriof") || name.equals("valordoiof")) {
            return String.valueOf(tax);
        }
        if (name.contains("valortotalparcela") || name.equals("valordovencimento") || name.equals("valortotal")) {
            return String.valueOf(p + tax);
        }
        return null;
    }

    private static String fieldOption(String name) {
        if (name.equals("danosmateriais")) {
            return "materialLimitCents";
        }
        if (name.equals("danoscorporais")) {
            return "bodilyLimitCents";
        }
        if (Set.of("percentualcomissao", "percentualcomissaocalculopremio", "percentualdecomissaocorretagem")
                .contains(name)) {
            return "commissionBasisPoints";
        }
        if (name.equals("placa") || name.equals("numeroplacaauto")) {
            return "plate";
        }
        if (name.contains("chassi") && !name.startsWith("indicador")) {
            return "chassis";
        }
        if (Set.of("tipopessoa", "tipodepessoa", "tipopessoasegurado", "codigotipopessoa").contains(name)) {
            return "personType";
        }
        if (name.equals("numerocpfcgc") || name.equals("numerodocpfoucgc") || name.equals("cpfcnpjdocliente")
                || name.equals("numerodocumento")) {
            return "document";
        }
        if (name.equals("apolice") || name.equals("numeroapolice") || name.equals("numerodaapolice")) {
            return "policyNumber";
        }
        if (name.contains("sucursal")) {
            return "branch";
        }
        if (name.equals("carteira")) {
            return "portfolio";
        }
        if (name.equals("numeroproposta") || name.equals("numerodaproposta") || name.equals("codigodaproposta")) {
            return "proposal";
        }
        if (!name.contains("descricao") && (name.contains("formapagamento") || name.contains("formadepagamento"))) {
            return "paymentCode";
        }
        if (name.startsWith("data") && (name.contains("iniciovigencia") || name.contains("iniciodavigencia"))) {
            return "startDate";
        }
        if (name.startsWith("data") && (name.contains("fimvigencia") || name.contains("terminovigencia")
                || name.contains("finaldavigencia"))) {
            return "endDate";
        }
        if (name.startsWith("data") && (name.contains("cancelamento") || name.contains("emissaoendosso"))) {
            return "effectDate";
        }
        return null;
    }

    private static String optionValue(String name, String key, Map<String, Object> options, String old) {
        Object value = options.get(key);
        if (value == null) {
            throw error("Remocao de valor importado sem regra: " + key);
        }
        if (key.equals("commissionBasisPoints") && name.equals("percentualcomissaocalculopremio")) {
            return String.valueOf(Math.multiplyExact(Long.parseLong(value.toString()), 1000000L));
        }
        if (key.endsWith("Date")) {
            return dateValue(LocalDate.parse(value.toString()), old);
        }
        if (key.equals("personType") && (old.equals("F") || old.equals("J"))) {
            return value.toString().equals("2") ? "J" : "F";
        }
        if (key.equals("personType") && (old.equals("13") || old.equals("14"))) {
            return value.toString().equals("2") ? "14" : "13";
        }
        if (key.equals("paymentCode") && old.matches("0*20") && value.toString().equals("06")) {
            return "20";
        }
        return value.toString();
    }

    private static String dateValue(LocalDate date, String old) {
        return old.matches("\\d{8}") ? date.format(DateTimeFormatter.ofPattern("ddMMuuuu"))
                : old.matches("\\d{2}/\\d{2}/\\d{4}") ? date.format(DateTimeFormatter.ofPattern("dd/MM/uuuu"))
                        : date.toString();
    }

    private static String padded(String value, String original, String type) {
        int width = original.length();
        if (value.length() > width && value.matches("0+[0-9]+")) {
            value = value.replaceFirst("^0+(?!$)", "");
        }
        if (value.length() > width) {
            throw error("Valor alterado excede campo importado");
        }
        return type.equals("NUMERO") || type.equals("DECIMAL") || type.equals("DATA")
                ? "0".repeat(width - value.length()) + value
                : value + " ".repeat(width - value.length());
    }

    private static boolean ancestor(Element element, String name) {
        for (Node n = element.getParentNode(); n instanceof Element; n = n.getParentNode()) {
            if (n.getLocalName() != null ? n.getLocalName().equals(name) : n.getNodeName().equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static String normalized(String name) {
        return Synthetic.normalized(name).replaceFirst("\\d+$", "");
    }

    private static long share(long total, int count, int index) {
        return total / count + (index <= total % count ? 1 : 0);
    }

    private static boolean coveragePremium(String name) {
        return name.contains("valorpremio") || name.equals("valordopremio");
    }

    private static void prepareCoverage(Map<String, Object> options, Set<String> changed, List<Long> weights) {
        if (changed.contains("premiumCents") && !weights.isEmpty()) {
            options.put("__coverageAllocation", new Allocation(weights, number(options, "premiumCents")));
        }
    }

    private static final class Allocation {

        final List<Long> weights;
        final java.math.BigInteger total, sum;
        java.math.BigInteger accumulated = java.math.BigInteger.ZERO;
        long assigned;
        int index;

        Allocation(List<Long> weights, long total) {
            this.weights = List.copyOf(weights);
            this.total = java.math.BigInteger.valueOf(total);
            java.math.BigInteger sum = java.math.BigInteger.ZERO;
            for (long weight : weights) {
                if (weight < 0) {
                    throw error("Premios negativos exigem politica de rateio");
                }
                sum = sum.add(java.math.BigInteger.valueOf(weight));
            }
            this.sum = sum;
        }

        long next(long old) {
            if (index >= weights.size() || weights.get(index++) != old) {
                throw error("Ordem das coberturas divergente");
            }
            if (sum.signum() == 0) {
                return old;
            }
            accumulated = accumulated.add(java.math.BigInteger.valueOf(old));
            long cumulative = total.multiply(accumulated).divide(sum).longValueExact(), value = cumulative - assigned;
            assigned = cumulative;
            return value;
        }
    }

    private static long number(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (value == null) {
            throw error("Valor de referencia ausente: " + key);
        }
        return Long.parseLong(value.toString());
    }

    private static int integer(Map<String, Object> map, String key) {
        long value = number(map, key);
        if (value < 1 || value > 12) {
            throw error("Quantidade de parcelas invalida");
        }
        return (int) value;
    }

    private static Map<String, Object> normalizedMap(Map<String, Object> input) {
        var out = new TreeMap<String, Object>();
        input.forEach((key, value) -> out.put(key, normal(value)));
        return out;
    }

}
