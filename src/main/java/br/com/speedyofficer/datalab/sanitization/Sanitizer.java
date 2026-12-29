package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.BatchDiagnostic;
import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.catalog.Record13Layouts;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.normalizarNome;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.obterPolitica;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.isDadoSensivelPreservado;

/** Selective pseudonymization. Source bytes and correspondence tables are never persisted. */
public final class Sanitizer {

    public record Input(String format, String contract, String layout, String encoding, String contentBase64,
            String project) {

        public Input(String format, String contract, String layout, String encoding, String contentBase64) {
            this(format, contract, layout, encoding, contentBase64, null);
        }
    }

    public record Request(List<Input> files, List<String> preserveFields, Map<String, String> documentTypes,
            List<String> preserveFieldPaths) {

        public Request(List<Input> files, List<String> fields, Map<String, String> types) {
            this(files, fields, types, null);
        }

        public Request(List<Input> files, List<String> preserveFields) {
            this(files, preserveFields, null);
        }
    }

    public record Change(int file, String field, String action, String reason) {
    }

    public record Edit(int file, int startByte, int endByte, int replacementBytes, String reason) {
    }

    public record Output(String name, String format, String encoding, String contentBase64, String sha256,
            List<Edit> edits) {
    }

    public record Result(List<Output> files, List<Change> report, List<String> warnings) {
    }

    private final Catalog catalogoDeContratos;
    private final ExportContracts contratosDeExportacao = new ExportContracts();
    private final Path arquivoDeRegras;
    private final JsonSanitizer sanitizadorJson;
    private final XmlSanitizer sanitizadorXml;
    private final BatchSanitizer sanitizadorBatch;
    private final ObservationSanitizer tratamentoDeMensagens;
    private final ExportSanitizer sanitizadorDeExportacao;

    public Sanitizer(Catalog catalogo) {
        this(catalogo, Path.of(System.getProperty("speedy.sensitiveRules", "sensitive-rules.json")));
    }

    Sanitizer(Catalog catalogo, Path caminhoDasRegras) {
        this.catalogoDeContratos = catalogo;
        this.arquivoDeRegras = caminhoDasRegras;
        this.sanitizadorJson = new JsonSanitizer(catalogo);
        this.sanitizadorXml = new XmlSanitizer(catalogo);
        this.sanitizadorBatch = new BatchSanitizer(catalogo);
        this.tratamentoDeMensagens = new ObservationSanitizer(catalogo, sanitizadorBatch);
        this.sanitizadorDeExportacao = new ExportSanitizer(contratosDeExportacao);
    }

