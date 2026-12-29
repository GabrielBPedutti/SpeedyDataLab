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
import static br.com.speedyofficer.datalab.generation.PayloadConventions.contemOpcao;
import static br.com.speedyofficer.datalab.generation.PayloadConventions.formatarPropostaBatchSa;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;

final class BasePayloads {

    private final Catalog catalogoDeContratos;

    BasePayloads(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    private static final Map<String, String> SEGURADORA = Map.of("SA", "1589", "ACSA", "1589", "ACAllianz", "5177",
            "ACHDI", "6572", "ACZurich", "6203");

    Map<String, Object> montarIdentidade(ScenarioSpec especificacao, Synthetic dadosSinteticos) {
        Map<String, Object> valoresResolvidos = new LinkedHashMap<>();
        valoresResolvidos.put("name", dadosSinteticos.name("insured"));
        valoresResolvidos.put("cpf", dadosSinteticos.cpf("insured"));
        valoresResolvidos.put("proposal",
                especificacao.product().equals("SA") && especificacao.channel().equals("BATCH")
                        ? formatarPropostaBatchSa(
                                especificacao.options().getOrDefault("proposal", "0"
                                        + dadosSinteticos.digits("proposal", 11)).toString())
                        : "8" + dadosSinteticos.digits("proposal", 11));
        valoresResolvidos.put("autocomparaProposal", "7" + dadosSinteticos.digits("ac-proposal", 9));
        valoresResolvidos.put("policyNumber", String.valueOf(especificacao.options().getOrDefault("policyNumber",
                dadosSinteticos.digits("policy", 6))));
        valoresResolvidos.put("branch", String.valueOf(especificacao.options().getOrDefault("branch", "001")));
        if (!valoresResolvidos.get("branch").toString().matches("\\d{3}")
                || !valoresResolvidos.get("policyNumber").toString().matches("\\d{6}")) {
            throw new IllegalArgumentException("branch exige 3 digitos; policyNumber exige 6");
        }
        valoresResolvidos.put("portfolio", "904");
        valoresResolvidos.put("previousPolicy", especificacao.options().getOrDefault("existingPolicy", ""));
        if (especificacao.product().equals("SA") && especificacao.channel().equals("BATCH")) {
            valoresResolvidos.put("paymentCode", especificacao.options().getOrDefault("paymentCode", "05"));
        }
        valoresResolvidos.put("policyFull", "04." + valoresResolvidos.get("branch") + ".904."
                + valoresResolvidos.get("policyNumber"));
        valoresResolvidos.put("insurer", SEGURADORA.get(especificacao.product()));
        valoresResolvidos.put("requestInsurer",
                Map.of("SA", "0142", "ACSA", "0142", "ACAllianz", "0002", "ACHDI", "0046", "ACZurich", "0107")
                        .get(especificacao.product()));
        valoresResolvidos.put("productCode", "0904");
        valoresResolvidos.put("package", especificacao.product().equals("SA")
                ? (especificacao.profile().equals("RCF") ? "6" : "1") : "0001");
        int quantidade = lerOpcaoInteira(especificacao, "installments", 1, 1, 12);
        long premio = lerOpcaoLonga(especificacao, "premiumCents", 100000, 1, 1000000000L);
        long iof = premio * 738L / 10000L;
        valoresResolvidos.put("installments", quantidade);
        valoresResolvidos.put("premiumCents", premio);
        valoresResolvidos.put("iofCents", iof);
        valoresResolvidos.put("totalCents", premio + iof);
        valoresResolvidos.put("commissionCents", premio / 10);
        valoresResolvidos.put("startDate", especificacao.referenceDate().toString());
        valoresResolvidos.put("endDate", especificacao.referenceDate().plusYears(1).toString());
        valoresResolvidos.put("birthDate", especificacao.referenceDate().minusYears(35).toString());
        valoresResolvidos.put("plate", "TST" + dadosSinteticos.digits("plate", 4));
        valoresResolvidos.put("chassis", "9BWZZZ" + dadosSinteticos.digits("chassis", 11));
        valoresResolvidos.put("fipe", String.valueOf(especificacao.options().getOrDefault("fipe", "0053401")));
        valoresResolvidos.put("postalCode", "01310100");
        return valoresResolvidos;
    }

    private static int lerOpcaoInteira(ScenarioSpec especificacao, String chave, int definicao, int minimo, int maximo) {
        long numero = lerOpcaoLonga(especificacao, chave, definicao, minimo, maximo);
        return (int) numero;
    }

    // UsrvSantanderAuto filters long records by '050', then reads Copy(line,3,12).
    private static long lerOpcaoLonga(ScenarioSpec especificacao, String chave, long definicao, long minimo, long maximo) {
        long numero;
        try {
            numero = Long.parseLong(especificacao.options().getOrDefault(chave, definicao).toString());
        } catch (Exception excecao) {
            throw new IllegalArgumentException("Opcao invalida: " + chave);
        }
        if (numero < minimo || numero > maximo) {
            throw new IllegalArgumentException(chave + " fora dos limites");
        }

        return numero;
    }

    Map<String, Object> montarCamposJson(String contrato, ScenarioSpec especificacao, Map<String,
            Object> valoresResolvidos,
            String movimento) {
        Map<String, Object> saida = new LinkedHashMap<>();
        for (JsonNode campo : catalogoDeContratos.fields(contrato)) {
            String nome = campo.path("name").asText();
            Object valor = resolverValorLogico(campo, especificacao, valoresResolvidos, movimento);
            saida.put(nome, valor);
        }
        if (contrato.equals("PropostaRequest")) {
            List<Map<String, Object>> parcelas = new ArrayList<>();
            int quantidadeParcelas = ((Number) valoresResolvidos.get("installments")).intValue();
            long premio = ((Number) valoresResolvidos.get("premiumCents")).longValue(), iof =
                    ((Number) valoresResolvidos.get("iofCents")).longValue();
            for (int indice = 0; indice < quantidadeParcelas; indice++) {
                Map<String, Object> parcela = montarCamposJson("PropostaParcelaRequest", especificacao, valoresResolvidos,
                        movimento);
                long premioParcela = premio / quantidadeParcelas + (indice < premio % quantidadeParcelas ? 1 : 0),
                        iofParcela = iof / quantidadeParcelas + (indice < iof % quantidadeParcelas ? 1 : 0);
                parcela.put("NumeroParcelaProposta15", String.format("%04d", indice + 1));
                parcela.put("DataVencimento15", LocalDate.parse(valoresResolvidos.get("startDate").toString()).plusMonths(indice).toString());
                parcela.put("ValorPremioLiquido15", premioParcela);
                parcela.put("ValorIOF15", iofParcela);
                parcela.put("ValorTotalParcela15", premioParcela + iofParcela);
                aplicarPersonalizacoesDaRequisicao(parcela, "PropostaParcelaRequest", especificacao, indice + 1);
                parcelas.add(parcela);
            }
            saida.put("ListaParcelas", parcelas);
            List<Map<String, Object>> coberturas = new ArrayList<>();

            for (String codigo : especificacao.profile().equals("RCF") ? List.of("002", "003")
                    : List.of("001", "002", "003")) {
                Map<String, Object> cobertura = montarCamposJson("PropostaCoberturaRequest", especificacao,
                        valoresResolvidos, movimento);
                cobertura.put("CodigoCoberturaSeguro50", codigo);
                cobertura.put("ValorSeguradoCobertura50",
                        Long.parseLong(valoresResolvidos
                                .getOrDefault(codigo.equals("002") ? "materialLimitCents" : "bodilyLimitCents", 10000000L)
                                .toString()));
                aplicarPersonalizacoesDaRequisicao(cobertura, "PropostaCoberturaRequest", especificacao,
                        coberturas.size() + 1);
                coberturas.add(cobertura);
            }
            saida.put("ListaCoberturas", coberturas);
        }

        for (var personalizacao : especificacao.overrides().entrySet()) {
            if (personalizacao.getKey().startsWith("request.") || personalizacao.getKey().startsWith("batch.")
                    || personalizacao.getKey().startsWith("xml.")) {
                continue;
            }
            if (!saida.containsKey(personalizacao.getKey())) {
                if (contrato.equals("PropostaRequest")) {
                    throw new IllegalArgumentException("Override desconhecido: " + personalizacao.getKey());
                }
                continue;
            }
            saida.put(personalizacao.getKey(), personalizacao.getValue());
        }
        aplicarPersonalizacoesDaRequisicao(saida, contrato, especificacao, 0);
        return saida;
    }

    private void aplicarPersonalizacoesDaRequisicao(Map<String, Object> dados, String contrato,
            ScenarioSpec especificacao, int ocorrencia) {
        for (String prefixo : ocorrencia > 0
                ? List.of("request." + contrato + ".*.", "request." + contrato + "." + ocorrencia + ".")
                : List.of("request." + contrato + ".")) {
            for (var entrada : especificacao.overrides().entrySet()) {
                if (entrada.getKey().startsWith(prefixo)) {
                    String chave = entrada.getKey().substring(prefixo.length());
                    if (ocorrencia == 0 && chave.contains(".")) {
                        continue;
                    }
                    if (!dados.containsKey(chave)) {
                        throw new IllegalArgumentException("Campo desconhecido: " + entrada.getKey());
                    }

                    Object valor = entrada.getValue();
                    for (JsonNode campoCatalogo : catalogoDeContratos.fields(contrato)) {
                        if (campoCatalogo.path("name").asText().equals(chave) && valor != null) {
                            String tipo = campoCatalogo.path("type").asText();
                            if (List.of("Long", "Integer").contains(tipo)) {
                                valor = Long.parseLong(valor.toString());
                            } else if (List.of("Double", "BigDecimal").contains(tipo)) {
                                valor = new java.math.BigDecimal(valor.toString());
                            } else if (tipo.equals("String")) {
                                valor = valor.toString();
                            }
                        }
                    }
                    dados.put(chave, valor);
                }
            }
        }
    }

    private Object resolverValorLogico(JsonNode campoCatalogo, ScenarioSpec especificacao, Map<String,
            Object> valoresResolvidos, String movimento) {
        String chave = campoCatalogo.path("name").asText(), chaveNormalizada = Synthetic.normalized(chave);
        String tipo = campoCatalogo.path("type").asText();
        Object valor = null;
        if (tipo.startsWith("List")) {
            return new ArrayList<>();
        }
        if (chaveNormalizada.startsWith("indicador")) {
            valor = "N";
        } else if (chaveNormalizada.equals("cnpjfopa") || chaveNormalizada.equals("cnpjfopa27")) {
            valor = "";
        } else if (chaveNormalizada.contains("nome") || chaveNormalizada.contains("razaosocial")) {
            valor = valoresResolvidos.get("name");
        } else if (chaveNormalizada.contains("cpf") && !chaveNormalizada.contains("cnpj") && (chaveNormalizada
                .contains("condutor") || chaveNormalizada.contains("conjuge"))) {
            valor = new Synthetic(especificacao.seed()).cpf(chaveNormalizada);
        } else if (chaveNormalizada.equals("numerodocumentocondutor")) {
            valor = new Synthetic(especificacao.seed()).cpf(chaveNormalizada);
        } else if (chaveNormalizada.contains("cpf") || chaveNormalizada.contains("cnpj")
                || chaveNormalizada.equals("numerodocumento") || chaveNormalizada.equals("documento")
                || chaveNormalizada.equals("numerodocumentosegurado")) {
            valor = valoresResolvidos.get("cpf");
        } else if (chaveNormalizada.contains("numeropropostaautocompara")) {
            valor = valoresResolvidos.get("autocomparaProposal");
        } else if (chaveNormalizada.contains("numeroproposta") && chaveNormalizada.contains("anterior")) {
            valor = "";
        } else if (chaveNormalizada.contains("numeroproposta")) {
            valor = valoresResolvidos.get("proposal");
        } else if (chaveNormalizada.contains("numeroapoliceanterior")) {
            valor = valoresResolvidos.get("previousPolicy");
        } else if (chaveNormalizada.contains("chassi")) {
            valor = valoresResolvidos.get("chassis");
        } else if (chaveNormalizada.contains("placa")) {
            valor = valoresResolvidos.get("plate");
        } else if (chaveNormalizada.contains("cep")) {
            valor = valoresResolvidos.get("postalCode");
        } else if (chaveNormalizada.equals("codigofipe") || chaveNormalizada.equals("fipe")) {
            valor = valoresResolvidos.get("fipe");
        } else if (chaveNormalizada.equals("danosmateriais")) {
            valor = valoresResolvidos.getOrDefault("materialLimitCents", 10000000L);
        } else if (chaveNormalizada.equals("danoscorporais")) {
            valor = valoresResolvidos.getOrDefault("bodilyLimitCents", 10000000L);
        } else if (chaveNormalizada.equals("percentualcomissao")) {
            valor = valoresResolvidos.getOrDefault("commissionBasisPoints", 1000L);
        } else if (chaveNormalizada.equals("percentualcomissaocalculopremio06")) {
            valor = Long.parseLong(valoresResolvidos.getOrDefault("commissionBasisPoints", 1000L).toString()) * 1000000L;
        } else if (chaveNormalizada.contains("tipopessoa")) {
            valor = contemOpcao(campoCatalogo.path("allowedValues"), "13")
                    ? ("2".equals(valoresResolvidos.getOrDefault("personType", "1")) ? "14" : "13")
                    : valoresResolvidos.getOrDefault("personType", "1");
        } else if (chaveNormalizada.contains("tipousoveiculo")) {
            valor = valoresResolvidos.getOrDefault("usageCode", "1");
        } else if (chaveNormalizada.contains("formapagamento")) {
            valor = valoresResolvidos.containsKey("paymentCode")
                    ? (contemOpcao(campoCatalogo.path("allowedValues"), "01") ? valoresResolvidos.get("paymentCode")
                            : String.valueOf(Integer.parseInt(valoresResolvidos.get("paymentCode").toString())))
                    : campoCatalogo.path("allowedValues").isEmpty() ? "01"
                        : campoCatalogo.path("allowedValues").get(0).asText();
        } else if (chaveNormalizada.startsWith("data")) {
            valor = chaveNormalizada.contains("transmissao") ? especificacao.referenceDate() + " 12:00:00"
                    : chaveNormalizada.contains("nascimento") ? valoresResolvidos.get("birthDate")
                            : chaveNormalizada.contains("fim") || chaveNormalizada.contains("termino")
                                ? valoresResolvidos.get("endDate") : valoresResolvidos.get("startDate");
        } else if (chaveNormalizada.contains("quantidadeparcelas")) {
            valor = valoresResolvidos.get("installments");
        } else if (chaveNormalizada.contains("anofabricacao") || chaveNormalizada.contains("anomodelo")) {
            valor = valoresResolvidos.getOrDefault("modelYear", especificacao.referenceDate().getYear() - 2);
        } else if (chaveNormalizada.contains("valorcomissao")) {
            valor = valoresResolvidos.get("commissionCents");
        } else if (chaveNormalizada.contains("valoriof")) {
            valor = valoresResolvidos.get("iofCents");
        } else if (chaveNormalizada.contains("valorpremioliquido")) {
            valor = valoresResolvidos.get("premiumCents");
        } else if (chaveNormalizada.contains("valortotalpremio") || chaveNormalizada.contains("valortotalparcela")) {
            valor = valoresResolvidos.get("totalCents");
        } else if (chaveNormalizada.contains("codigoseguradora") && !chaveNormalizada.contains("anterior")
                || chaveNormalizada.equals("seguradora")) {
            valor = valoresResolvidos.get("requestInsurer");
        } else if (chaveNormalizada.contains("codigooperacaoorigem")) {
            valor = OPERATIONS.getOrDefault(movimento, "0000000001");
        } else if (chaveNormalizada.contains("codigoproduto")) {
            valor = valoresResolvidos.get("productCode");
        } else if (chaveNormalizada.contains("tipopacote")) {
            valor = valoresResolvidos.get("package");
        } else if (chaveNormalizada.contains("codigobanco") || chaveNormalizada.contains("numerobanco")) {
            valor = "0033";
        } else if (chaveNormalizada.contains("numeroagencia")) {
            valor = "0001";
        } else if (chaveNormalizada.contains("numerocontacorrente")) {
            valor = "0000" + "1234567" + BankAccounts.dv033("0001", "1234567");
        } else if (chaveNormalizada.contains("logradouro") || chaveNormalizada.equals("endereco")) {
            valor = "Rua Sintetica";
        } else if (chaveNormalizada.contains("bairro")) {
            valor = "Centro";
        } else if (chaveNormalizada.contains("municipio") || chaveNormalizada.equals("cidade")) {
            valor = "Sao Paulo";
        } else if (chaveNormalizada.startsWith("uf")) {
            valor = "SP";
        } else if (chaveNormalizada.contains("email")) {
            valor = "teste@example.invalid";
        } else if (chaveNormalizada.contains("ddd")) {
            valor = "011";
        } else if (chaveNormalizada.contains("prefixotelefone")) {
            valor = "9999999";
        } else if (chaveNormalizada.contains("tipotelefone")) {
            valor = "1";
        } else if (chaveNormalizada.contains("telefone") || chaveNormalizada.contains("celular")) {
            valor = "999999999";
        } else if (chaveNormalizada.contains("numerocotacao") || chaveNormalizada.contains("numerocalculo")) {
            valor = "1";
        } else if (chaveNormalizada.startsWith("indicador")) {
            valor = "N";
        } else if (chaveNormalizada.contains("codigooperacaoproposta")) {
            valor = "E";
        }
        if (valor == null) {
            JsonNode permitido = campoCatalogo.path("allowedValues");
            if (permitido.isArray() && !permitido.isEmpty()) {
                valor = permitido.get(0).asText();
            } else {
                valor = List.of("Integer", "Long", "Double", "BigDecimal").contains(tipo) ? 0L
                        : campoCatalogo.path("required").asBoolean() ? "1" : "";
            }
        }
        if (List.of("Integer", "Long", "Double", "BigDecimal").contains(tipo)) {
            try {
                return Long.parseLong(valor.toString());
            } catch (NumberFormatException excecao) {
                return 0L;
            }
        }

        return String.valueOf(valor);
    }

    String montarSoap(Map<String, Object> campos, ScenarioSpec especificacao) {
        StringBuilder interno = new StringBuilder("<xmlEntrada>");
        Map<String, String> grupos = Map.ofEntries(Map.entry("05", "registro05PropostaI"),
                Map.entry("06", "registro06PropostaII"), Map.entry("07", "registro07PropostaIII"),
                Map.entry("08", "registro08PagadorTerceiro"), Map.entry("10", "registro10SeguradoI"),
                Map.entry("11", "registro11SeguradoII"), Map.entry("13", "registro13PessoaFisica"),
                Map.entry("20", "registro20AutoI"), Map.entry("21", "registro21AutoII"),
                Map.entry("22", "registro22AutoIII"), Map.entry("24", "registro24CartaoDeCredito"),
                Map.entry("25", "registro25Acessorios"), Map.entry("26", "registro26Condutores"),
                Map.entry("27", "registro27Contatos"), Map.entry("28", "registro28CoCorretorAssemelhado"),
                Map.entry("90", "registro90Mensagens"));
        for (String chave : List.of("CodigoSeguradora", "DataTransmissaoProposta", "NumeroProposta05")) {
            escreverTag(interno, converterParaMinusculas(chave), campos.get(chave));
        }

        for (String sufixo : new TreeSet<>(grupos.keySet())) {
            interno.append('<').append(grupos.get(sufixo)).append('>');
            for (var itemDoMapa : campos.entrySet()) {
                if (itemDoMapa.getKey().endsWith(sufixo) && !itemDoMapa.getKey().equals("NumeroProposta05")) {
                    escreverTag(interno, itemDoMapa.getKey().startsWith("xml.") ? itemDoMapa.getKey().substring(4)
                            : converterParaMinusculas(itemDoMapa.getKey()),
                            itemDoMapa.getValue());
                }
            }
            interno.append("</").append(grupos.get(sufixo)).append('>');
        }

        for (String lista : List.of("ListaParcelas", "ListaCoberturas")) {
            String registro = lista.equals("ListaParcelas") ? "registro15Parcelas" : "registro50Cobertura";
            Object itens = campos.get(lista);
            if (itens instanceof List<?> entradas) {
                for (Object entrada : entradas) {
                    if (entrada instanceof Map<?, ?> linha) {
                        interno.append('<').append(registro).append('>');
                        for (var itemDoMapa : linha.entrySet()) {
                            escreverTag(interno, converterParaMinusculas(itemDoMapa.getKey().toString()).replace("-",
                                    ""), itemDoMapa.getValue());
                        }
                        interno.append("</").append(registro).append('>');
                    }
                }
            }
        }
        interno.append("</xmlEntrada>");
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><soapenv:Envelope xmlns:soapenv=\"http://schemas.xmlsoap.org/soap/envelope/\"><soapenv:Body><m:processaProposta xmlns:m=\"urn:propostaIntf-Iproposta\"><xmlEntrada>"
                + escaparTexto(interno.toString())
                    + "</xmlEntrada></m:processaProposta></soapenv:Body></soapenv:Envelope>";
    }

    private String converterParaMinusculas(String texto) {
        return Character.toLowerCase(texto.charAt(0)) + texto.substring(1);
    }

    private static void escreverTag(StringBuilder texto, String chave, Object valor) {
        if (chave.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            texto.append('<')
                    .append(chave)
                    .append('>')
                    .append(escaparTexto(String.valueOf(valor)))
                    .append("</")
                    .append(chave)
                    .append('>');
        }
    }

    static String escaparTexto(String texto) {
        return texto.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    byte[] montarRegistroBatch(String identificadorLayout, String movimento, ScenarioSpec especificacao, Map<String,
            Object> valores) {
        return new BatchPayloadWriter(catalogoDeContratos).montarRegistroBatch(identificadorLayout, movimento,
                especificacao, valores);
    }
}
