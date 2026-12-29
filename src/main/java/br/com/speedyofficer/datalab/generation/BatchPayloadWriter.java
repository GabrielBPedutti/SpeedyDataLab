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
import static br.com.speedyofficer.datalab.generation.PayloadConventions.contemOpcao;
import static br.com.speedyofficer.datalab.generation.PayloadConventions.obterCodificacao;
import static br.com.speedyofficer.datalab.generation.PayloadConventions.formatarPropostaBatchSa;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;

/** Creates fixed-width artifacts from the selected product layout. */
final class BatchPayloadWriter {

    private final Catalog catalogoDeContratos;

    BatchPayloadWriter(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    byte[] montarRegistroBatch(String identificadorLayout, String movimento, ScenarioSpec especificacao, Map<String,
            Object> valores) {
        JsonNode layout = catalogoDeContratos.layout(identificadorLayout);
        List<String> codigos = switch (identificadorLayout) {
            case "santander-emissao-propostas" ->
                List.of("01", "05", "06", "10", "11", "15", "20", "21", "22", "26", "27", "50");
            case "hdi-baixa-parcelas-1589" -> List.of("HE", "P2", "TR");
            case "hdi-comissao-1589" -> List.of("HE", "C4", "TR");
            case "hdi-recusa-propostas-1589" -> List.of("HE", "CL", "CE", "IE", "TR");
            default -> List.of("HE", "CL", "CT", "CR", "IT", "CC", "TR");
        };
        if (identificadorLayout.endsWith("-TProcesso")) {
            codigos = List.of("01", "05", "06", "10", "11", "15", "20", "21", "22", "26", "27", "50");
        } else if (identificadorLayout.contains("5177")) {
            codigos = identificadorLayout.endsWith("ParcelaComissao") ? List.of("01", "05", "15")
                    : identificadorLayout.endsWith("PropostasRecusadas") ? List.of("01", "02")
                            : List.of("01", "05", "06", "15", "20", "21", "26", "50");
        } else if (identificadorLayout.endsWith("Parcela")) {
            codigos = List.of("HE", "P2", "TR");
        } else if (identificadorLayout.endsWith("Comissao")) {
            codigos = List.of("HE", "C4", "TR");
        } else if (identificadorLayout.endsWith("PropostasRecusadas")) {
            codigos = List.of("HE", "CL", "CE", "IE", "TR");
        }

        String direcao = identificadorLayout.equals(catalogoDeContratos.layoutFor(especificacao.product(), movimento,
                "IDA"))
                ? "IDA" : "VOLTA";
        codigos = new ArrayList<>(codigos);
        if (especificacao.product().equals("SA") && direcao.equals("IDA")) {
            codigos.add("90");
        }

        for (String chave : especificacao.overrides().keySet()) {
            if (chave.startsWith("batch." + direcao + ".")) {
                String codigo = chave.split("\\.")[2];
                if (!codigos.contains(codigo)) {
                    int posicaoInsercao = codigos.indexOf("TR");
                    codigos.add(posicaoInsercao < 0 ? codigos.size() : posicaoInsercao, codigo);
                }
            }
        }

        List<String> expandido = new ArrayList<>();
        for (String codigo : codigos) {
            int copias = codigo.equals("15") || especificacao.product().equals("SA") && direcao.equals("VOLTA")
                    && codigo.equals("CR")
                    ? ((Number) valores.get("installments")).intValue()
                    : codigo.equals("50") || codigo.equals("CC") ? (especificacao.profile().equals("RCF") ? 2 : 3) : 1;
            for (int indice = 0; indice < copias; indice++) {
                expandido.add(codigo);
            }
        }
        codigos = expandido;
        Map<String, Integer> ocorrencias = new HashMap<>();
        List<String> linhas = new ArrayList<>();

        for (String codigo : codigos) {
            int ocorrencia = ocorrencias.merge(codigo, 1, Integer::sum);
            JsonNode registro = null;

            for (JsonNode registroCatalogo : layout.path("registros")) {
                if (registroCatalogo.path("codigo").asText().equals(codigo)) {
                    registro = registroCatalogo;
                }
            }
            if (registro == null) {
                throw new IllegalStateException("Registro ausente " + codigo);
            }
            if (codigo.equals("13") && Record13Layouts.supports(identificadorLayout)) {
                registro = Record13Layouts.generated(identificadorLayout,
                        "2".equals(valores.getOrDefault("personType", "1").toString()) ? "J" : "F");
                var camposAtivos = new HashSet<String>();

                for (JsonNode campo : registro.path("campos")) {
                    camposAtivos.add(campo.path("nome").asText());
                }

                for (String personalizacao : especificacao.overrides().keySet()) {
                    if (personalizacao.startsWith("batch." + direcao + ".13.")
                            && !camposAtivos.contains(personalizacao.substring(("batch." + direcao + ".13.").length())
                                    .replaceFirst("\\[[0-9]+\\]$", ""))) {
                        throw new IllegalArgumentException(
                                "Campo registro13 fora da variante PF/PJ selecionada: " + personalizacao);
                    }
                }
            }

            int largura = 0;
            for (JsonNode campoCatalogo : registro.path("campos")) {
                largura = Math.max(largura, campoCatalogo.path("fim").asInt());
            }
            char[] linha = new char[largura];
            Arrays.fill(linha, ' ');

            for (JsonNode campoCatalogo : registro.path("campos")) {
                int inicio = campoCatalogo.path("inicio").asInt() - 1, comprimento =
                        campoCatalogo.path("fim").asInt() - inicio;
                String valor = montarRegistroPosicional(campoCatalogo, codigo, codigos.size(), movimento,
                        especificacao, valores);
                boolean numerico = List.of("NUMERO", "DECIMAL").contains(campoCatalogo.path("tipo").asText());
                String chave = Synthetic.normalized(campoCatalogo.path("nome").asText());
                if (especificacao.product().equals("SA") && direcao.equals("VOLTA")) {
                    if (chave.equals("codigodaproposta")) {
                        valor = valores.get("proposal").toString();
                    }
                    if (codigo.equals("HE")) {
                        if (chave.contains("susep")) {
                            valor = "1589";
                            numerico = true;
                        }
                        if (chave.startsWith("tipodearquivo")) {
                            valor = switch (movimento) {
                                case "PARCELA" -> "COBRAN";
                                case "COMISSAO" -> "COMISS";
                                case "RECUSA" -> "DEV";
                                default -> "ENDOSS";
                            };
                        }
                        if (chave.startsWith("horadegeracao")) {
                            valor = "000000";
                        }
                    }
                    if (chave.equals("numerosequencialdalinha")) {
                        valor = String.valueOf(linhas.size() + 1);
                    }
                    if (codigo.equals("CT")) {
                        int quantidadeParcelas = ((Number) valores.get("installments")).intValue();
                        long premio = ((Number) valores.get("premiumCents")).longValue(),
                                iof = ((Number) valores.get("iofCents")).longValue();
                        if (chave.startsWith("codigodotipodecontrato")) {
                            valor = especificacao.options().containsKey("contractType")
                                    ? especificacao.options().get("contractType").toString()
                                    : switch (movimento) {
                                        case "ENDOSSO" -> "3";
                                        case "CANCELAMENTO" -> "5";
                                        case "RENOVACAO" -> "2";
                                        default -> "1";
                                    };
                        }
                        if (chave.startsWith("codigodaformadepagamento")) {
                            valor = valores.getOrDefault("paymentCode", "05").toString().equals("06") ? "20"
                                    : valores.getOrDefault("paymentCode", "05").toString();
                        }
                        if (chave.equals("numerodeparcelas")) {
                            valor = valores.get("installments").toString();
                        }
                        if (chave.startsWith("valordopremiototal")) {
                            valor = valores.get("totalCents").toString();
                        }
                        if (chave.equals("valordoiof")) {
                            valor = String.valueOf(iof);
                        }
                        if (chave.equals("valordaprimeiraparcela")) {
                            valor = String.valueOf(ratearParcela(premio, quantidadeParcelas, 1) + ratearParcela(iof,
                                    quantidadeParcelas, 1));
                        }
                        if (chave.equals("valordasdemaisparcelas")) {
                            valor = String.valueOf(
                                    quantidadeParcelas == 1 ? 0 : ratearParcela(premio, quantidadeParcelas, 2)
                                            + ratearParcela(iof, quantidadeParcelas, 2));
                        }
                        if (chave.equals("diaparapagamentodasdemaisparcelas")) {
                            valor = String.valueOf(LocalDate.parse(valores.get("startDate").toString()).getDayOfMonth());
                        }
                        if (chave.equals("renovacaoativa")) {
                            valor = movimento.equals("RENOVACAO") ? "S" : "N";
                        }
                    }
                    if (codigo.equals("CR")) {
                        int quantidadeParcelas = ((Number) valores.get("installments")).intValue();
                        long premioParcela = ratearParcela(((Number) valores.get("premiumCents")).longValue(),
                                quantidadeParcelas, ocorrencia),
                                iofParcela = ratearParcela(((Number) valores.get("iofCents")).longValue(),
                                        quantidadeParcelas, ocorrencia);
                        if (chave.equals("numeroparcela")) {
                            valor = String.valueOf(ocorrencia);
                        }
                        if (chave.equals("valordovencimento")) {
                            valor = String.valueOf(premioParcela + iofParcela);
                        }
                        if (chave.equals("valorliquido")) {
                            valor = String.valueOf(premioParcela);
                        }
                        if (chave.equals("valoriof")) {
                            valor = String.valueOf(iofParcela);
                        }
                        if (chave.equals("valoradicional")) {
                            valor = "0";
                        }
                        if (chave.startsWith("datadovencimento")) {
                            valor = LocalDate.parse(valores.get("startDate").toString())
                                    .plusMonths(ocorrencia - 1)
                                    .format(DateTimeFormatter.ofPattern("ddMMyyyy"));
                        }
                    }
                }
                if (codigo.equals("15")) {
                    int quantidadeParcelas = ((Number) valores.get("installments")).intValue();
                    long premio = ((Number) valores.get("premiumCents")).longValue(),
                            iof = ((Number) valores.get("iofCents")).longValue();
                    long premioParcela = premio / quantidadeParcelas + (ocorrencia <= premio % quantidadeParcelas ? 1 : 0),
                            iofParcela = iof / quantidadeParcelas + (ocorrencia <= iof % quantidadeParcelas ? 1 : 0);
                    if (chave.contains("numeroparcela") || chave.contains("numerodaparcela")) {
                        valor = String.valueOf(ocorrencia);
                    } else if (chave.contains("valorpremioliquido")) {
                        valor = String.valueOf(premioParcela);
                    } else if (chave.contains("valoriof")) {
                        valor = String.valueOf(iofParcela);
                    } else if (chave.contains("valortotalparcela")) {
                        valor = String.valueOf(premioParcela + iofParcela);
                    } else if (chave.contains("datavencimento")) {
                        valor = LocalDate.parse(valores.get("startDate").toString())
                                .plusMonths(ocorrencia - 1)
                                .format(DateTimeFormatter.ofPattern(
                                        campoCatalogo.path("format").asText().equalsIgnoreCase("YYYY-MM-DD") ? "yyyy-MM-dd"
                                                : comprimento == 8 ? "ddMMyyyy" : "dd/MM/yyyy"));
                    }
                }
                if (codigo.equals("50") && chave.contains("codigocobertura")) {
                    valor = String.format("%03d", ocorrencia + (especificacao.profile().equals("RCF") ? 1 : 0));
                }
                if (especificacao.product().equals("SA") && direcao.equals("IDA") && codigo.equals("50")
                        && chave.equals("codigocoberturaseguro")) {
                    valor = List.of("198", "203", "204").get(ocorrencia - 1 + (especificacao.profile().equals("RCF")
                            ? 1 : 0));
                }
                if (codigo.equals("CC") && chave.equals("codigodacobertura")) {
                    valor = String.format("%04d", ocorrencia + (especificacao.profile().equals("RCF") ? 1 : 0));
                }
                if ((codigo.equals("CC") && chave.equals("valordaimportanciasegurada"))
                        || (codigo.equals("50") && chave.contains("valorsegurado"))) {
                    int cobertura = ocorrencia + (especificacao.profile().equals("RCF") ? 1 : 0);
                    valor = valores.getOrDefault(cobertura == 2 ? "materialLimitCents" : "bodilyLimitCents", 10000000L)
                            .toString();
                }
                if (codigo.equals("CC") && chave.equals("valordopremio")) {
                    int quantidadeCoberturas = especificacao.profile().equals("RCF") ? 2 : 3;
                    long total = ((Number) valores.get("premiumCents")).longValue();
                    valor = String.valueOf(total / quantidadeCoberturas + (ocorrencia <= total % quantidadeCoberturas
                            ? 1 : 0));
                }

                String chavePersonalizada = "batch." + direcao + "." + codigo + "." + campoCatalogo.path("nome").asText();
                if (especificacao.overrides().containsKey(chavePersonalizada)) {
                    valor = String.valueOf(especificacao.overrides().get(chavePersonalizada));
                }
                if (especificacao.overrides().containsKey(chavePersonalizada + "[" + ocorrencia + "]")) {
                    valor = String.valueOf(especificacao.overrides().get(chavePersonalizada + "[" + ocorrencia + "]"));
                }
                if (especificacao.product().equals("SA") && direcao.equals("IDA") && chave.equals("numeroproposta")) {
                    valor = formatarPropostaBatchSa(valor);
                }
                if (!campoCatalogo.path("valoresPermitidos").isEmpty() && !valor.isBlank()
                        && !contemOpcao(campoCatalogo.path("valoresPermitidos"), valor)) {
                    throw new IllegalArgumentException("Valor fora do dominio: " + chavePersonalizada);
                }
                if (valor.length() > comprimento) {
                    throw new IllegalArgumentException("Valor excede layout: " + codigo + "."
                            + campoCatalogo.path("nome").asText());
                }

                String preenchido = numerico ? "0".repeat(comprimento - valor.length()) + valor
                        : valor + " ".repeat(comprimento - valor.length());
                preenchido.getChars(0, comprimento, linha, inicio);
            }
            linha[0] = codigo.charAt(0);
            linha[1] = codigo.charAt(1);
            linhas.add(new String(linha));
        }

        Charset codificacao = obterCodificacao(especificacao);
        String texto = String.join("\r\n", linhas) + "\r\n";
        if (!codificacao.newEncoder().canEncode(texto)) {
            throw new IllegalArgumentException("Texto nao representavel no encoding");
        }

        return texto.getBytes(codificacao);
    }

    private static long ratearParcela(long centavos, int quantidade, int numero) {
        return centavos / quantidade + (numero <= centavos % quantidade ? 1 : 0);
    }

    private String montarRegistroPosicional(JsonNode campoCatalogo, String registro, int quantidade, String movimento,
            ScenarioSpec especificacao,
            Map<String, Object> valoresResolvidos) {
        String nomeNormalizado = Synthetic.normalized(campoCatalogo.path("nome").asText()), tipo =
                campoCatalogo.path("tipo").asText();
        int comprimento = campoCatalogo.path("fim").asInt() - campoCatalogo.path("inicio").asInt() + 1;
        if (nomeNormalizado.startsWith("tipoderegistro")) {
            return registro;
        }
        if (nomeNormalizado.equals("filler")) {
            return tipo.equals("NUMERO") ? "0" : "";
        }
        if (nomeNormalizado.startsWith("indicador")) {
            return "N";
        }
        if (tipo.equals("DATA")) {
            LocalDate data = nomeNormalizado.contains("nascimento")
                    ? LocalDate.parse(valoresResolvidos.get("birthDate").toString())
                    : nomeNormalizado.contains("fim") || nomeNormalizado.contains("final")
                        ? LocalDate.parse(valoresResolvidos.get("endDate").toString())
                            : nomeNormalizado.contains("cancelamento") || nomeNormalizado.contains("emissao")
                                    ? LocalDate.parse(valoresResolvidos.getOrDefault("effectDate",
                                        valoresResolvidos.get("startDate")).toString())
                                    : LocalDate.parse(valoresResolvidos.get("startDate").toString());
            String formato = campoCatalogo.path("format").asText("");
            return data.format(DateTimeFormatter.ofPattern(
                    formato.equalsIgnoreCase("YYYY-MM-DD") ? "yyyy-MM-dd" : comprimento == 8 ? "ddMMyyyy" : "dd/MM/yyyy"));
        }
        if (nomeNormalizado.contains("quantidade") && nomeNormalizado.contains("registro")) {
            return String.valueOf(quantidade);
        }
        if (nomeNormalizado.contains("sequencial")) {
            return "1";
        }
        if (nomeNormalizado.equals("tipoarquivo")) {
            return registro.equals("HE") ? switch (movimento) {
                case "PARCELA" -> "COBR";
                case "COMISSAO" -> "COMISS";
                case "RECUSA" -> "DEV";
                default -> "ENDOSS";
            } : "";
        }
        if (nomeNormalizado.contains("destinodoarquivo")) {
            return "HDICORRET";
        }
        if (nomeNormalizado.contains("identificacaoarquivo")) {
            return "EMISSAO DE PROPOSTAS";
        }
        if (nomeNormalizado.contains("codigodasucursal")) {
            return valoresResolvidos.get("branch").toString();
        }
        if (nomeNormalizado.contains("carteira")) {
            return valoresResolvidos.get("portfolio").toString();
        }
        if (especificacao.product().equals("SA") && registro.equals("05") && nomeNormalizado.equals("codigocanalvenda")) {
            return "936";
        }
        if (nomeNormalizado.contains("numero") && nomeNormalizado.contains("endosso")
                || nomeNormalizado.equals("endosso")) {
            return valoresResolvidos.getOrDefault("endorsementNumber", "0").toString();
        }
        if (nomeNormalizado.contains("motivo") && nomeNormalizado.contains("cancelamento")) {
            return valoresResolvidos.getOrDefault("cancelReason", "0").toString();
        }
        if (nomeNormalizado.contains("susep") || nomeNormalizado.equals("codigodaseguradora")
                || nomeNormalizado.equals("codigoseguradora")
                || nomeNormalizado.startsWith("codigodaseguradorafixo")) {
            return valoresResolvidos.get("insurer").toString();
        }
        if (nomeNormalizado.contains("nomedaseguradora")) {
            return "SANTANDER AUTO";
        }
        if (nomeNormalizado.contains("apoliceanterior")) {
            return valoresResolvidos.get("previousPolicy").toString().replace(".", "");
        }
        if (nomeNormalizado.equals("apolice") || nomeNormalizado.contains("numeroapolice") || nomeNormalizado
                .contains("numerodaapolice")) {
            return valoresResolvidos.get("policyNumber").toString();
        }
        if (nomeNormalizado.contains("proposta") && nomeNormalizado.contains("anterior")) {
            return "";
        }
        if (nomeNormalizado.equals("numeropropostaseguradora")) {
            return valoresResolvidos.get("autocomparaProposal").toString();
        }
        // Converter performs StrToInt64(Copy(record05,214,10)) before inserting the proposal.
        if (especificacao.product().equals("SA") && registro.equals("05") && nomeNormalizado.equals("numerocotacao")) {
            return valoresResolvidos.get("autocomparaProposal").toString();
        }
        if (especificacao.product().equals("SA") && registro.equals("90")) {
            if (nomeNormalizado.equals("textomensagem")) {
                return valoresResolvidos.get("package") + ";0;";
            }
            if (nomeNormalizado.equals("numerosequenciamensagem")) {
                return "01";
            }
            if (nomeNormalizado.equals("numeroitemseguro")) {
                return "00001";
            }
            if (nomeNormalizado.equals("numerocotacao")) {
                return valoresResolvidos.get("autocomparaProposal").toString();
            }
        }
        if (nomeNormalizado.contains("numeropropostaautocompara")) {
            return valoresResolvidos.get("autocomparaProposal").toString();
        }
        if (nomeNormalizado.startsWith("numeroproposta") || nomeNormalizado.startsWith("numerodaproposta")
                || (nomeNormalizado.equals("codigoproposta") || nomeNormalizado.equals("codigodaproposta"))) {
            return valoresResolvidos.get("proposal").toString();
        }
        if (nomeNormalizado.contains("cpf") && !nomeNormalizado.contains("cnpj") && (nomeNormalizado
                .contains("condutor") || nomeNormalizado.contains("conjuge"))) {
            return new Synthetic(especificacao.seed()).cpf(nomeNormalizado);
        }
        if (nomeNormalizado.contains("cpf") || nomeNormalizado.contains("cgc") || nomeNormalizado.contains("cnpj")) {
            return valoresResolvidos.get("cpf").toString();
        }
        if (nomeNormalizado.contains("nome") || nomeNormalizado.contains("razaosocial")) {
            return valoresResolvidos.get("name").toString();
        }
        if (nomeNormalizado.contains("cep")) {
            return valoresResolvidos.get("postalCode").toString();
        }
        if (nomeNormalizado.contains("fipe")) {
            return nomeNormalizado.contains("tabela") ? "01" : valoresResolvidos.get("fipe").toString();
        }
        if (nomeNormalizado.contains("ano") && (nomeNormalizado.contains("modelo") || nomeNormalizado
                .contains("fabricacao"))) {
            return valoresResolvidos.getOrDefault("modelYear", especificacao.referenceDate().getYear() - 2).toString();
        }
        if (nomeNormalizado.contains("logradouro")) {
            return "Rua Sintetica";
        }
        if (nomeNormalizado.contains("bairro")) {
            return "Centro";
        }
        if (nomeNormalizado.contains("municipio")) {
            return "Sao Paulo";
        }
        if (nomeNormalizado.startsWith("uf")) {
            return "SP";
        }
        if (nomeNormalizado.contains("chassi")) {
            return valoresResolvidos.get("chassis").toString();
        }
        if (nomeNormalizado.contains("placa")) {
            return valoresResolvidos.get("plate").toString();
        }
        if (nomeNormalizado.contains("operacaoorigem")) {
            return especificacao.product().equals("ACAllianz") && movimento.equals("ENDOSSO") ? "0000000009"
                    : OPERATIONS.getOrDefault(movimento, "0000000001");
        }
        if (nomeNormalizado.contains("tipocontrato") || nomeNormalizado.contains("tipodecontrato")) {
            return especificacao.options().containsKey("contractType")
                    ? especificacao.options().get("contractType").toString()
                    : switch (movimento) {
                        case "ENDOSSO" -> "3";
                        case "CANCELAMENTO" -> "5";
                        case "RENOVACAO" -> "2";
                        default -> "1";
                    };
        }
        if (nomeNormalizado.contains("tipopessoa")) {
            return valoresResolvidos.getOrDefault("personType", "1").toString();
        }
        if (nomeNormalizado.contains("tipouso") || nomeNormalizado.contains("tipodeuso")) {
            return valoresResolvidos.getOrDefault("usageCode", "1").toString();
        }
        if (nomeNormalizado.contains("formapagamento") || nomeNormalizado.contains("formadepagamento")) {
            return valoresResolvidos.getOrDefault("paymentCode", "01").toString();
        }
        if (nomeNormalizado.contains("percentual") && nomeNormalizado.contains("comissao")) {
            return valoresResolvidos.getOrDefault("commissionBasisPoints", "1000").toString();
        }
        if (nomeNormalizado.contains("codigoproduto")) {
            return especificacao.product().equals("SA") && registro.equals("05") ? "1863"
                    : valoresResolvidos.get("productCode").toString();
        }
        if (nomeNormalizado.contains("codigoramo") || nomeNormalizado.equals("ramo")) {
            return comprimento == 2 ? "04" : "0004";
        }
        if (nomeNormalizado.contains("quantidadeparcelas") || nomeNormalizado.contains("totaldeparcelas")
                || nomeNormalizado.equals("numerodeparcelas")) {
            return valoresResolvidos.get("installments").toString();
        }
        if (nomeNormalizado.contains("numerodaparcela") || nomeNormalizado.contains("numeroparcelaproposta")) {
            return valoresResolvidos.getOrDefault("parcelNumber", "1").toString();
        }
        if (nomeNormalizado.contains("valorpremioliquido") || nomeNormalizado.contains("valordopremioliquido")) {
            return valoresResolvidos.get("premiumCents").toString();
        }
        if (nomeNormalizado.contains("valoriof") || nomeNormalizado.equals("valordoiof")) {
            return valoresResolvidos.get("iofCents").toString();
        }
        if (nomeNormalizado.contains("valortotalpremio") || nomeNormalizado.contains("valordopremiototal")) {
            return valoresResolvidos.get("totalCents").toString();
        }

        JsonNode permitido = campoCatalogo.path("valoresPermitidos");
        if (permitido.isArray() && !permitido.isEmpty()) {
            return permitido.get(0).asText();
        }
        if (tipo.equals("NUMERO") || tipo.equals("DECIMAL")) {
            return "0";
        }
        if (nomeNormalizado.startsWith("indicador")) {
            return "N";
        }

        return "";
    }

}