    public Object description() {
        SensitiveRules regras = SensitiveRules.load(catalogoDeContratos, arquivoDeRegras);
        var raiz = Catalog.JSON.createObjectNode();
        raiz.set("sensitiveRules", regras.description());
        var contratos = raiz.putArray("contracts");

        for (JsonNode contratoJson : catalogoDeContratos.inventory().path("contracts")) {
            String identificador = contratoJson.path("id").asText();
            var campos = contratos.addObject().put("id", identificador).putArray("fields");

            for (JsonNode campoCatalogo : contratoJson.path("fields")) {
                String nome = campoCatalogo.path("name").asText();
                String acao = Objects.requireNonNullElse(regras.action("JSON", identificador, null, nome, 0),
                        obterPolitica(nome));
                campos.addObject()
                        .put("name", nome)
                        .put("action", acao)
                        .put("sensitivePreserved", acao.equals("PRESERVE") && isDadoSensivelPreservado(nome));
            }
        }

        var layouts = raiz.putArray("layouts");
        for (JsonNode layoutCandidato : catalogoDeContratos.layouts()) {
            layouts.add(layoutCandidato.path("nome").asText());
        }

        var xml = raiz.putArray("xmlFields");
        for (JsonNode campoCatalogo : catalogoDeContratos.xmlFields()) {
            String nome = campoCatalogo.path("name").asText();
            xml.addObject()
                    .put("name", nome)
                    .put("action",
                            Objects.requireNonNullElse(regras.action("XML", "SOAP-SA", null, nome, 0),
                                    obterPolitica(nome)));
        }

        JsonNode perfis = contratosDeExportacao.profiles().deepCopy();
        for (JsonNode perfil : perfis) {
            perfil.path("fields").fields().forEachRemaining(itemDoMapa -> {
                String acao = regras.action(perfil.path("format").asText(), perfil.path("id").asText(), null,
                        itemDoMapa.getKey(), 0);
                if (acao != null) {
                    ((ObjectNode) itemDoMapa.getValue()).put("action", acao);
                }
            });
        }
        raiz.set("exportContracts", perfis);
        try (var fluxo = Sanitizer.class.getResourceAsStream("/catalog/sanitizer-business-log.json")) {
            raiz.set("businessLogContract", Catalog.JSON.readTree(fluxo));
        } catch (IOException excecao) {
            throw new IllegalStateException(excecao);
        }

        try (var fluxo = Sanitizer.class.getResourceAsStream("/catalog/sanitizer-record13.json")) {
            raiz.set("record13Variants", Catalog.JSON.readTree(fluxo));
        } catch (IOException excecao) {
            throw new IllegalStateException(excecao);
        }

        var especializado = raiz.putArray("record13Layouts");
        Record13Layouts.LAYOUTS.stream().sorted().forEach(especializado::add);
        raiz.putArray("textContracts").add(ObservationPolicy.CONTRACT).add("URL-Redacted");
        raiz.put("literalPreservation", true);
        raiz.set("transportAliases", Catalog.JSON.valueToTree(TransportUrl.obterNomesAlternativos()));
        raiz.put("warning",
                "Sanitizacao seletiva: campos de risco e referencias preservados podem permitir reidentificacao. Nao e garantia de anonimato.");
        return raiz;
    }

    public SensitiveRules snapshot() {
        return SensitiveRules.load(catalogoDeContratos, arquivoDeRegras);
    }

    public Result sanitize(Request request) {
        return sanitize(request, snapshot());
    }

    public Result sanitize(Request request, SensitiveRules rules) {
        if (request.files() == null || request.files().isEmpty()) {
            throw new IllegalArgumentException("Selecione ao menos um arquivo");
        }

        List<Change> relatorio = new ArrayList<>();
        SanitizationContext contexto = prepararContexto(request, rules, relatorio);

        List<Output> saida = new ArrayList<>();
        for (int indice = 0; indice < request.files().size(); indice++) {
            saida.add(sanitizarArquivo(request.files().get(indice), contexto, indice));
        }

        return finalizarResultado(contexto, saida, relatorio);
    }

