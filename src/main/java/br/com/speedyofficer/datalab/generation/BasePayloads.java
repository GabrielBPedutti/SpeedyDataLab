package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.BankAccounts;
import br.com.speedyofficer.datalab.identity.Synthetic;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static br.com.speedyofficer.datalab.generation.PayloadConventions.OPERATIONS;
import static br.com.speedyofficer.datalab.generation.PayloadConventions.contains;
import static br.com.speedyofficer.datalab.generation.PayloadConventions.saBatchProposal;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;

final class BasePayloads {

    private final Catalog catalog;

    BasePayloads(Catalog catalog) {
        this.catalog = catalog;
    }

    private static final Map<String, String> INSURER = Map.of("SA", "1589", "ACSA", "1589", "ACAllianz", "5177",
            "ACHDI", "6572", "ACZurich", "6203");

    Map<String, Object> identity(ScenarioSpec s, Synthetic r) {
        Map<String, Object> x = new LinkedHashMap<>();
        x.put("name", r.name("insured"));
        x.put("cpf", r.cpf("insured"));
        x.put("proposal",
                s.product().equals("SA") && s.channel().equals("BATCH")
                        ? saBatchProposal(
                                s.options().getOrDefault("proposal", "0" + r.digits("proposal", 11)).toString())
                        : "8" + r.digits("proposal", 11));
        x.put("autocomparaProposal", "7" + r.digits("ac-proposal", 9));
        x.put("policyNumber", String.valueOf(s.options().getOrDefault("policyNumber", r.digits("policy", 6))));
        x.put("branch", String.valueOf(s.options().getOrDefault("branch", "001")));
        if (!x.get("branch").toString().matches("\\d{3}") || !x.get("policyNumber").toString().matches("\\d{6}")) {
            throw new IllegalArgumentException("branch exige 3 digitos; policyNumber exige 6");
        }
        x.put("portfolio", "904");
        x.put("previousPolicy", s.options().getOrDefault("existingPolicy", ""));
        if (s.product().equals("SA") && s.channel().equals("BATCH")) {
            x.put("paymentCode", s.options().getOrDefault("paymentCode", "05"));
        }
        x.put("policyFull", "04." + x.get("branch") + ".904." + x.get("policyNumber"));
        x.put("insurer", INSURER.get(s.product()));
        x.put("requestInsurer",
                Map.of("SA", "0142", "ACSA", "0142", "ACAllianz", "0002", "ACHDI", "0046", "ACZurich", "0107")
                        .get(s.product()));
        x.put("productCode", "0904");
        x.put("package", s.product().equals("SA") ? (s.profile().equals("RCF") ? "6" : "1") : "0001");
        int count = intOption(s, "installments", 1, 1, 12);
        long premium = longOption(s, "premiumCents", 100000, 1, 1000000000L);
        long iof = premium * 738L / 10000L;
        x.put("installments", count);
        x.put("premiumCents", premium);
        x.put("iofCents", iof);
        x.put("totalCents", premium + iof);
        x.put("commissionCents", premium / 10);
        x.put("startDate", s.referenceDate().toString());
        x.put("endDate", s.referenceDate().plusYears(1).toString());
        x.put("birthDate", s.referenceDate().minusYears(35).toString());
        x.put("plate", "TST" + r.digits("plate", 4));
        x.put("chassis", "9BWZZZ" + r.digits("chassis", 11));
        x.put("fipe", String.valueOf(s.options().getOrDefault("fipe", "0053401")));
        x.put("postalCode", "01310100");
        return x;
    }

    private static int intOption(ScenarioSpec s, String key, int def, int min, int max) {
        long n = longOption(s, key, def, min, max);
        return (int) n;
    }

    // UsrvSantanderAuto filters long records by '050', then reads Copy(line,3,12).
    private static long longOption(ScenarioSpec s, String key, long def, long min, long max) {
        long n;
        try {
            n = Long.parseLong(s.options().getOrDefault(key, def).toString());
        } catch (Exception e) {
            throw new IllegalArgumentException("Opcao invalida: " + key);
        }
        if (n < min || n > max) {
            throw new IllegalArgumentException(key + " fora dos limites");
        }
        return n;
    }

