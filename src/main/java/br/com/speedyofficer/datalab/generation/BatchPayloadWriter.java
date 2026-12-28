package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.Record13Layouts;
import br.com.speedyofficer.datalab.identity.Synthetic;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.charset.Charset;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static br.com.speedyofficer.datalab.generation.PayloadConventions.OPERATIONS;
import static br.com.speedyofficer.datalab.generation.PayloadConventions.contains;
import static br.com.speedyofficer.datalab.generation.PayloadConventions.encoding;
import static br.com.speedyofficer.datalab.generation.PayloadConventions.saBatchProposal;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;

/** Creates fixed-width artifacts from the selected product layout. */
final class BatchPayloadWriter {

    private final Catalog catalog;

    BatchPayloadWriter(Catalog catalog) {
        this.catalog = catalog;
    }

    byte[] batch(String layoutId, String movement, ScenarioSpec s, Map<String, Object> values) {
        JsonNode layout = catalog.layout(layoutId);
        List<String> codes = switch (layoutId) {
            case "santander-emissao-propostas" ->
                List.of("01", "05", "06", "10", "11", "15", "20", "21", "22", "26", "27", "50");
            case "hdi-baixa-parcelas-1589" -> List.of("HE", "P2", "TR");
            case "hdi-comissao-1589" -> List.of("HE", "C4", "TR");
            case "hdi-recusa-propostas-1589" -> List.of("HE", "CL", "CE", "IE", "TR");
            default -> List.of("HE", "CL", "CT", "CR", "IT", "CC", "TR");
        };
        if (layoutId.endsWith("-TProcesso")) {
            codes = List.of("01", "05", "06", "10", "11", "15", "20", "21", "22", "26", "27", "50");
        } else if (layoutId.contains("5177")) {
            codes = layoutId.endsWith("ParcelaComissao") ? List.of("01", "05", "15")
                    : layoutId.endsWith("PropostasRecusadas") ? List.of("01", "02")
                            : List.of("01", "05", "06", "15", "20", "21", "26", "50");
        } else if (layoutId.endsWith("Parcela")) {
            codes = List.of("HE", "P2", "TR");
        } else if (layoutId.endsWith("Comissao")) {
            codes = List.of("HE", "C4", "TR");
        } else if (layoutId.endsWith("PropostasRecusadas")) {
            codes = List.of("HE", "CL", "CE", "IE", "TR");
        }
        String direction = layoutId.equals(catalog.layoutFor(s.product(), movement, "IDA")) ? "IDA" : "VOLTA";
        codes = new ArrayList<>(codes);
        if (s.product().equals("SA") && direction.equals("IDA")) {
            codes.add("90");
        }
        for (String key : s.overrides().keySet()) {
            if (key.startsWith("batch." + direction + ".")) {
                String code = key.split("\\.")[2];
                if (!codes.contains(code)) {
                    int at = codes.indexOf("TR");
                    codes.add(at < 0 ? codes.size() : at, code);
                }
            }
        }
        List<String> expanded = new ArrayList<>();
        for (String code : codes) {
            int copies = code.equals("15") || s.product().equals("SA") && direction.equals("VOLTA") && code.equals("CR")
                    ? ((Number) values.get("installments")).intValue()
                    : code.equals("50") || code.equals("CC") ? (s.profile().equals("RCF") ? 2 : 3) : 1;
            for (int i = 0; i < copies; i++) {
                expanded.add(code);
            }
        }
        codes = expanded;
        Map<String, Integer> occurrences = new HashMap<>();
        List<String> lines = new ArrayList<>();
        for (String code : codes) {
            int occurrence = occurrences.merge(code, 1, Integer::sum);
            JsonNode record = null;
            for (JsonNode r : layout.path("registros")) {
                if (r.path("codigo").asText().equals(code)) {
                    record = r;
                }
            }
            if (record == null) {
                throw new IllegalStateException("Registro ausente " + code);
            }
            if (code.equals("13") && Record13Layouts.supports(layoutId)) {
                record = Record13Layouts.generated(layoutId,
                        "2".equals(values.getOrDefault("personType", "1").toString()) ? "J" : "F");
                var activeFields = new HashSet<String>();
                for (JsonNode field : record.path("campos")) {
                    activeFields.add(field.path("nome").asText());
                }
                for (String override : s.overrides().keySet()) {
                    if (override.startsWith("batch." + direction + ".13.")
                            && !activeFields.contains(override.substring(("batch." + direction + ".13.").length())
                                    .replaceFirst("\\[[0-9]+\\]$", ""))) {
                        throw new IllegalArgumentException(
                                "Campo registro13 fora da variante PF/PJ selecionada: " + override);
                    }
                }
            }
            int width = 0;
            for (JsonNode f : record.path("campos")) {
                width = Math.max(width, f.path("fim").asInt());
            }
            char[] line = new char[width];
            Arrays.fill(line, ' ');
            for (JsonNode f : record.path("campos")) {
                int start = f.path("inicio").asInt() - 1, length = f.path("fim").asInt() - start;
                String value = positional(f, code, codes.size(), movement, s, values);
                boolean numeric = List.of("NUMERO", "DECIMAL").contains(f.path("tipo").asText());
                String key = Synthetic.normalized(f.path("nome").asText());
                if (s.product().equals("SA") && direction.equals("VOLTA")) {
                    if (key.equals("codigodaproposta")) {
                        value = values.get("proposal").toString();
                    }
                    if (code.equals("HE")) {
                        if (key.contains("susep")) {
                            value = "1589";
                            numeric = true;
                        }
                        if (key.startsWith("tipodearquivo")) {
                            value = switch (movement) {
                                case "PARCELA" -> "COBRAN";
                                case "COMISSAO" -> "COMISS";
                                case "RECUSA" -> "DEV";
                                default -> "ENDOSS";
                            };
                        }
                        if (key.startsWith("horadegeracao")) {
                            value = "000000";
                        }
                    }
                    if (key.equals("numerosequencialdalinha")) {
                        value = String.valueOf(lines.size() + 1);
                    }
                    if (code.equals("CT")) {
                        int n = ((Number) values.get("installments")).intValue();
                        long premium = ((Number) values.get("premiumCents")).longValue(),
                                iof = ((Number) values.get("iofCents")).longValue();
                        if (key.startsWith("codigodotipodecontrato")) {
                            value = s.options().containsKey("contractType") ? s.options().get("contractType").toString()
                                    : switch (movement) {
                                        case "ENDOSSO" -> "3";
                                        case "CANCELAMENTO" -> "5";
                                        case "RENOVACAO" -> "2";
                                        default -> "1";
                                    };
                        }
                        if (key.startsWith("codigodaformadepagamento")) {
                            value = values.getOrDefault("paymentCode", "05").toString().equals("06") ? "20"
                                    : values.getOrDefault("paymentCode", "05").toString();
                        }
                        if (key.equals("numerodeparcelas")) {
                            value = values.get("installments").toString();
                        }
                        if (key.startsWith("valordopremiototal")) {
                            value = values.get("totalCents").toString();
                        }
                        if (key.equals("valordoiof")) {
                            value = String.valueOf(iof);
                        }
                        if (key.equals("valordaprimeiraparcela")) {
                            value = String.valueOf(installmentShare(premium, n, 1) + installmentShare(iof, n, 1));
                        }
                        if (key.equals("valordasdemaisparcelas")) {
                            value = String.valueOf(
                                    n == 1 ? 0 : installmentShare(premium, n, 2) + installmentShare(iof, n, 2));
                        }
                        if (key.equals("diaparapagamentodasdemaisparcelas")) {
                            value = String.valueOf(LocalDate.parse(values.get("startDate").toString()).getDayOfMonth());
                        }
                        if (key.equals("renovacaoativa")) {
                            value = movement.equals("RENOVACAO") ? "S" : "N";
                        }
                    }
                    if (code.equals("CR")) {
                        int n = ((Number) values.get("installments")).intValue();
                        long pp = installmentShare(((Number) values.get("premiumCents")).longValue(), n, occurrence),
                                pi = installmentShare(((Number) values.get("iofCents")).longValue(), n, occurrence);
                        if (key.equals("numeroparcela")) {
                            value = String.valueOf(occurrence);
                        }
                        if (key.equals("valordovencimento")) {
                            value = String.valueOf(pp + pi);
                        }
                        if (key.equals("valorliquido")) {
                            value = String.valueOf(pp);
                        }
                        if (key.equals("valoriof")) {
                            value = String.valueOf(pi);
                        }
                        if (key.equals("valoradicional")) {
                            value = "0";
                        }
                        if (key.startsWith("datadovencimento")) {
                            value = LocalDate.parse(values.get("startDate").toString())
                                    .plusMonths(occurrence - 1)
                                    .format(DateTimeFormatter.ofPattern("ddMMyyyy"));
                        }
                    }
                }
                if (code.equals("15")) {
                    int n = ((Number) values.get("installments")).intValue();
                    long premium = ((Number) values.get("premiumCents")).longValue(),
                            iof = ((Number) values.get("iofCents")).longValue();
                    long pp = premium / n + (occurrence <= premium % n ? 1 : 0),
                            pi = iof / n + (occurrence <= iof % n ? 1 : 0);
                    if (key.contains("numeroparcela") || key.contains("numerodaparcela")) {
                        value = String.valueOf(occurrence);
                    } else if (key.contains("valorpremioliquido")) {
                        value = String.valueOf(pp);
                    } else if (key.contains("valoriof")) {
                        value = String.valueOf(pi);
                    } else if (key.contains("valortotalparcela")) {
                        value = String.valueOf(pp + pi);
                    } else if (key.contains("datavencimento")) {
                        value = LocalDate.parse(values.get("startDate").toString())
                                .plusMonths(occurrence - 1)
                                .format(DateTimeFormatter.ofPattern(
                                        f.path("format").asText().equalsIgnoreCase("YYYY-MM-DD") ? "yyyy-MM-dd"
                                                : length == 8 ? "ddMMyyyy" : "dd/MM/yyyy"));
                    }
                }
                if (code.equals("50") && key.contains("codigocobertura")) {
                    value = String.format("%03d", occurrence + (s.profile().equals("RCF") ? 1 : 0));
                }
                if (s.product().equals("SA") && direction.equals("IDA") && code.equals("50")
                        && key.equals("codigocoberturaseguro")) {
                    value = List.of("198", "203", "204").get(occurrence - 1 + (s.profile().equals("RCF") ? 1 : 0));
                }
                if (code.equals("CC") && key.equals("codigodacobertura")) {
                    value = String.format("%04d", occurrence + (s.profile().equals("RCF") ? 1 : 0));
                }
                if ((code.equals("CC") && key.equals("valordaimportanciasegurada"))
                        || (code.equals("50") && key.contains("valorsegurado"))) {
                    int coverage = occurrence + (s.profile().equals("RCF") ? 1 : 0);
                    value = values.getOrDefault(coverage == 2 ? "materialLimitCents" : "bodilyLimitCents", 10000000L)
                            .toString();
                }
                if (code.equals("CC") && key.equals("valordopremio")) {
                    int n = s.profile().equals("RCF") ? 2 : 3;
                    long total = ((Number) values.get("premiumCents")).longValue();
                    value = String.valueOf(total / n + (occurrence <= total % n ? 1 : 0));
                }
                String overrideKey = "batch." + direction + "." + code + "." + f.path("nome").asText();
                if (s.overrides().containsKey(overrideKey)) {
                    value = String.valueOf(s.overrides().get(overrideKey));
                }
                if (s.overrides().containsKey(overrideKey + "[" + occurrence + "]")) {
                    value = String.valueOf(s.overrides().get(overrideKey + "[" + occurrence + "]"));
                }
                if (s.product().equals("SA") && direction.equals("IDA") && key.equals("numeroproposta")) {
                    value = saBatchProposal(value);
                }
                if (!f.path("valoresPermitidos").isEmpty() && !value.isBlank()
                        && !contains(f.path("valoresPermitidos"), value)) {
                    throw new IllegalArgumentException("Valor fora do dominio: " + overrideKey);
                }
                if (value.length() > length) {
                    throw new IllegalArgumentException("Valor excede layout: " + code + "." + f.path("nome").asText());
                }
                String padded = numeric ? "0".repeat(length - value.length()) + value
                        : value + " ".repeat(length - value.length());
                padded.getChars(0, length, line, start);
            }
            line[0] = code.charAt(0);
            line[1] = code.charAt(1);
            lines.add(new String(line));
        }
        Charset charset = encoding(s);
        String text = String.join("\r\n", lines) + "\r\n";
        if (!charset.newEncoder().canEncode(text)) {
            throw new IllegalArgumentException("Texto nao representavel no encoding");
        }
        return text.getBytes(charset);
    }