    private SanitizationContext prepararContexto(Request requisicao, SensitiveRules regras, List<Change> relatorio) {
        Set<String> conhecido = new HashSet<>();
        for (JsonNode perfilJson : contratosDeExportacao.profiles()) {
            perfilJson.path("fields").elements().forEachRemaining(campoCatalogo -> conhecido
                    .add(normalizarNome(campoCatalogo.path("name").asText())));
        }

        for (JsonNode contratoJson : catalogoDeContratos.inventory().path("contracts")) {
            for (JsonNode campoCatalogo : contratoJson.path("fields")) {
                conhecido.add(normalizarNome(campoCatalogo.path("name").asText()));
            }
        }

        for (JsonNode layoutCandidato : catalogoDeContratos.layouts()) {
            for (JsonNode registroCatalogo : layoutCandidato.path("registros")) {
                for (JsonNode campoCatalogo : registroCatalogo.path("campos")) {
                    conhecido.add(normalizarNome(campoCatalogo.path("nome").asText()));
                }
            }
        }

        for (JsonNode campo : catalogoDeContratos.xmlFields()) {
            conhecido.add(normalizarNome(campo.path("name").asText()));
        }

        if (requisicao.preserveFields() != null) {
            for (String campo : requisicao.preserveFields()) {
                if (!conhecido.contains(normalizarNome(campo))) {
                    throw new IllegalArgumentException("Excecao de preservacao fora do catalogo");
                }
            }
        }

        Map<String, String> tiposDocumento = new HashMap<>();
        if (requisicao.documentTypes() != null) {
            for (var item : requisicao.documentTypes().entrySet()) {
                String campo = normalizarNome(item.getKey()), tipo = item.getValue();
                if (!conhecido.contains(campo) || !obterPolitica(campo).equals("DOCUMENT")
                        || !Set.of("CPF", "CNPJ").contains(tipo)) {
                    throw new IllegalArgumentException("Tipo de documento exige campo pessoal conhecido e CPF ou CNPJ");
                }
                if (campo.contains("cpf") && !campo.contains("cnpj") && !campo.contains("cgc") && tipo.equals("CNPJ")
                        || campo.contains("cnpj") && !campo.contains("cpf") && tipo.equals("CPF")) {
                    throw new IllegalArgumentException("Tipo de documento contradiz o campo");
                }
                tiposDocumento.put(campo, tipo);
            }
        }

        Set<String> excecoes = new HashSet<>();
        if (requisicao.preserveFieldPaths() != null) {
            for (String alvo : requisicao.preserveFieldPaths()) {
                int separador = alvo.indexOf(':');
                if (separador < 1) {
                    throw new IllegalArgumentException("Excecao exige contrato:caminho exato");
                }

                JsonNode perfil = contratosDeExportacao.find(alvo.substring(0, separador));
                if (perfil == null || !perfil.path("fields").has(alvo.substring(separador + 1))) {
                    throw new IllegalArgumentException("Excecao contextual fora do contrato");
                }
                excecoes.add(alvo);
            }
        }

        // As coletas seguintes resolvem vínculos entre arquivos antes da primeira substituição.
        SanitizationContext contexto = new SanitizationContext(requisicao.preserveFields(), tiposDocumento, regras,
                tratamentoDeMensagens,
                (arquivo, campo, acao, motivo) -> relatorio.add(new Change(arquivo, campo, acao, motivo)));
        contexto.caminhosPreservados.addAll(excecoes);
        coletarTiposPessoa(requisicao, contexto);
        coletarContas(requisicao, contexto);
        coletarTiposDocumento(requisicao, contexto);
        return contexto;
    }