    Map<String, Object> jsonFields(String contract, ScenarioSpec s, Map<String, Object> r, String movement) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (JsonNode field : catalog.fields(contract)) {
            String name = field.path("name").asText();
            Object value = logical(field, s, r, movement);
            out.put(name, value);
        }
        if (contract.equals("PropostaRequest")) {
            List<Map<String, Object>> installments = new ArrayList<>();
            int n = ((Number) r.get("installments")).intValue();
            long prem = ((Number) r.get("premiumCents")).longValue(), iof = ((Number) r.get("iofCents")).longValue();
            for (int i = 0; i < n; i++) {
                Map<String, Object> p = jsonFields("PropostaParcelaRequest", s, r, movement);
                long pp = prem / n + (i < prem % n ? 1 : 0), pi = iof / n + (i < iof % n ? 1 : 0);
                p.put("NumeroParcelaProposta15", String.format("%04d", i + 1));
                p.put("DataVencimento15", LocalDate.parse(r.get("startDate").toString()).plusMonths(i).toString());
                p.put("ValorPremioLiquido15", pp);
                p.put("ValorIOF15", pi);
                p.put("ValorTotalParcela15", pp + pi);
                applyRequestOverrides(p, "PropostaParcelaRequest", s, i + 1);
                installments.add(p);
            }
            out.put("ListaParcelas", installments);
            List<Map<String, Object>> coverage = new ArrayList<>();
            for (String code : s.profile().equals("RCF") ? List.of("002", "003") : List.of("001", "002", "003")) {
                Map<String, Object> p = jsonFields("PropostaCoberturaRequest", s, r, movement);
                p.put("CodigoCoberturaSeguro50", code);
                p.put("ValorSeguradoCobertura50",
                        Long.parseLong(r
                                .getOrDefault(code.equals("002") ? "materialLimitCents" : "bodilyLimitCents", 10000000L)
                                .toString()));
                applyRequestOverrides(p, "PropostaCoberturaRequest", s, coverage.size() + 1);
                coverage.add(p);
            }
            out.put("ListaCoberturas", coverage);
        }
        for (var override : s.overrides().entrySet()) {
            if (override.getKey().startsWith("request.") || override.getKey().startsWith("batch.")
                    || override.getKey().startsWith("xml.")) {
                continue;
            }
            if (!out.containsKey(override.getKey())) {
                if (contract.equals("PropostaRequest")) {
                    throw new IllegalArgumentException("Override desconhecido: " + override.getKey());
                }
                continue;
            }
            out.put(override.getKey(), override.getValue());
        }
        applyRequestOverrides(out, contract, s, 0);
        return out;
    }

    private void applyRequestOverrides(Map<String, Object> data, String contract, ScenarioSpec s, int occurrence) {
        for (String prefix : occurrence > 0
                ? List.of("request." + contract + ".*.", "request." + contract + "." + occurrence + ".")
                : List.of("request." + contract + ".")) {
            for (var entry : s.overrides().entrySet()) {
                if (entry.getKey().startsWith(prefix)) {
                    String key = entry.getKey().substring(prefix.length());
                    if (occurrence == 0 && key.contains(".")) {
                        continue;
                    }
                    if (!data.containsKey(key)) {
                        throw new IllegalArgumentException("Campo desconhecido: " + entry.getKey());
                    }
                    Object value = entry.getValue();
                    for (JsonNode f : catalog.fields(contract)) {
                        if (f.path("name").asText().equals(key) && value != null) {
                            String type = f.path("type").asText();
                            if (List.of("Long", "Integer").contains(type)) {
                                value = Long.parseLong(value.toString());
                            } else if (List.of("Double", "BigDecimal").contains(type)) {
                                value = new java.math.BigDecimal(value.toString());
                            } else if (type.equals("String")) {
                                value = value.toString();
                            }
                        }
                    }
                    data.put(key, value);
                }
            }
        }
    }

    private Object logical(JsonNode f, ScenarioSpec s, Map<String, Object> r, String movement) {
        String key = f.path("name").asText(), n = Synthetic.normalized(key);
        String typ = f.path("type").asText();
        Object v = null;
        if (typ.startsWith("List")) {
            return new ArrayList<>();
        }
        if (n.startsWith("indicador")) {
            v = "N";
        } else if (n.equals("cnpjfopa") || n.equals("cnpjfopa27")) {
            v = "";
        } else if (n.contains("nome") || n.contains("razaosocial")) {
            v = r.get("name");
        } else if (n.contains("cpf") && !n.contains("cnpj") && (n.contains("condutor") || n.contains("conjuge"))) {
            v = new Synthetic(s.seed()).cpf(n);
        } else if (n.equals("numerodocumentocondutor")) {
            v = new Synthetic(s.seed()).cpf(n);
        } else if (n.contains("cpf") || n.contains("cnpj") || n.equals("numerodocumento") || n.equals("documento")
                || n.equals("numerodocumentosegurado")) {
            v = r.get("cpf");
        } else if (n.contains("numeropropostaautocompara")) {
            v = r.get("autocomparaProposal");
        } else if (n.contains("numeroproposta") && n.contains("anterior")) {
            v = "";
        } else if (n.contains("numeroproposta")) {
            v = r.get("proposal");
        } else if (n.contains("numeroapoliceanterior")) {
            v = r.get("previousPolicy");
        } else if (n.contains("chassi")) {
            v = r.get("chassis");
        } else if (n.contains("placa")) {
            v = r.get("plate");
        } else if (n.contains("cep")) {
            v = r.get("postalCode");
        } else if (n.equals("codigofipe") || n.equals("fipe")) {
            v = r.get("fipe");
        } else if (n.equals("danosmateriais")) {
            v = r.getOrDefault("materialLimitCents", 10000000L);
        } else if (n.equals("danoscorporais")) {
            v = r.getOrDefault("bodilyLimitCents", 10000000L);
        } else if (n.equals("percentualcomissao")) {
            v = r.getOrDefault("commissionBasisPoints", 1000L);
        } else if (n.equals("percentualcomissaocalculopremio06")) {
            v = Long.parseLong(r.getOrDefault("commissionBasisPoints", 1000L).toString()) * 1000000L;
        } else if (n.contains("tipopessoa")) {
            v = contains(f.path("allowedValues"), "13") ? ("2".equals(r.getOrDefault("personType", "1")) ? "14" : "13")
                    : r.getOrDefault("personType", "1");
        } else if (n.contains("tipousoveiculo")) {
            v = r.getOrDefault("usageCode", "1");
        } else if (n.contains("formapagamento")) {
            v = r.containsKey("paymentCode")
                    ? (contains(f.path("allowedValues"), "01") ? r.get("paymentCode")
                            : String.valueOf(Integer.parseInt(r.get("paymentCode").toString())))
                    : f.path("allowedValues").isEmpty() ? "01" : f.path("allowedValues").get(0).asText();
        } else if (n.startsWith("data")) {
            v = n.contains("transmissao") ? s.referenceDate() + " 12:00:00"
                    : n.contains("nascimento") ? r.get("birthDate")
                            : n.contains("fim") || n.contains("termino") ? r.get("endDate") : r.get("startDate");
        } else if (n.contains("quantidadeparcelas")) {
            v = r.get("installments");
        } else if (n.contains("anofabricacao") || n.contains("anomodelo")) {
            v = r.getOrDefault("modelYear", s.referenceDate().getYear() - 2);
        } else if (n.contains("valorcomissao")) {
            v = r.get("commissionCents");
        } else if (n.contains("valoriof")) {
            v = r.get("iofCents");
        } else if (n.contains("valorpremioliquido")) {
            v = r.get("premiumCents");
        } else if (n.contains("valortotalpremio") || n.contains("valortotalparcela")) {
            v = r.get("totalCents");
        } else if (n.contains("codigoseguradora") && !n.contains("anterior") || n.equals("seguradora")) {
            v = r.get("requestInsurer");
        } else if (n.contains("codigooperacaoorigem")) {
            v = OPERATIONS.getOrDefault(movement, "0000000001");
        } else if (n.contains("codigoproduto")) {
            v = r.get("productCode");
        } else if (n.contains("tipopacote")) {
            v = r.get("package");
        } else if (n.contains("codigobanco") || n.contains("numerobanco")) {
            v = "0033";
        } else if (n.contains("numeroagencia")) {
            v = "0001";
        } else if (n.contains("numerocontacorrente")) {
            v = "0000" + "1234567" + BankAccounts.dv033("0001", "1234567");
        } else if (n.contains("logradouro") || n.equals("endereco")) {
            v = "Rua Sintetica";
        } else if (n.contains("bairro")) {
            v = "Centro";
        } else if (n.contains("municipio") || n.equals("cidade")) {
            v = "Sao Paulo";
        } else if (n.startsWith("uf")) {
            v = "SP";
        } else if (n.contains("email")) {
            v = "teste@example.invalid";
        } else if (n.contains("ddd")) {
            v = "011";
        } else if (n.contains("prefixotelefone")) {
            v = "9999999";
        } else if (n.contains("tipotelefone")) {
            v = "1";
        } else if (n.contains("telefone") || n.contains("celular")) {
            v = "999999999";
        } else if (n.contains("numerocotacao") || n.contains("numerocalculo")) {
            v = "1";
        } else if (n.startsWith("indicador")) {
            v = "N";
        } else if (n.contains("codigooperacaoproposta")) {
            v = "E";
        }
        if (v == null) {
            JsonNode allowed = f.path("allowedValues");
            if (allowed.isArray() && !allowed.isEmpty()) {
                v = allowed.get(0).asText();
            } else {
                v = List.of("Integer", "Long", "Double", "BigDecimal").contains(typ) ? 0L
                        : f.path("required").asBoolean() ? "1" : "";
            }
        }
        if (List.of("Integer", "Long", "Double", "BigDecimal").contains(typ)) {
            try {
                return Long.parseLong(v.toString());
            } catch (NumberFormatException e) {
                return 0L;
            }
        }
        return String.valueOf(v);
    }

    String soap(Map<String, Object> fields, ScenarioSpec s) {
        StringBuilder inner = new StringBuilder("<xmlEntrada>");
        Map<String, String> groups = Map.ofEntries(Map.entry("05", "registro05PropostaI"),
                Map.entry("06", "registro06PropostaII"), Map.entry("07", "registro07PropostaIII"),
                Map.entry("08", "registro08PagadorTerceiro"), Map.entry("10", "registro10SeguradoI"),
                Map.entry("11", "registro11SeguradoII"), Map.entry("13", "registro13PessoaFisica"),
                Map.entry("20", "registro20AutoI"), Map.entry("21", "registro21AutoII"),
                Map.entry("22", "registro22AutoIII"), Map.entry("24", "registro24CartaoDeCredito"),
                Map.entry("25", "registro25Acessorios"), Map.entry("26", "registro26Condutores"),
                Map.entry("27", "registro27Contatos"), Map.entry("28", "registro28CoCorretorAssemelhado"),
                Map.entry("90", "registro90Mensagens"));
        for (String key : List.of("CodigoSeguradora", "DataTransmissaoProposta", "NumeroProposta05")) {
            tag(inner, lower(key), fields.get(key));
        }
        for (String suffix : new TreeSet<>(groups.keySet())) {
            inner.append('<').append(groups.get(suffix)).append('>');
            for (var f : fields.entrySet()) {
                if (f.getKey().endsWith(suffix) && !f.getKey().equals("NumeroProposta05")) {
                    tag(inner, f.getKey().startsWith("xml.") ? f.getKey().substring(4) : lower(f.getKey()),
                            f.getValue());
                }
            }
            inner.append("</").append(groups.get(suffix)).append('>');
        }
        for (String list : List.of("ListaParcelas", "ListaCoberturas")) {
            String record = list.equals("ListaParcelas") ? "registro15Parcelas" : "registro50Cobertura";
            Object items = fields.get(list);
            if (items instanceof List<?> entries) {
                for (Object entry : entries) {
                    if (entry instanceof Map<?, ?> row) {
                        inner.append('<').append(record).append('>');
                        for (var f : row.entrySet()) {
                            tag(inner, lower(f.getKey().toString()).replace("-", ""), f.getValue());
                        }
                        inner.append("</").append(record).append('>');
                    }
                }
            }
        }
        inner.append("</xmlEntrada>");
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><soapenv:Envelope xmlns:soapenv=\"http://schemas.xmlsoap.org/soap/envelope/\"><soapenv:Body><m:processaProposta xmlns:m=\"urn:propostaIntf-Iproposta\"><xmlEntrada>"
                + escape(inner.toString()) + "</xmlEntrada></m:processaProposta></soapenv:Body></soapenv:Envelope>";
    }

    private String lower(String s) {
        return Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    private static void tag(StringBuilder s, String key, Object value) {
        if (key.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            s.append('<')
                    .append(key)
                    .append('>')
                    .append(escape(String.valueOf(value)))
                    .append("</")
                    .append(key)
                    .append('>');
        }
    }

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    byte[] batch(String layoutId, String movement, ScenarioSpec spec, Map<String, Object> values) {
        return new BatchPayloadWriter(catalog).batch(layoutId, movement, spec, values);
    }
}
