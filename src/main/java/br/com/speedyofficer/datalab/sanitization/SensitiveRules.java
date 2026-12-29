package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.identity.Synthetic;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/** Regras adicionais validadas contra os contratos locais do catálogo. */
public final class SensitiveRules {

    private static final int LIMITE_DE_BYTES = 1024 * 1024;
    private static final Set<String> ACOES_PERMITIDAS = Set.of("NAME", "DIGITS", "PHONE", "EMAIL", "ADDRESS", "DOCUMENT",
            "PLATE", "VIN", "REVIEW");

    private record Target(String format, String layout, String record, String field, int start) {
    }

    private record JsonTarget(String project, String layout, String field) {
    }

    private final Map<Target, String> acoesPorCampo;
    private final Map<JsonTarget, String> acoesPorCampoJson;
    private final JsonNode regrasSensiveis;
    private static final Set<String> PROJETOS_SUPORTADOS = Set.of("ACSA", "ACAllianz", "ACHDI", "ACZurich");

    private SensitiveRules(Map<Target, String> acoes, Map<JsonTarget, String> acoesJson, JsonNode regras) {
        this.acoesPorCampo = Map.copyOf(acoes);
        this.acoesPorCampoJson = Map.copyOf(acoesJson);
        this.regrasSensiveis = regras.deepCopy();
    }