    private Output sanitizarArquivo(Input entrada, SanitizationContext contexto, int indice) {
        if (entrada.contentBase64() == null) {
            throw new IllegalArgumentException("Arquivo nao informado");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(entrada.contentBase64());
        } catch (Exception excecao) {
            throw new IllegalArgumentException("Conteudo base64 invalido");
        }

        Charset codificacao;
        try {
            codificacao = Charset.forName(entrada.encoding() == null ? "UTF-8" : entrada.encoding());
        } catch (Exception excecao) {
            throw new IllegalArgumentException("Encoding invalido");
        }
        if (!Set.of("UTF-8", "windows-1252", "ISO-8859-1").contains(codificacao.name())) {
            throw new IllegalArgumentException("Encoding nao suportado");
        }

        String texto = decodificar(bytes, codificacao);
        if ("BATCH".equalsIgnoreCase(entrada.format()) && codificacao.equals(StandardCharsets.UTF_8)
                && texto.substring(texto.startsWith("\uFEFF") ? 1 : 0).chars().anyMatch(candidato -> candidato > 127)) {
            throw new IllegalArgumentException(BatchDiagnostic.MULTIBYTE);
        }

        String formato = entrada.format() == null ? "" : entrada.format().toUpperCase(Locale.ROOT);
        String sanitizado;
        contexto.layoutDaObservacao = entrada.layout();
        contexto.contratoAtual = entrada.contract();
        contexto.projetoAtual = entrada.project();
        contexto.edicoesDoLote = new ArrayList<>();
        contexto.valoresDeLogAprovados.clear();

        try {
            JsonNode perfil = contratosDeExportacao.find(entrada.contract());
            sanitizado = perfil != null ? sanitizadorDeExportacao.sanitizar(texto, formato, perfil, contexto, indice)
                    : switch (formato) {
                case "JSON" -> sanitizadorJson.sanitizar(texto, entrada.contract(), contexto, indice);
                case "BATCH" -> sanitizadorBatch.sanitizar(texto, entrada.layout(), contexto, indice);
                case "XML" -> sanitizadorXml.sanitizar(texto, contexto, indice);
                case "TEXT" -> {
                    if ("URL-Redacted".equals(entrada.contract())) {
                        String url = TransportUrl.sanitizar(texto);
                        contexto.registrarAlteracao(indice, "conteudo.authority", "REPLACE", "TRANSPORT_AUTHORITY_ALIAS");
                        yield url;
                    }
                    if (ObservationPolicy.CONTRACT.equals(entrada.contract())) {
                        yield tratamentoDeMensagens.observation(texto, contexto, indice, "conteudo");
                    }
                    contexto.registrarAlteracao(indice, "conteudo", "REPLACE", "FREE_TEXT_CLEARED");
                    yield "Conteudo textual removido na sanitizacao.";
                }
                default -> throw new IllegalArgumentException("Formato indisponivel");
            };
        } catch (IllegalArgumentException excecao) {
            throw excecao;
        } catch (Exception excecao) {
            throw new IllegalArgumentException("Estrutura invalida; arquivo nao sanitizado");
        }
        if (!codificacao.newEncoder().canEncode(sanitizado)) {
            throw new IllegalArgumentException("Substituicao nao representavel no encoding");
        }
        if (formato.equals("TEXT")) {
            contexto.edicoesDoLote = texto.equals(sanitizado) ? List.of()
                    : Set.of(ObservationPolicy.CONTRACT, "URL-Redacted")
                            .contains(entrada.contract() == null ? "" : entrada.contract())
                                    ? LiteralPatcher.diff(texto, sanitizado)
                                    : List.of(new LiteralPatcher.Patch(0, texto.length(), sanitizado));
        }

        List<Edit> edicoes = new ArrayList<>();
        int cursorCaracteres = 0, cursorBytes = 0;

        for (var edicaoPontual : contexto.edicoesDoLote.stream()
                .sorted(Comparator.comparingInt(LiteralPatcher.Patch::start)).toList()) {
            int byteInicial = cursorBytes + texto.substring(cursorCaracteres,
                    edicaoPontual.start()).getBytes(codificacao).length,
                    byteFinal = byteInicial + texto.substring(edicaoPontual.start(),
                            edicaoPontual.end()).getBytes(codificacao).length;
            edicoes.add(new Edit(indice + 1, byteInicial, byteFinal,
                    edicaoPontual.replacement().getBytes(codificacao).length,
                    "APPROVED_CONTENT_PATCH"));
            cursorCaracteres = edicaoPontual.end();
            cursorBytes = byteFinal;
        }

        byte[] resultado = sanitizado.getBytes(codificacao);
        return new Output(
                "sanitizado-" + (indice + 1)
                        + (Set.of("BATCH", "TEXT").contains(formato) ? ".txt" : formato.equals("XML") ? ".xml" : ".json"),
                formato, codificacao.name(), Base64.getEncoder().encodeToString(resultado), Synthetic.hash(resultado),
                List.copyOf(edicoes));
    }

