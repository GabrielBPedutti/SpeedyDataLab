package br.com.speedyofficer.datalab.validation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.PositionalVariants;
import br.com.speedyofficer.datalab.catalog.Record13Layouts;
import br.com.speedyofficer.datalab.identity.Synthetic;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.time.*;
import java.time.format.*;
import java.util.*;
import javax.xml.parsers.*;
import org.xml.sax.*;
import static br.com.speedyofficer.datalab.model.Model.*;

public final class Validator {

    private final Catalog catalog;

    public Validator(Catalog c) {
        catalog = c;
    }

    public ValidationResult validate(ScenarioBundle bundle, boolean base) {
        List<Check> checks = new ArrayList<>();
        if (!base) {
            Set<String> completed = new HashSet<>();
            Set<String> names = new HashSet<>();
            for (Artifact a : bundle.artifacts()) {
                names.add(a.name());
            }
            for (Step step : bundle.steps()) {
                if (!completed.add(step.id()) || step.id().endsWith("-duplicate")) {
                    error(checks, "JOURNEY_DUPLICATE", step.id(), "Ocorrencia duplicada por mutacao");
                }
                for (String dependency : step.dependsOn()) {
                    if (!completed.contains(dependency) || dependency.equals(step.id())) {
                        error(checks, "JOURNEY_REFERENCE", step.id(),
                                "Pre-condicao ausente ou fora de ordem: " + dependency);
                    }
                }
                for (String artifact : step.artifacts()) {
                    if (!names.contains(artifact)) {
                        error(checks, "JOURNEY_ARTIFACT", step.id(), "Artefato referenciado ausente");
                    }
                }
            }
        }
        for (Artifact a : bundle.artifacts()) {
            byte[] bytes = Base64.getDecoder().decode(base ? a.baseContentBase64() : a.contentBase64());
            if (!Synthetic.hash(bytes).equals(base ? a.baseSha256() : a.sha256())) {
                error(checks, "HASH", a.name(), "Hash divergente");
            }
            String text;
            try {
                text = Charset.forName(a.encoding())
                        .newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes))
                        .toString();
            } catch (CharacterCodingException e) {
                error(checks, "ENCODING", a.name(), "Bytes incompatíveis com " + a.encoding());
                continue;
            }
            if (text.indexOf('\0') >= 0) {
                error(checks, "CONTROL", a.name(), "Byte NUL inesperado");
            }
            try {
                if (a.format().equals("JSON")) {
                    ObjectMapper strict = Catalog.JSON.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
                    JsonNode node = strict.readTree(text);
                    if (node == null || !node.isObject()) {
                        throw new IOException("Raiz deve ser objeto");
                    }
                    String contract = switch (a.movement()) {
                        case "COTACAO" -> "CotacaoRequest";
                        case "CRIVO" -> "CrivoRequest";
                        case "VISTORIA" -> "VistoriaRequest";
                        default -> "PropostaRequest";
                    };
                    for (JsonNode f : catalog.fields(contract)) {
                        String key = f.path("name").asText();
                        JsonNode v = node.get(key);
                        if (f.path("required").asBoolean()
                                && (v == null || v.isNull() || (v.isTextual() && v.asText().isBlank()))) {
                            error(checks, "REQUIRED", a.name() + ":" + key, "Campo obrigatório ausente ou vazio");
                        }
                        if (v == null || v.isNull() || v.asText().isEmpty()) {
                            continue;
                        }
                        if (f.hasNonNull("maxLength") && v.asText().length() > f.path("maxLength").asInt()) {
                            error(checks, "LENGTH", a.name() + ":" + key, "Tamanho acima do contrato");
                        }
                        JsonNode domain = f.path("allowedValues");
                        if (domain.isArray() && !domain.isEmpty()) {
                            boolean found = false;
                            for (JsonNode d : domain) {
                                if (d.asText().equals(v.asText()) || (v.isIntegralNumber() && d.asText().matches("\\d+")
                                        && Long.parseLong(d.asText()) == v.asLong())) {
                                    found = true;
                                }
                            }
                            if (!found) {
                                error(checks, "DOMAIN", a.name() + ":" + key, "Valor fora do dominio");
                            }
                        }
                        String type = f.path("type").asText();
                        if ((type.equals("Long") || type.equals("Integer")) && !v.isIntegralNumber()) {
                            error(checks, "TYPE", a.name() + ":" + key, "Valor deve ser inteiro");
                        }
                        if (type.equals("String") && !v.isTextual()) {
                            error(checks, "TYPE", a.name() + ":" + key, "Valor deve ser texto");
                        }
                    }
                    financial(node, checks, a.name());
                } else if (a.format().equals("XML")) {
                    var factory = DocumentBuilderFactory.newInstance();
                    factory.setNamespaceAware(true);
                    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                    factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
                    factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
                    var builder = factory.newDocumentBuilder();
                    builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler() {

                        @Override
                        public void fatalError(SAXParseException e) throws SAXException {
                            throw e;
                        }

                        @Override
                        public void error(SAXParseException e) throws SAXException {
                            throw e;
                        }
                    });
                    var doc = builder.parse(new ByteArrayInputStream(bytes));
                    if (!"xmlEntrada".equals(doc.getDocumentElement().getLocalName())) {
                        if (!"http://schemas.xmlsoap.org/soap/envelope/"
                                .equals(doc.getDocumentElement().getNamespaceURI())) {
                            error(checks, "NAMESPACE", a.name(), "Namespace SOAP inválido");
                        }
                        var inner = doc.getElementsByTagName("xmlEntrada");
                        if (inner.getLength() != 1) {
                            error(checks, "XML_PARAMETER", a.name(), "Esperado um xmlEntrada");
                        } else {
                            builder.parse(new InputSource(new StringReader(inner.item(0).getTextContent())));
                        }
                    }
                    if (base) {
                        for (Step step : bundle.steps()) {
                            if (step.artifacts().contains(a.name())
                                    && bundle.resolved().containsKey(step.id() + ".payload")) {
                                financial(Catalog.JSON.valueToTree(bundle.resolved().get(step.id() + ".payload")),
                                        checks, a.name());
                            }
                        }
                    }
                } else {
                    batch(a, text, checks, bundle.spec().product());
                }
            } catch (Exception e) {
                error(checks, "SYNTAX", a.name(), "Documento ou estrutura inválida: " + e.getClass().getSimpleName());
            }
        }
        checks.add(new Check("RUNTIME_REQUIRED", "INFO", "bundle",
                "Validacao estatica nao certifica cadastro, persistencia ou aceite de negocio."));
        return new ValidationResult(checks.stream().noneMatch(c -> c.severity().equals("ERROR")), "STATIC",
                List.copyOf(checks));
    }

    private void financial(JsonNode n, List<Check> checks, String target) {
        if (!n.has("ListaParcelas")) {
            return;
        }
        long total = 0, prem = 0, iof = 0;
        for (JsonNode p : n.path("ListaParcelas")) {
            total += p.path("ValorTotalParcela15").asLong();
            prem += p.path("ValorPremioLiquido15").asLong();
            iof += p.path("ValorIOF15").asLong();
        }
        if (total != n.path("ValorTotalPremio06").asLong() || prem != n.path("ValorPremioLiquido06").asLong()
                || iof != n.path("ValorIOF06").asLong()) {
            error(checks, "TOTALS", target, "Soma das parcelas difere dos totais");
        }
        if (n.path("QuantidadeParcelas05").asInt() != n.path("ListaParcelas").size()) {
            error(checks, "INSTALLMENTS", target, "Quantidade de parcelas divergente");
        }
        try {
            if (LocalDate.parse(n.path("DataInicioVigenciaProposta05").asText())
                    .isAfter(LocalDate.parse(n.path("DataFimVigenciaProposta05").asText()))) {
                error(checks, "DATES", target, "Vigencias inconsistentes");
            }
        } catch (Exception e) {
            error(checks, "DATES", target, "Data invalida");
        }
    }

    private void batch(Artifact a, String text, List<Check> checks, String product) {
        String id = catalog.layoutFor(product, a.movement(), a.direction());
        JsonNode layout = catalog.layout(id);
        String[] lines = text.split("\\r\\n", -1);
        int count = lines.length - (text.endsWith("\r\n") ? 1 : 0);
        int headerCount = 0;
        Set<String> present = new HashSet<>();
        var personTypes = Record13Layouts.originalTypes(text);
        boolean saFinanced = product.equals("SA") && a.direction().equals("IDA") && Arrays.stream(lines)
                .anyMatch(l -> l.startsWith("05") && l.length() >= 57 && l.substring(53, 57).equals("1863"));
        Set<String> saCoverages = new HashSet<>();
        Set<String> saPayments = new HashSet<>();
        boolean saDoc = product.equals("SA") && a.direction().equals("VOLTA") && id.endsWith("Apolice");
        Map<String, Long> ctAmounts = new HashMap<>();
        long crTotal = 0, crPremium = 0, crIof = 0;
        int crCount = 0;
        Set<Long> crNumbers = new HashSet<>();
        for (int i = 0; i < count; i++) {
            String line = lines[i];
            String target = a.name() + ":" + (i + 1);
            if (line.length() < 2) {
                error(checks, "EMPTY_LINE", target, "Linha vazia ou curta");
                continue;
            }
            String code = line.substring(0, 2);
            present.add(code);
            JsonNode record = null;
            for (JsonNode r : layout.path("registros")) {
                if (r.path("codigo").asText().equals(code)) {
                    record = r;
                }
            }
            if (record == null) {
                error(checks, "RECORD", target, "Registro desconhecido");
                continue;
            }
            try {
                record = code.equals("13") && Record13Layouts.supports(id)
                        ? Record13Layouts.view(id, personTypes.getOrDefault(line.substring(2, 14), "UNKNOWN"), line)
                        : PositionalVariants.record(id, record, line);
            } catch (IllegalArgumentException e) {
                error(checks, "WIDTH", target, e.getMessage());
                continue;
            }
            if (code.equals("HE") || code.equals("01")) {
                headerCount++;
                if (i != 0) {
                    error(checks, "HEADER", target, "Header fora da primeira linha");
                }
            }
            int width = 0;
            for (JsonNode f : record.path("campos")) {
                width = Math.max(width, f.path("fim").asInt());
            }
            if (line.length() != width) {
                error(checks, "WIDTH", target, "Comprimento esperado " + width + ", recebido " + line.length());
                continue;
            }
            if (saDoc && code.equals("CR")) {
                crCount++;
            }
            Map<String, Long> crAmounts = new HashMap<>();
            if (product.equals("SA") && a.direction().equals("VOLTA") && code.equals("HE")) {
                if (!line.substring(10, 20).equals("0000001589")) {
                    error(checks, "SA_DOC_INSURER", target,
                            "Header exige1589 numerico nas posicoes11-20, com zeros a esquerda");
                }
                if (!line.substring(20, 30).matches("\\d{10}")
                        || Long.parseLong(line.substring(20, 30)) > Integer.MAX_VALUE) {
                    error(checks, "SA_DOC_SEQUENCE", target,
                            "Sequencial exige10 digitos dentro do limite Integer Delphi");
                }
                if (line.substring(2, 10).isBlank()) {
                    error(checks, "SA_DOC_DATE", target, "Data do header obrigatoria");
                }
                String expected = switch (a.movement()) {
                    case "PARCELA" -> "COBRAN";
                    case "COMISSAO" -> "COMISS";
                    case "RECUSA" -> "DEV   ";
                    default -> "ENDOSS";
                };
                if (!line.substring(43, 49).equals(expected)) {
                    error(checks, "SA_DOC_TYPE", target, "Tipo de arquivo incompativel com movimento");
                }
            }
            for (JsonNode f : record.path("campos")) {
                int start = f.path("inicio").asInt() - 1, end = f.path("fim").asInt();
                String raw = line.substring(start, end), v = raw.trim();
                String type = f.path("tipo").asText();
                if (product.equals("SA") && a.direction().equals("IDA")) {
                    String field = Synthetic.normalized(f.path("nome").asText());
                    if (field.equals("numeroproposta") && !raw.matches("0\\d{11}")) {
                        error(checks, "SA_PROPOSAL", target + ":" + f.path("nome").asText(),
                                "Proposta deve ocupar 12 digitos com zero inicial para o parser V4");
                    }
                    if (code.equals("05") && field.equals("numerocotacao") && !raw.matches("\\d{10}")) {
                        error(checks, "SA_QUOTATION", target + ":" + f.path("nome").asText(),
                                "Cotacao deve ocupar 10 digitos para StrToInt64 do conversor V4");
                    }
                    if (code.equals("05") && field.equals("codigocanalvenda")) {
                        boolean known = false;
                        for (JsonNode contractField : catalog.fields("PropostaRequest")) {
                            if (contractField.path("name").asText().equals("CodigoCanalVenda05")) {
                                for (JsonNode allowed : contractField.path("allowedValues")) {
                                    if (allowed.asText().equals(raw)) {
                                        known = true;
                                    }
                                }
                            }
                        }
                        if (!raw.matches("\\d{3}") || !known) {
                            error(checks, "SA_SALES_CHANNEL", target + ":" + f.path("nome").asText(),
                                    "Canal exige 3 digitos do dominio CanalDeVenda; cadastro SQL deve existir no ambiente");
                        }
                    }
                    if (List.of("06", "15").contains(code) && field.equals("codigoformapagamento")) {
                        saPayments.add(raw);
                        if (!Set.of("02", "05", "06").contains(raw)) {
                            error(checks, "SA_PAYMENT", target + ":" + f.path("nome").asText(),
                                    "Pagamento SA batch exige02/05/06 para depara Santander->MCS->HDI");
                        }
                    }
                    if (saFinanced && code.equals("90") && field.equals("textomensagem")
                            && !v.split(";", -1)[0].matches("\\d+")) {
                        error(checks, "SA_PACKAGE", target + ":" + f.path("nome").asText(),
                                "Mensagem90 deve iniciar com pacote numerico seguido de campos separados por ponto e virgula");
                    }
                    if (saFinanced && code.equals("50") && field.equals("codigocoberturaseguro")) {
                        saCoverages.add(v);
                    }
                    if (code.equals("05") && field.equals("codigoproduto") && !Set
                            .of("1863", "1585", "1586", "1760", "1761", "1724", "0255", "0256", "0995", "1050", "1770",
                                    "1771", "1948")
                            .contains(v)) {
                        error(checks, "SA_PRODUCT", target + ":" + f.path("nome").asText(),
                                "Produto rejeitado por TPropostaTipada.ValidaProdutoAuto");
                    }
                }
                if ((type.equals("NUMERO") || type.equals("DECIMAL")) && !v.matches("[+-]?\\d+(?:[.,]\\d+)?")) {
                    error(checks, "NUMBER", target + ":" + f.path("nome").asText(), "Numero invalido");
                }
                if (type.equals("DATA") && !v.isEmpty()) {
                    try {
                        LocalDate.parse(v, DateTimeFormatter
                                .ofPattern(f.path("format").asText("").equalsIgnoreCase("YYYY-MM-DD") ? "uuuu-MM-dd"
                                        : v.length() == 8 ? "ddMMuuuu" : "dd/MM/uuuu")
                                .withResolverStyle(ResolverStyle.STRICT));
                    } catch (Exception e) {
                        error(checks, "DATE", target + ":" + f.path("nome").asText(), "Data invalida");
                    }
                }
                String name = f.path("nome").asText();
                if ((code.equals("01") && name.equals("quantidadeRegistrosArquivo"))
                        || (code.equals("TR") && name.equals("quantidadeRegistrosMovimento"))) {
                    if (!v.matches("\\d+") || Long.parseLong(v) != count) {
                        error(checks, "COUNT", target, "Contagem divergente");
                    }
                }
                if (product.equals("SA") && a.direction().equals("VOLTA")) {
                    String field = Synthetic.normalized(name);
                    if (saDoc && raw.matches("\\d+") && raw.length() <= 15) {
                        long amount = Long.parseLong(raw);
                        if (code.equals("CT")) {
                            ctAmounts.put(field, amount);
                        }
                        if (code.equals("CR")) {
                            crAmounts.put(field, amount);
                            if (field.equals("valordovencimento")) {
                                crTotal += amount;
                                if (amount == 0) {
                                    error(checks, "SA_DOC_INSTALLMENT_VALUE", target,
                                            "Valor total da parcela deve ser positivo");
                                }
                            }
                            if (field.equals("valorliquido")) {
                                crPremium += amount;
                            }
                            if (field.equals("valoriof")) {
                                crIof += amount;
                            }
                            if (field.equals("numeroparcela") && (amount < 1 || !crNumbers.add(amount))) {
                                error(checks, "SA_DOC_INSTALLMENT_NUMBER", target,
                                        "Numero de parcela invalido ou duplicado");
                            }
                        }
                    }
                    if (code.equals("TR") && field.equals("quantidadederegistrosdemovimento")
                            && (!raw.matches("\\d+") || Long.parseLong(raw) != count)) {
                        error(checks, "COUNT", target, "Trailer deve contar todas as linhas, incluindo HE/TR");
                    }
                    if (code.equals("CT") && field.startsWith("codigodotipodecontrato")
                            && !Set.of("01", "02", "03", "05", "06").contains(raw)) {
                        error(checks, "SA_DOC_CONTRACT", target, "Contrato DOC exige01/02/03/05/06 no parser SA");
                    }
                    if (field.equals("codigodaproposta") && (!raw.matches("\\d+") || raw.matches("0+"))) {
                        error(checks, "SA_DOC_PROPOSAL", target,
                                "Proposta do retorno deve ser numerica e diferente de zero");
                    }
                }
            }
            if (saDoc && code.equals("CR")
                    && crAmounts.getOrDefault("valordovencimento", -1L) != crAmounts.getOrDefault("valorliquido", -2L)
                            + crAmounts.getOrDefault("valoriof", -3L) + crAmounts.getOrDefault("valoradicional", -4L)) {
                error(checks, "SA_DOC_INSTALLMENT_TOTALS", target,
                        "Total do CR deve ser premio liquido + IOF + adicional");
            }
        }
        if (saDoc) {
            if (crCount == 0 || ctAmounts.getOrDefault("numerodeparcelas", -1L) != crCount
                    || crNumbers.size() != crCount || !crNumbers.contains((long) crCount)) {
                error(checks, "SA_DOC_INSTALLMENTS", a.name(), "Quantidade/numeracao dos CR difere das parcelas CT");
            }
            if (crTotal != crPremium + crIof || crPremium != ctAmounts.getOrDefault("valordopremioliquido", -1L)
                    || crIof != ctAmounts.getOrDefault("valordoiof", -1L)
                    || crTotal != ctAmounts.entrySet()
                            .stream()
                            .filter(e -> e.getKey().startsWith("valordopremiototal"))
                            .mapToLong(Map.Entry::getValue)
                            .findFirst()
                            .orElse(-1L)) {
                error(checks, "SA_DOC_INSTALLMENT_TOTALS", a.name(), "Soma de premio/IOF/total dos CR difere do CT");
            }
        }
        if (headerCount != 1) {
            error(checks, "HEADER", a.name(), "Esperado um header");
        }
        if (saPayments.size() > 1) {
            error(checks, "SA_PAYMENT_MISMATCH", a.name(), "Proposta e parcelas devem ter o mesmo codigo de pagamento");
        }
        Set<String> required = new HashSet<>();
        if (a.direction().equals("IDA")) {
            required.addAll(List.of("01", "05", "06", "10", "20", "21", "50"));
        } else if (id.contains("ParcelaComissao")) {
            required.addAll(List.of("01", "05", "15"));
        } else if (id.contains("Parcela")) {
            required.addAll(List.of("HE", "P2", "TR"));
        } else if (id.contains("Comissao")) {
            required.addAll(List.of("HE", "C4", "TR"));
        } else if (id.contains("PropostasRecusadas")) {
            required.addAll(product.equals("ACAllianz") ? List.of("01", "02") : List.of("HE", "CL", "CE", "TR"));
        } else {
            required.addAll(product.equals("ACAllianz") ? List.of("01", "05") : List.of("HE", "CL", "CT", "TR"));
        }
        for (String code : required) {
            if (!present.contains(code)) {
                error(checks, "RECORD_MISSING", a.name(), "Registro necessário ao cenário ausente: " + code);
            }
        }
        if (saFinanced) {
            if (!present.contains("90")) {
                error(checks, "RECORD_MISSING", a.name(), "Registro90 obrigatorio para emissao SA financiado");
            }
            if (!saCoverages.containsAll(Set.of("203", "204"))) {
                error(checks, "SA_COVERAGE", a.name(),
                        "Danos materiais/corporais exigem coberturas203/204 no parser V4");
            }
        }
        boolean hasTrailer = false;
        for (JsonNode r : layout.path("registros")) {
            if (r.path("codigo").asText().equals("TR")) {
                hasTrailer = true;
            }
        }
        if (hasTrailer && (count == 0 || !lines[count - 1].startsWith("TR"))) {
            error(checks, "TRAILER", a.name(), "Trailer TR ausente");
        }
    }

    private static void error(List<Check> checks, String code, String target, String message) {
        checks.add(new Check(code, "ERROR", target, message));
    }
}