    private static long installmentShare(long cents, int count, int number) {
        return cents / count + (number <= cents % count ? 1 : 0);
    }

    private String positional(JsonNode f, String record, int count, String movement, ScenarioSpec s,
            Map<String, Object> r) {
        String n = Synthetic.normalized(f.path("nome").asText()), type = f.path("tipo").asText();
        int length = f.path("fim").asInt() - f.path("inicio").asInt() + 1;
        if (n.startsWith("tipoderegistro")) {
            return record;
        }
        if (n.equals("filler")) {
            return type.equals("NUMERO") ? "0" : "";
        }
        if (n.startsWith("indicador")) {
            return "N";
        }
        if (type.equals("DATA")) {
            LocalDate date = n.contains("nascimento") ? LocalDate.parse(r.get("birthDate").toString())
                    : n.contains("fim") || n.contains("final") ? LocalDate.parse(r.get("endDate").toString())
                            : n.contains("cancelamento") || n.contains("emissao")
                                    ? LocalDate.parse(r.getOrDefault("effectDate", r.get("startDate")).toString())
                                    : LocalDate.parse(r.get("startDate").toString());
            String format = f.path("format").asText("");
            return date.format(DateTimeFormatter.ofPattern(
                    format.equalsIgnoreCase("YYYY-MM-DD") ? "yyyy-MM-dd" : length == 8 ? "ddMMyyyy" : "dd/MM/yyyy"));
        }
        if (n.contains("quantidade") && n.contains("registro")) {
            return String.valueOf(count);
        }
        if (n.contains("sequencial")) {
            return "1";
        }
        if (n.equals("tipoarquivo")) {
            return record.equals("HE") ? switch (movement) {
                case "PARCELA" -> "COBR";
                case "COMISSAO" -> "COMISS";
                case "RECUSA" -> "DEV";
                default -> "ENDOSS";
            } : "";
        }
        if (n.contains("destinodoarquivo")) {
            return "HDICORRET";
        }
        if (n.contains("identificacaoarquivo")) {
            return "EMISSAO DE PROPOSTAS";
        }
        if (n.contains("codigodasucursal")) {
            return r.get("branch").toString();
        }
        if (n.contains("carteira")) {
            return r.get("portfolio").toString();
        }
        if (s.product().equals("SA") && record.equals("05") && n.equals("codigocanalvenda")) {
            return "936";
        }
        if (n.contains("numero") && n.contains("endosso") || n.equals("endosso")) {
            return r.getOrDefault("endorsementNumber", "0").toString();
        }
        if (n.contains("motivo") && n.contains("cancelamento")) {
            return r.getOrDefault("cancelReason", "0").toString();
        }
        if (n.contains("susep") || n.equals("codigodaseguradora") || n.equals("codigoseguradora")
                || n.startsWith("codigodaseguradorafixo")) {
            return r.get("insurer").toString();
        }
        if (n.contains("nomedaseguradora")) {
            return "SANTANDER AUTO";
        }
        if (n.contains("apoliceanterior")) {
            return r.get("previousPolicy").toString().replace(".", "");
        }
        if (n.equals("apolice") || n.contains("numeroapolice") || n.contains("numerodaapolice")) {
            return r.get("policyNumber").toString();
        }
        if (n.contains("proposta") && n.contains("anterior")) {
            return "";
        }
        if (n.equals("numeropropostaseguradora")) {
            return r.get("autocomparaProposal").toString();
        }
        // Converter performs StrToInt64(Copy(record05,214,10)) before inserting the proposal.
        if (s.product().equals("SA") && record.equals("05") && n.equals("numerocotacao")) {
            return r.get("autocomparaProposal").toString();
        }
        if (s.product().equals("SA") && record.equals("90")) {
            if (n.equals("textomensagem")) {
                return r.get("package") + ";0;";
            }
            if (n.equals("numerosequenciamensagem")) {
                return "01";
            }
            if (n.equals("numeroitemseguro")) {
                return "00001";
            }
            if (n.equals("numerocotacao")) {
                return r.get("autocomparaProposal").toString();
            }
        }
        if (n.contains("numeropropostaautocompara")) {
            return r.get("autocomparaProposal").toString();
        }
        if (n.startsWith("numeroproposta") || n.startsWith("numerodaproposta")
                || (n.equals("codigoproposta") || n.equals("codigodaproposta"))) {
            return r.get("proposal").toString();
        }
        if (n.contains("cpf") && !n.contains("cnpj") && (n.contains("condutor") || n.contains("conjuge"))) {
            return new Synthetic(s.seed()).cpf(n);
        }
        if (n.contains("cpf") || n.contains("cgc") || n.contains("cnpj")) {
            return r.get("cpf").toString();
        }
        if (n.contains("nome") || n.contains("razaosocial")) {
            return r.get("name").toString();
        }
        if (n.contains("cep")) {
            return r.get("postalCode").toString();
        }
        if (n.contains("fipe")) {
            return n.contains("tabela") ? "01" : r.get("fipe").toString();
        }
        if (n.contains("ano") && (n.contains("modelo") || n.contains("fabricacao"))) {
            return r.getOrDefault("modelYear", s.referenceDate().getYear() - 2).toString();
        }
        if (n.contains("logradouro")) {
            return "Rua Sintetica";
        }
        if (n.contains("bairro")) {
            return "Centro";
        }
        if (n.contains("municipio")) {
            return "Sao Paulo";
        }
        if (n.startsWith("uf")) {
            return "SP";
        }
        if (n.contains("chassi")) {
            return r.get("chassis").toString();
        }
        if (n.contains("placa")) {
            return r.get("plate").toString();
        }
        if (n.contains("operacaoorigem")) {
            return s.product().equals("ACAllianz") && movement.equals("ENDOSSO") ? "0000000009"
                    : OPERATIONS.getOrDefault(movement, "0000000001");
        }
        if (n.contains("tipocontrato") || n.contains("tipodecontrato")) {
            return s.options().containsKey("contractType") ? s.options().get("contractType").toString()
                    : switch (movement) {
                        case "ENDOSSO" -> "3";
                        case "CANCELAMENTO" -> "5";
                        case "RENOVACAO" -> "2";
                        default -> "1";
                    };
        }
        if (n.contains("tipopessoa")) {
            return r.getOrDefault("personType", "1").toString();
        }
        if (n.contains("tipouso") || n.contains("tipodeuso")) {
            return r.getOrDefault("usageCode", "1").toString();
        }
        if (n.contains("formapagamento") || n.contains("formadepagamento")) {
            return r.getOrDefault("paymentCode", "01").toString();
        }
        if (n.contains("percentual") && n.contains("comissao")) {
            return r.getOrDefault("commissionBasisPoints", "1000").toString();
        }
        if (n.contains("codigoproduto")) {
            return s.product().equals("SA") && record.equals("05") ? "1863" : r.get("productCode").toString();
        }
        if (n.contains("codigoramo") || n.equals("ramo")) {
            return length == 2 ? "04" : "0004";
        }
        if (n.contains("quantidadeparcelas") || n.contains("totaldeparcelas") || n.equals("numerodeparcelas")) {
            return r.get("installments").toString();
        }
        if (n.contains("numerodaparcela") || n.contains("numeroparcelaproposta")) {
            return r.getOrDefault("parcelNumber", "1").toString();
        }
        if (n.contains("valorpremioliquido") || n.contains("valordopremioliquido")) {
            return r.get("premiumCents").toString();
        }
        if (n.contains("valoriof") || n.equals("valordoiof")) {
            return r.get("iofCents").toString();
        }
        if (n.contains("valortotalpremio") || n.contains("valordopremiototal")) {
            return r.get("totalCents").toString();
        }
        JsonNode allowed = f.path("valoresPermitidos");
        if (allowed.isArray() && !allowed.isEmpty()) {
            return allowed.get(0).asText();
        }
        if (type.equals("NUMERO") || type.equals("DECIMAL")) {
            return "0";
        }
        if (n.startsWith("indicador")) {
            return "N";
        }
        return "";
    }

}