    private Result finalizarResultado(SanitizationContext contexto, List<Output> saida, List<Change> relatorio) {
        if (!contexto.errosDeDocumento.isEmpty()) {
            throw new IllegalArgumentException(
                    "Documentos sem tipo/estrutura reconhecidos: " + String.join("; ", contexto.errosDeDocumento)
                            + ". Confira a versão do contrato XML. O lote não foi exportado.");
        }

        List<String> avisos = new ArrayList<>(List.of(
                "Sanitizacao seletiva, sem garantia de anonimato. Referencias, CEP, datas de nascimento e caracteristicas do risco sao preservados quando presentes e listados no relatorio.",
                "Os originais e a tabela de correspondencia nao sao gravados pela aplicacao. Repeticoes no mesmo lote recebem a mesma substituicao; lotes separados usam aleatoriedade independente.",
                "As politicas iniciais sao classificacoes explicitas por nome de campo; exigem revisao por produto antes do uso externo. A ferramenta nao certifica aceite no runtime."));
        long preenchimentos = relatorio.stream().filter(alteracao ->
                alteracao.reason().equals("NONEMPTY_FILLER_PRESERVED")).count();
        if (preenchimentos > 0) {
            avisos.add("Conteudo de " + preenchimentos
                    + " campos filler preservado sem sanitizacao; pode conter dados pessoais.");
        }
        if (relatorio.stream().anyMatch(alteracao -> alteracao.reason().equals("LITERAL_BATCH_MARKER_PRESERVED"))) {
            avisos.add(
                    "Linha isolada com ? preservada. Nao e um registro do layout; confira antes de processar a massa.");
        }

        return new Result(List.copyOf(saida), List.copyOf(relatorio), List.copyOf(avisos));
    }

    private String identificarTipoPessoa(String tipo) {
        return switch (tipo) {
            case "1", "F" -> "CPF";
            case "2", "J" -> "CNPJ";
            default -> null;
        };
    }

    private void coletarTiposDocumento(Request requisicao, SanitizationContext contexto) {
        for (int indice = 0; indice < requisicao.files().size(); indice++) {
            Input entrada = requisicao.files().get(indice);
            if (!Set.of("JSON", "XML").contains(entrada.format())) {
                continue;
            }

            try {
                String texto = decodificar(Base64.getDecoder().decode(entrada.contentBase64()),
                        Charset.forName(entrada.encoding() == null ? "UTF-8" : entrada.encoding()));
                if (entrada.format().equals("JSON")) {
                    if (!Set.of("ACHDI-CotacaoRequest", "AC-PropostaRequest")
                            .contains(entrada.contract() == null ? "" : entrada.contract())) {
                        continue;
                    }

                    JsonNode raiz = Catalog.JSON.readTree(texto.startsWith("\uFEFF") ? texto.substring(1) : texto);
                    if ("ACHDI-CotacaoRequest".equals(entrada.contract())) {
                        contexto.registrarTipoDeDocumento(indice, "NumeroDocumento",
                                identificarTipoPessoa(raiz.path("CodigoTipoPessoa").asText()));
                    }
                    if ("AC-PropostaRequest".equals(entrada.contract())) {
                        String primeiro = identificarTipoPessoa(raiz.path("TipoPessoa10").asText()),
                                segundo = identificarTipoPessoa(raiz.path("TipoPessoaSegurado05").asText());
                        if (primeiro != null && segundo != null && !primeiro.equals(segundo)) {
                            throw new IllegalArgumentException("Indicadores PF/PJ conflitantes no pedido");
                        }
                        contexto.registrarTipoDeDocumento(indice, "NumeroCPFCGC10", primeiro == null ? segundo : primeiro);
                    }
                } else {
                    Document documento = XmlPayloadReader.interpretar(texto);
                    Element raiz = documento.getDocumentElement();
                    if (!"xmlEntrada".equals(raiz.getLocalName() == null ? raiz.getTagName() : raiz.getLocalName())) {
                        continue;
                    }

                    NodeList primeiro = raiz.getElementsByTagNameNS("*", "tipoPessoa10"),
                            segundo = raiz.getElementsByTagNameNS("*", "tipoPessoaSegurado05");
                    String tipo = primeiro.getLength() == 1
                            ? identificarTipoPessoa(primeiro.item(0).getTextContent()) : null,
                            outro = segundo.getLength() == 1 ? identificarTipoPessoa(segundo.item(0).getTextContent()) : null;
                    if (tipo != null && outro != null && !tipo.equals(outro)) {
                        throw new IllegalArgumentException("Indicadores PF/PJ conflitantes no XML");
                    }
                    contexto.registrarTipoDeDocumento(indice, "xmlEntrada.registro10SeguradoI.numeroCPFCGC10", tipo == null
                            ? outro : tipo);
                }
            } catch (IllegalArgumentException excecao) {
                throw excecao;
            } catch (Exception excecao) {
                throw new IllegalArgumentException("Estrutura de documento invalida; valores nao expostos");
            }
        }
    }