    public static SensitiveRules load(Catalog catalog, Path file) {
        int numero = 0;
        try {
            if (catalog == null || file == null) {
                throw criarErro();
            }
            byte[] bytes;
            try (InputStream entrada = Files.newInputStream(file)) {
                bytes = entrada.readNBytes(LIMITE_DE_BYTES + 1);
            }
            if (bytes.length > LIMITE_DE_BYTES) {
                throw criarErro();
            }

            String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            if (json.startsWith("\uFEFF")) {
                json = json.substring(1);
            }

            JsonNode raiz = Catalog.JSON.copy()
                    .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(json);
            coletarChaves(raiz, Set.of("version", "rules"));
            if (!raiz.path("version").isIntegralNumber() || !raiz.path("version").canConvertToInt()
                    || raiz.path("version").intValue() != 1 || !raiz.path("rules").isArray()) {
                throw criarErro();
            }
            if (raiz.path("rules").isEmpty()) {
                return new SensitiveRules(Map.of(), Map.of(), raiz);
            }

            ExportContracts exportacoes = new ExportContracts();
            JsonNode inventario = catalog.inventory(), camposXml = catalog.xmlFields();
            Map<Target, String> acoes = new HashMap<>();
            Map<JsonTarget, String> acoesJson = new HashMap<>();

            for (JsonNode regra : raiz.path("rules")) {
                numero++;
                String formato = lerTexto(regra, "format"), layout = lerTexto(regra, "layout"), campo =
                        lerTexto(regra, "field");
                String projeto = lerTexto(regra, "project"), acao = lerTexto(regra, "action");
                if (!ACOES_PERMITIDAS.contains(acao)) {
                    throw criarErro();
                }

                String registro = "";
                int inicio = 0;
                if (formato.equals("BATCH")) {
                    coletarChaves(regra, Set.of("project", "format", "layout", "record", "field", "start", "action"));
                    registro = lerTexto(regra, "record");
                    JsonNode posicao = regra.path("start");
                    if (!posicao.isIntegralNumber() || !posicao.canConvertToInt() || posicao.intValue() < 1) {
                        throw criarErro();
                    }
                    inicio = posicao.intValue();
                    String projetoEsperado = identificarProjetoBatch(inventario, layout);
                    if (!projeto.equals(projetoEsperado)) {
                        throw criarErro();
                    }

                    JsonNode encontrado = null;
                    for (JsonNode registroCatalogo : catalog.layout(layout).path("registros")) {
                        if (registroCatalogo.path("codigo").asText().equals(registro)) {
                            for (JsonNode campoCatalogo : registroCatalogo.path("campos")) {
                                if (campoCatalogo.path("nome").asText().equals(campo)
                                        && campoCatalogo.path("inicio").asInt() == inicio) {
                                    if (encontrado != null) {
                                        throw criarErro();
                                    }
                                    encontrado = campoCatalogo;
                                }
                            }
                        }
                    }
                    if (encontrado == null || registro.length() != 2) {
                        throw criarErro();
                    }
                    validarProtecao(campo, encontrado.path("action").asText(""), acao);
                } else if (formato.equals("JSON") || formato.equals("XML")) {
                    coletarChaves(regra, Set.of("project", "format", "layout", "field", "action", "newField"));
                    boolean novoCampo = regra.has("newField");
                    if (novoCampo && (!regra.path("newField").isBoolean() || !regra.path("newField").booleanValue())) {
                        throw criarErro();
                    }

                    JsonNode perfil = exportacoes.find(layout);
                    if (perfil != null) {
                        if (novoCampo || campo.startsWith("Autenticacao.") || campo.contains(".Autenticacao.")
                                || !perfil.path("format").asText().equals(formato)
                                || !projeto.equals(identificarProjetoPeloPrefixo(layout))) {
                            throw criarErro();
                        }

                        JsonNode campoCatalogo = perfil.path("fields").get(campo);
                        if (campoCatalogo == null) {
                            throw criarErro();
                        }
                        validarProtecao(campoCatalogo.path("name").asText(),
                                campoCatalogo.path("action").asText(""), acao);
                    } else if (formato.equals("XML")) {
                        if (novoCampo || !layout.equals("SOAP-SA") || !projeto.equals("SA")) {
                            throw criarErro();
                        }

                        JsonNode campoCatalogo = localizarPeloNome(camposXml, campo);
                        if (campoCatalogo == null) {
                            throw criarErro();
                        }
                        validarProtecao(campo, "", acao);
                    } else {
                        JsonNode contrato = null;
                        for (JsonNode contratoJson : inventario.path("contracts")) {
                            if (contratoJson.path("id").asText().equals(layout)) {
                                contrato = contratoJson;
                            }
                        }
                        if (contrato == null || !(projeto.equals("AC") || PROJETOS_SUPORTADOS.contains(projeto))) {
                            throw criarErro();
                        }

                        JsonNode campoCatalogo = localizarPeloNome(contrato.path("fields"), campo);
                        if (Set.of("ListaParcelas", "ListaCoberturas").contains(campo)) {
                            throw criarErro();
                        }
                        if (novoCampo ? campoCatalogo != null || !campo.matches("[A-Za-z][A-Za-z0-9_]{0,127}")
                                : campoCatalogo == null) {
                            throw criarErro();
                        }
                        validarProtecao(campo, "", acao);
                    }
                } else {
                    throw criarErro();
                }
                if (formato.equals("JSON")) {
                    if (acoesJson.putIfAbsent(new JsonTarget(projeto, layout, campo), acao) != null) {
                        throw criarErro();
                    }
                    continue;
                }

                Target alvo = new Target(formato, layout, registro, campo, inicio);
                if (acoes.putIfAbsent(alvo, acao) != null) {
                    throw criarErro();
                }
            }
            numero = 0;
            for (var itemDoMapa : acoesJson.entrySet()) {
                JsonTarget alvoJson = itemDoMapa.getKey();
                String compartilhado = acoesJson.get(new JsonTarget("AC", alvoJson.layout(), alvoJson.field()));
                if (compartilhado != null && !compartilhado.equals(itemDoMapa.getValue())
                        && !itemDoMapa.getValue().equals("REVIEW")) {
                    throw criarErro();
                }
            }

            return new SensitiveRules(acoes, acoesJson, raiz);
        } catch (Exception excecao) {
            // Exceções de I/O e de parsing podem conter trechos do arquivo.
            if (numero > 0) {
                throw new IllegalArgumentException("Regra sensível inválida na posição " + numero
                        + ". Confira projeto, contrato, campo, posição, ação e duplicidade.");
            }
            throw new IllegalArgumentException(
                    "Não foi possível validar sensitive-rules.json. Confira arquivo, UTF-8 e versão 1.");
        }
    }

    private static String identificarProjetoBatch(JsonNode inventario, String layout) {
        if (layout.equals("santander-emissao-propostas")) {
            return "AC";
        }
        if (layout.matches("hdi-.*-1589")) {
            return "SA";
        }

        for (JsonNode perfilJson : inventario.path("products")) {
            String identificador = perfilJson.path("id").asText();
            if (layout.startsWith(identificador + "-")) {
                return identificador;
            }
        }
        throw criarErro();
    }

