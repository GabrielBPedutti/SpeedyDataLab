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

    private final Catalog catalogoDeContratos;

    public Validator(Catalog catalogo) {
        catalogoDeContratos = catalogo;
    }

    public ValidationResult validate(ScenarioBundle bundle, boolean base) {
        List<Check> verificacoes = new ArrayList<>();
        if (!base) {
            Set<String> concluidos = new HashSet<>();
            Set<String> nomes = new HashSet<>();

            for (Artifact artefato : bundle.artifacts()) {
                nomes.add(artefato.name());
            }

            for (Step passo : bundle.steps()) {
                if (!concluidos.add(passo.id()) || passo.id().endsWith("-duplicate")) {
                    registrarErro(verificacoes, "JOURNEY_DUPLICATE", passo.id(), "Ocorrencia duplicada por mutacao");
                }

                for (String dependencia : passo.dependsOn()) {
                    if (!concluidos.contains(dependencia) || dependencia.equals(passo.id())) {
                        registrarErro(verificacoes, "JOURNEY_REFERENCE", passo.id(),
                                "Pre-condicao ausente ou fora de ordem: " + dependencia);
                    }
                }

                for (String nomeArtefato : passo.artifacts()) {
                    if (!nomes.contains(nomeArtefato)) {
                        registrarErro(verificacoes, "JOURNEY_ARTIFACT", passo.id(), "Artefato referenciado ausente");
                    }
                }
            }
        }

        for (Artifact artefato : bundle.artifacts()) {
            byte[] bytes = Base64.getDecoder().decode(base ? artefato.baseContentBase64() : artefato.contentBase64());
            if (!Synthetic.hash(bytes).equals(base ? artefato.baseSha256() : artefato.sha256())) {
                registrarErro(verificacoes, "HASH", artefato.name(), "Hash divergente");
            }
            String texto;
            try {
                texto = Charset.forName(artefato.encoding())
                        .newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes))
                        .toString();
            } catch (CharacterCodingException excecao) {
                registrarErro(verificacoes, "ENCODING", artefato.name(), "Bytes incompatíveis com " + artefato.encoding());
                continue;
            }
            if (texto.indexOf('\0') >= 0) {
                registrarErro(verificacoes, "CONTROL", artefato.name(), "Byte NUL inesperado");
            }

            try {
                if (artefato.format().equals("JSON")) {
                    ObjectMapper estrito = Catalog.JSON.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
                    JsonNode no = estrito.readTree(texto);
                    if (no == null || !no.isObject()) {
                        throw new IOException("Raiz deve ser objeto");
                    }

                    String contrato = switch (artefato.movement()) {
                        case "COTACAO" -> "CotacaoRequest";
                        case "CRIVO" -> "CrivoRequest";
                        case "VISTORIA" -> "VistoriaRequest";
                        default -> "PropostaRequest";
                    };

                    for (JsonNode campoCatalogo : catalogoDeContratos.fields(contrato)) {
                        String chave = campoCatalogo.path("name").asText();
                        JsonNode noJson = no.get(chave);
                        if (campoCatalogo.path("required").asBoolean()
                                && (noJson == null || noJson.isNull() || (noJson.isTextual()
                                    && noJson.asText().isBlank()))) {
                            registrarErro(verificacoes, "REQUIRED", artefato.name() + ":" + chave,
                                    "Campo obrigatório ausente ou vazio");
                        }
                        if (noJson == null || noJson.isNull() || noJson.asText().isEmpty()) {
                            continue;
                        }
                        if (campoCatalogo.hasNonNull("maxLength")
                                && noJson.asText().length() > campoCatalogo.path("maxLength").asInt()) {
                            registrarErro(verificacoes, "LENGTH", artefato.name() + ":" + chave,
                                    "Tamanho acima do contrato");
                        }

                        JsonNode dominio = campoCatalogo.path("allowedValues");
                        if (dominio.isArray() && !dominio.isEmpty()) {
                            boolean pertenceAoDominio = false;
                            for (JsonNode definicaoCampo : dominio) {
                                if (definicaoCampo.asText().equals(noJson.asText()) || (noJson.isIntegralNumber()
                                        && definicaoCampo.asText().matches("\\d+")
                                        && Long.parseLong(definicaoCampo.asText()) == noJson.asLong())) {
                                    pertenceAoDominio = true;
                                }
                            }
                            if (!pertenceAoDominio) {
                                registrarErro(verificacoes, "DOMAIN", artefato.name() + ":" + chave,
                                        "Valor fora do dominio");
                            }
                        }

                        String tipo = campoCatalogo.path("type").asText();
                        if ((tipo.equals("Long") || tipo.equals("Integer")) && !noJson.isIntegralNumber()) {
                            registrarErro(verificacoes, "TYPE", artefato.name() + ":" + chave, "Valor deve ser inteiro");
                        }
                        if (tipo.equals("String") && !noJson.isTextual()) {
                            registrarErro(verificacoes, "TYPE", artefato.name() + ":" + chave, "Valor deve ser texto");
                        }
                    }
                    validarValoresFinanceiros(no, verificacoes, artefato.name());
                } else if (artefato.format().equals("XML")) {
                    var fabrica = DocumentBuilderFactory.newInstance();
                    fabrica.setNamespaceAware(true);
                    fabrica.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                    fabrica.setFeature("http://xml.org/sax/features/external-general-entities", false);
                    fabrica.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
                    var construtor = fabrica.newDocumentBuilder();
                    construtor.setErrorHandler(new org.xml.sax.helpers.DefaultHandler() {

                        @Override
                        public void fatalError(SAXParseException excecao) throws SAXException {
                            throw excecao;
                        }

                        @Override
                        public void error(SAXParseException excecao) throws SAXException {
                            throw excecao;
                        }
                    });
                    var documento = construtor.parse(new ByteArrayInputStream(bytes));
                    if (!"xmlEntrada".equals(documento.getDocumentElement().getLocalName())) {
                        if (!"http://schemas.xmlsoap.org/soap/envelope/"
                                .equals(documento.getDocumentElement().getNamespaceURI())) {
                            registrarErro(verificacoes, "NAMESPACE", artefato.name(), "Namespace SOAP inválido");
                        }

                        var interno = documento.getElementsByTagName("xmlEntrada");
                        if (interno.getLength() != 1) {
                            registrarErro(verificacoes, "XML_PARAMETER", artefato.name(), "Esperado um xmlEntrada");
                        } else {
                            construtor.parse(new InputSource(new StringReader(interno.item(0).getTextContent())));
                        }
                    }
                    if (base) {
                        for (Step passo : bundle.steps()) {
                            if (passo.artifacts().contains(artefato.name())
                                    && bundle.resolved().containsKey(passo.id() + ".payload")) {
                                validarValoresFinanceiros(Catalog.JSON.valueToTree(bundle.resolved().get(passo.id()
                                        + ".payload")),
                                        verificacoes, artefato.name());
                            }
                        }
                    }
                } else {
                    validarBatch(artefato, texto, verificacoes, bundle.spec().product());
                }
            } catch (Exception excecao) {
                registrarErro(verificacoes, "SYNTAX", artefato.name(), "Documento ou estrutura inválida: "
                        + excecao.getClass().getSimpleName());
            }
        }
        verificacoes.add(new Check("RUNTIME_REQUIRED", "INFO", "bundle",
                "Validacao estatica nao certifica cadastro, persistencia ou aceite de negocio."));
        return new ValidationResult(verificacoes.stream().noneMatch(verificacao ->
                verificacao.severity().equals("ERROR")), "STATIC",
                List.copyOf(verificacoes));
    }

    private void validarValoresFinanceiros(JsonNode noJson, List<Check> verificacoes, String alvo) {
        if (!noJson.has("ListaParcelas")) {
            return;
        }

        long total = 0, premio = 0, iof = 0;
        for (JsonNode perfilJson : noJson.path("ListaParcelas")) {
            total += perfilJson.path("ValorTotalParcela15").asLong();
            premio += perfilJson.path("ValorPremioLiquido15").asLong();
            iof += perfilJson.path("ValorIOF15").asLong();
        }
        if (total != noJson.path("ValorTotalPremio06").asLong() || premio != noJson.path("ValorPremioLiquido06").asLong()
                || iof != noJson.path("ValorIOF06").asLong()) {
            registrarErro(verificacoes, "TOTALS", alvo, "Soma das parcelas difere dos totais");
        }
        if (noJson.path("QuantidadeParcelas05").asInt() != noJson.path("ListaParcelas").size()) {
            registrarErro(verificacoes, "INSTALLMENTS", alvo, "Quantidade de parcelas divergente");
        }

        try {
            if (LocalDate.parse(noJson.path("DataInicioVigenciaProposta05").asText())
                    .isAfter(LocalDate.parse(noJson.path("DataFimVigenciaProposta05").asText()))) {
                registrarErro(verificacoes, "DATES", alvo, "Vigencias inconsistentes");
            }
        } catch (Exception excecao) {
            registrarErro(verificacoes, "DATES", alvo, "Data invalida");
        }
    }

    private void validarBatch(Artifact artefato, String texto, List<Check> verificacoes, String produto) {
        String identificador = catalogoDeContratos.layoutFor(produto, artefato.movement(), artefato.direction());
        JsonNode layout = catalogoDeContratos.layout(identificador);
        String[] linhas = texto.split("\\r\\n", -1);
        int quantidade = linhas.length - (texto.endsWith("\r\n") ? 1 : 0);
        int quantidadeCabecalhos = 0;
        Set<String> presente = new HashSet<>();
        var tiposPessoa = Record13Layouts.originalTypes(texto);
        boolean saFinanciado = produto.equals("SA") && artefato.direction().equals("IDA") && Arrays.stream(linhas)
                .anyMatch(linhaRegistro -> linhaRegistro.startsWith("05") && linhaRegistro.length() >= 57
                    && linhaRegistro.substring(53, 57).equals("1863"));
        Set<String> coberturasSa = new HashSet<>();
        Set<String> pagamentosSa = new HashSet<>();
        boolean documentoSa = produto.equals("SA") && artefato.direction().equals("VOLTA")
                && identificador.endsWith("Apolice");
        Map<String, Long> valoresCt = new HashMap<>();
        long totalCr = 0, premioCr = 0, iofCr = 0;
        int quantidadeCr = 0;
        Set<Long> numerosCr = new HashSet<>();

        for (int indice = 0; indice < quantidade; indice++) {
            String linha = linhas[indice];
            String alvo = artefato.name() + ":" + (indice + 1);
            if (linha.length() < 2) {
                registrarErro(verificacoes, "EMPTY_LINE", alvo, "Linha vazia ou curta");
                continue;
            }

            String codigo = linha.substring(0, 2);
            presente.add(codigo);
            JsonNode registro = null;

            for (JsonNode registroCatalogo : layout.path("registros")) {
                if (registroCatalogo.path("codigo").asText().equals(codigo)) {
                    registro = registroCatalogo;
                }
            }
            if (registro == null) {
                registrarErro(verificacoes, "RECORD", alvo, "Registro desconhecido");
                continue;
            }

            try {
                registro = codigo.equals("13") && Record13Layouts.supports(identificador)
                        ? Record13Layouts.view(identificador, tiposPessoa.getOrDefault(linha.substring(2, 14),
                            "UNKNOWN"), linha)
                        : PositionalVariants.record(identificador, registro, linha);
            } catch (IllegalArgumentException excecao) {
                registrarErro(verificacoes, "WIDTH", alvo, excecao.getMessage());
                continue;
            }
            if (codigo.equals("HE") || codigo.equals("01")) {
                quantidadeCabecalhos++;
                if (indice != 0) {
                    registrarErro(verificacoes, "HEADER", alvo, "Header fora da primeira linha");
                }
            }

            int largura = 0;
            for (JsonNode campoCatalogo : registro.path("campos")) {
                largura = Math.max(largura, campoCatalogo.path("fim").asInt());
            }
            if (linha.length() != largura) {
                registrarErro(verificacoes, "WIDTH", alvo, "Comprimento esperado " + largura + ", recebido "
                        + linha.length());
                continue;
            }
            if (documentoSa && codigo.equals("CR")) {
                quantidadeCr++;
            }

            Map<String, Long> valoresCr = new HashMap<>();
            if (produto.equals("SA") && artefato.direction().equals("VOLTA") && codigo.equals("HE")) {
                if (!linha.substring(10, 20).equals("0000001589")) {
                    registrarErro(verificacoes, "SA_DOC_INSURER", alvo,
                            "Header exige1589 numerico nas posicoes11-20, com zeros a esquerda");
                }
                if (!linha.substring(20, 30).matches("\\d{10}")
                        || Long.parseLong(linha.substring(20, 30)) > Integer.MAX_VALUE) {
                    registrarErro(verificacoes, "SA_DOC_SEQUENCE", alvo,
                            "Sequencial exige10 digitos dentro do limite Integer Delphi");
                }
                if (linha.substring(2, 10).isBlank()) {
                    registrarErro(verificacoes, "SA_DOC_DATE", alvo, "Data do header obrigatoria");
                }

                String esperado = switch (artefato.movement()) {
                    case "PARCELA" -> "COBRAN";
                    case "COMISSAO" -> "COMISS";
                    case "RECUSA" -> "DEV   ";
                    default -> "ENDOSS";
                };
                if (!linha.substring(43, 49).equals(esperado)) {
                    registrarErro(verificacoes, "SA_DOC_TYPE", alvo, "Tipo de arquivo incompativel com movimento");
                }
            }

            for (JsonNode campoCatalogo : registro.path("campos")) {
                int inicio = campoCatalogo.path("inicio").asInt() - 1, fim = campoCatalogo.path("fim").asInt();
                String bruto = linha.substring(inicio, fim), valor = bruto.trim();
                String tipo = campoCatalogo.path("tipo").asText();
                if (produto.equals("SA") && artefato.direction().equals("IDA")) {
                    String campo = Synthetic.normalized(campoCatalogo.path("nome").asText());
                    if (campo.equals("numeroproposta") && !bruto.matches("0\\d{11}")) {
                        registrarErro(verificacoes, "SA_PROPOSAL", alvo + ":" + campoCatalogo.path("nome").asText(),
                                "Proposta deve ocupar 12 digitos com zero inicial para o parser V4");
                    }
                    if (codigo.equals("05") && campo.equals("numerocotacao") && !bruto.matches("\\d{10}")) {
                        registrarErro(verificacoes, "SA_QUOTATION", alvo + ":" + campoCatalogo.path("nome").asText(),
                                "Cotacao deve ocupar 10 digitos para StrToInt64 do conversor V4");
                    }
                    if (codigo.equals("05") && campo.equals("codigocanalvenda")) {
                        boolean canalNoDominio = false;
                        for (JsonNode campoContrato : catalogoDeContratos.fields("PropostaRequest")) {
                            if (campoContrato.path("name").asText().equals("CodigoCanalVenda05")) {
                                for (JsonNode permitido : campoContrato.path("allowedValues")) {
                                    if (permitido.asText().equals(bruto)) {
                                        canalNoDominio = true;
                                    }
                                }
                            }
                        }
                        if (!bruto.matches("\\d{3}") || !canalNoDominio) {
                            registrarErro(verificacoes, "SA_SALES_CHANNEL", alvo + ":"
                                    + campoCatalogo.path("nome").asText(),
                                    "Canal exige 3 digitos do dominio CanalDeVenda; cadastro SQL deve existir no ambiente");
                        }
                    }
                    if (List.of("06", "15").contains(codigo) && campo.equals("codigoformapagamento")) {
                        pagamentosSa.add(bruto);
                        if (!Set.of("02", "05", "06").contains(bruto)) {
                            registrarErro(verificacoes, "SA_PAYMENT", alvo + ":" + campoCatalogo.path("nome").asText(),
                                    "Pagamento SA batch exige02/05/06 para depara Santander->MCS->HDI");
                        }
                    }
                    if (saFinanciado && codigo.equals("90") && campo.equals("textomensagem")
                            && !valor.split(";", -1)[0].matches("\\d+")) {
                        registrarErro(verificacoes, "SA_PACKAGE", alvo + ":" + campoCatalogo.path("nome").asText(),
                                "Mensagem90 deve iniciar com pacote numerico seguido de campos separados por ponto e virgula");
                    }
                    if (saFinanciado && codigo.equals("50") && campo.equals("codigocoberturaseguro")) {
                        coberturasSa.add(valor);
                    }
                    if (codigo.equals("05") && campo.equals("codigoproduto") && !Set
                            .of("1863", "1585", "1586", "1760", "1761", "1724", "0255", "0256", "0995", "1050", "1770",
                                    "1771", "1948")
                            .contains(valor)) {
                        registrarErro(verificacoes, "SA_PRODUCT", alvo + ":" + campoCatalogo.path("nome").asText(),
                                "Produto rejeitado por TPropostaTipada.ValidaProdutoAuto");
                    }
                }
                if ((tipo.equals("NUMERO") || tipo.equals("DECIMAL")) && !valor.matches("[+-]?\\d+(?:[.,]\\d+)?")) {
                    registrarErro(verificacoes, "NUMBER", alvo + ":" + campoCatalogo.path("nome").asText(),
                            "Numero invalido");
                }
                if (tipo.equals("DATA") && !valor.isEmpty()) {
                    try {
                        LocalDate.parse(valor, DateTimeFormatter
                                .ofPattern(campoCatalogo.path("format").asText("").equalsIgnoreCase("YYYY-MM-DD")
                                    ? "uuuu-MM-dd"
                                        : valor.length() == 8 ? "ddMMuuuu" : "dd/MM/uuuu")
                                .withResolverStyle(ResolverStyle.STRICT));
                    } catch (Exception excecao) {
                        registrarErro(verificacoes, "DATE", alvo + ":" + campoCatalogo.path("nome").asText(),
                                "Data invalida");
                    }
                }

                String nome = campoCatalogo.path("nome").asText();
                if ((codigo.equals("01") && nome.equals("quantidadeRegistrosArquivo"))
                        || (codigo.equals("TR") && nome.equals("quantidadeRegistrosMovimento"))) {
                    if (!valor.matches("\\d+") || Long.parseLong(valor) != quantidade) {
                        registrarErro(verificacoes, "COUNT", alvo, "Contagem divergente");
                    }
                }
                if (produto.equals("SA") && artefato.direction().equals("VOLTA")) {
                    String campo = Synthetic.normalized(nome);
                    if (documentoSa && bruto.matches("\\d+") && bruto.length() <= 15) {
                        long valorMonetario = Long.parseLong(bruto);
                        if (codigo.equals("CT")) {
                            valoresCt.put(campo, valorMonetario);
                        }
                        if (codigo.equals("CR")) {
                            valoresCr.put(campo, valorMonetario);
                            if (campo.equals("valordovencimento")) {
                                totalCr += valorMonetario;
                                if (valorMonetario == 0) {
                                    registrarErro(verificacoes, "SA_DOC_INSTALLMENT_VALUE", alvo,
                                            "Valor total da parcela deve ser positivo");
                                }
                            }
                            if (campo.equals("valorliquido")) {
                                premioCr += valorMonetario;
                            }
                            if (campo.equals("valoriof")) {
                                iofCr += valorMonetario;
                            }
                            if (campo.equals("numeroparcela") && (valorMonetario < 1 || !numerosCr.add(valorMonetario))) {
                                registrarErro(verificacoes, "SA_DOC_INSTALLMENT_NUMBER", alvo,
                                        "Numero de parcela invalido ou duplicado");
                            }
                        }
                    }
                    if (codigo.equals("TR") && campo.equals("quantidadederegistrosdemovimento")
                            && (!bruto.matches("\\d+") || Long.parseLong(bruto) != quantidade)) {
                        registrarErro(verificacoes, "COUNT", alvo, "Trailer deve contar todas as linhas, incluindo HE/TR");
                    }
                    if (codigo.equals("CT") && campo.startsWith("codigodotipodecontrato")
                            && !Set.of("01", "02", "03", "05", "06").contains(bruto)) {
                        registrarErro(verificacoes, "SA_DOC_CONTRACT", alvo,
                                "Contrato DOC exige01/02/03/05/06 no parser SA");
                    }
                    if (campo.equals("codigodaproposta") && (!bruto.matches("\\d+") || bruto.matches("0+"))) {
                        registrarErro(verificacoes, "SA_DOC_PROPOSAL", alvo,
                                "Proposta do retorno deve ser numerica e diferente de zero");
                    }
                }
            }
            if (documentoSa && codigo.equals("CR")
                    && valoresCr.getOrDefault("valordovencimento", -1L) != valoresCr.getOrDefault("valorliquido", -2L)
                            + valoresCr.getOrDefault("valoriof", -3L) + valoresCr.getOrDefault("valoradicional", -4L)) {
                registrarErro(verificacoes, "SA_DOC_INSTALLMENT_TOTALS", alvo,
                        "Total do CR deve ser premio liquido + IOF + adicional");
            }
        }
        if (documentoSa) {
            if (quantidadeCr == 0 || valoresCt.getOrDefault("numerodeparcelas", -1L) != quantidadeCr
                    || numerosCr.size() != quantidadeCr || !numerosCr.contains((long) quantidadeCr)) {
                registrarErro(verificacoes, "SA_DOC_INSTALLMENTS", artefato.name(),
                        "Quantidade/numeracao dos CR difere das parcelas CT");
            }
            if (totalCr != premioCr + iofCr || premioCr != valoresCt.getOrDefault("valordopremioliquido", -1L)
                    || iofCr != valoresCt.getOrDefault("valordoiof", -1L)
                    || totalCr != valoresCt.entrySet()
                            .stream()
                            .filter(itemDoMapa -> itemDoMapa.getKey().startsWith("valordopremiototal"))
                            .mapToLong(Map.Entry::getValue)
                            .findFirst()
                            .orElse(-1L)) {
                registrarErro(verificacoes, "SA_DOC_INSTALLMENT_TOTALS", artefato.name(),
                        "Soma de premio/IOF/total dos CR difere do CT");
            }
        }
        if (quantidadeCabecalhos != 1) {
            registrarErro(verificacoes, "HEADER", artefato.name(), "Esperado um header");
        }
        if (pagamentosSa.size() > 1) {
            registrarErro(verificacoes, "SA_PAYMENT_MISMATCH", artefato.name(),
                    "Proposta e parcelas devem ter o mesmo codigo de pagamento");
        }

        Set<String> obrigatorio = new HashSet<>();
        if (artefato.direction().equals("IDA")) {
            obrigatorio.addAll(List.of("01", "05", "06", "10", "20", "21", "50"));
        } else if (identificador.contains("ParcelaComissao")) {
            obrigatorio.addAll(List.of("01", "05", "15"));
        } else if (identificador.contains("Parcela")) {
            obrigatorio.addAll(List.of("HE", "P2", "TR"));
        } else if (identificador.contains("Comissao")) {
            obrigatorio.addAll(List.of("HE", "C4", "TR"));
        } else if (identificador.contains("PropostasRecusadas")) {
            obrigatorio.addAll(produto.equals("ACAllianz") ? List.of("01", "02") : List.of("HE", "CL", "CE", "TR"));
        } else {
            obrigatorio.addAll(produto.equals("ACAllianz") ? List.of("01", "05") : List.of("HE", "CL", "CT", "TR"));
        }

        for (String codigo : obrigatorio) {
            if (!presente.contains(codigo)) {
                registrarErro(verificacoes, "RECORD_MISSING", artefato.name(),
                        "Registro necessário ao cenário ausente: " + codigo);
            }
        }
        if (saFinanciado) {
            if (!presente.contains("90")) {
                registrarErro(verificacoes, "RECORD_MISSING", artefato.name(),
                        "Registro90 obrigatorio para emissao SA financiado");
            }
            if (!coberturasSa.containsAll(Set.of("203", "204"))) {
                registrarErro(verificacoes, "SA_COVERAGE", artefato.name(),
                        "Danos materiais/corporais exigem coberturas203/204 no parser V4");
            }
        }

        boolean temTrailer = false;
        for (JsonNode registroCatalogo : layout.path("registros")) {
            if (registroCatalogo.path("codigo").asText().equals("TR")) {
                temTrailer = true;
            }
        }
        if (temTrailer && (quantidade == 0 || !linhas[quantidade - 1].startsWith("TR"))) {
            registrarErro(verificacoes, "TRAILER", artefato.name(), "Trailer TR ausente");
        }
    }

    private static void registrarErro(List<Check> verificacoes, String codigo, String alvo, String mensagem) {
        verificacoes.add(new Check(codigo, "ERROR", alvo, mensagem));
    }
}