    private void coletarContas(Request requisicao, SanitizationContext contexto) {
        for (Input entrada : requisicao.files()) {
            if (entrada.format().equals("BATCH") && BatchSanitizer.hasCamposBancariosCt(entrada.layout())) {
                contexto.contasBancarias.collectCtAccounts(decodificar(Base64.getDecoder().decode(entrada.contentBase64()),
                        Charset.forName(entrada.encoding() == null ? "UTF-8" : entrada.encoding())));
                continue;
            }

            JsonNode perfil = contratosDeExportacao.find(entrada.contract());
            if (perfil == null || !perfil.path("id")
                    .asText()
                    .matches("AC-PropostaRequest|AC-HDIFamily-Multicalculo|ACHDI-SOAP-.*")) {
                continue;
            }

            try {
                String texto = decodificar(Base64.getDecoder().decode(entrada.contentBase64()),
                        Charset.forName(entrada.encoding() == null ? "UTF-8" : entrada.encoding()));
                if (entrada.format().equals("JSON")) {
                    contexto.contasBancarias
                            .collect(Catalog.JSON.readTree(texto.startsWith("\uFEFF") ? texto.substring(1) : texto));
                } else if (entrada.format().equals("XML")) {
                    contexto.contasBancarias.collect(XmlPayloadReader.interpretar(texto));
                }
            } catch (IllegalArgumentException excecao) {
                throw excecao;
            } catch (Exception excecao) {
                throw new IllegalArgumentException("Estrutura bancaria invalida; valores nao expostos");
            }
        }
    }

    private void coletarTiposPessoa(Request requisicao, SanitizationContext contexto) {
        for (Input entrada : requisicao.files()) {
            if ("BATCH".equalsIgnoreCase(entrada.format()) && entrada.layout() != null
                    && Record13Layouts.LAYOUTS.contains(entrada.layout())) {
                if (entrada.contentBase64() == null) {
                    throw new IllegalArgumentException("Arquivo nao informado");
                }

                String texto = decodificar(Base64.getDecoder().decode(entrada.contentBase64()),
                        Charset.forName(entrada.encoding() == null ? "UTF-8" : entrada.encoding()));
                if (texto.startsWith("\uFEFF")) {
                    texto = texto.substring(1);
                }

                JsonNode registro = null;
                for (JsonNode registroCatalogo : catalogoDeContratos.layout(entrada.layout()).path("registros")) {
                    if (registroCatalogo.path("codigo").asText().equals("05")) {
                        registro = registroCatalogo;
                    }
                }
                if (registro == null) {
                    continue;
                }

                int largura = 0;
                for (JsonNode campoCatalogo : registro.path("campos")) {
                    largura = Math.max(largura, campoCatalogo.path("fim").asInt());
                }

                for (String linha : texto.split("\\r\\n|\\r|\\n")) {
                    if (linha.startsWith("05") && linha.length() == largura) {
                        String tipo = linha.substring(251, 252);
                        contexto.tiposDePessoa
                                .computeIfAbsent(entrada.layout() + ":" + linha.substring(2, 14), chave -> new HashSet<>())
                                .add(tipo.equals("1") ? "F" : tipo.equals("2") ? "J" : "UNKNOWN");
                    }
                }
            }
        }
    }

    private static String decodificar(byte[] bytes, Charset codificacao) {
        try {
            return codificacao.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (Exception excecao) {
            throw new IllegalArgumentException("Bytes incompatíveis com encoding informado");
        }
    }

}