    private static String identificarProjetoPeloPrefixo(String layout) {
        if (layout.equals("Speedy-Multicalculo") || layout.startsWith("SA-")) {
            return "SA";
        }
        if (layout.startsWith("ACHDI-")) {
            return "ACHDI";
        }
        if (layout.startsWith("AC-")) {
            return "AC";
        }

        return "AC";
    }

    private static JsonNode localizarPeloNome(JsonNode campos, String nome) {
        JsonNode encontrado = null;
        for (JsonNode campoCatalogo : campos) {
            if (campoCatalogo.path("name").asText().equals(nome)) {
                if (encontrado != null) {
                    throw criarErro();
                }
                encontrado = campoCatalogo;
            }
        }

        return encontrado;
    }

    private static void validarProtecao(String campo, String explicito, String acao) {
        String nomeNormalizado = Synthetic.normalized(campo).replaceFirst("\\d+$", "");
        if (nomeNormalizado.contains("filler") || nomeNormalizado.contains("susep") || nomeNormalizado
                .contains("tipoderegistro") || nomeNormalizado.contains("tiporegistro")
                || nomeNormalizado.startsWith("codigo") && nomeNormalizado.contains("seguradora")) {
            throw criarErro();
        }
        if (acao.equals("REVIEW")) {
            return;
        }

        String politica = FieldPolicies.obterPolitica(campo);
        if (!politica.equals("PRESERVE") && !politica.equals(acao)) {
            throw criarErro();
        }
        if (!explicito.isEmpty() && !explicito.equals("PRESERVE") && !explicito.equals(acao)) {
            throw criarErro();
        }
    }

    private static void coletarChaves(JsonNode no, Set<String> permitido) {
        if (no == null || !no.isObject()) {
            throw criarErro();
        }

        Iterator<String> nomes = no.fieldNames();
        while (nomes.hasNext()) {
            if (!permitido.contains(nomes.next())) {
                throw criarErro();
            }
        }
    }

    private static String lerTexto(JsonNode no, String chave) {
        if (!no.path(chave).isTextual() || no.path(chave).textValue().isBlank()) {
            throw criarErro();
        }

        return no.path(chave).textValue();
    }

    private static IllegalArgumentException criarErro() {
        return new IllegalArgumentException("Arquivo de regras sensíveis inválido");
    }

    public String action(String format, String layout, String record, String field, int start) {
        if ("JSON".equals(format)) {
            return acoesPorCampoJson.get(new JsonTarget(identificarProjetoPeloPrefixo(layout), layout, field));
        }

        return acoesPorCampo.get(new Target(format, layout, "BATCH".equals(format) ? record : "", field,
                "BATCH".equals(format) ? start : 0));
    }

    public String jsonAction(String project, String layout, String field) {
        if (project != null && !project.isBlank() && !PROJETOS_SUPORTADOS.contains(project)) {
            throw new IllegalArgumentException("Projeto inválido para contrato JSON compartilhado");
        }
        if (project == null || project.isBlank()) {
            for (JsonTarget alvo : acoesPorCampoJson.keySet()) {
                if (alvo.layout().equals(layout) && alvo.field().equals(field) && !alvo.project().equals("AC")) {
                    throw new IllegalArgumentException("Projeto obrigatório para regra sensível específica");
                }
            }

            return acoesPorCampoJson.get(new JsonTarget("AC", layout, field));
        }

        String especifico = acoesPorCampoJson.get(new JsonTarget(project, layout, field));
        return especifico != null ? especifico : acoesPorCampoJson.get(new JsonTarget("AC", layout, field));
    }

    public void addDeclaredFields(String layout, Set<String> fields) {
        for (JsonNode regra : regrasSensiveis.path("rules")) {
            if (regra.path("newField").asBoolean(false) && regra.path("layout").asText().equals(layout)) {
                fields.add(regra.path("field").asText());
            }
        }
    }

    public JsonNode description() {
        return regrasSensiveis.deepCopy();
    }
}
