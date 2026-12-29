package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.charset.*;
import java.util.*;
import static br.com.speedyofficer.datalab.model.Model.*;

public final class MutationEngine {

    public record Definition(String id, String category, List<String> formats, String description) {
    }

    public static final List<Definition> DEFINITIONS = List.of(
            definirMutacao("RECORD_MISSING", "Registros", "BATCH", "Remove registro selecionado"),
            definirMutacao("RECORD_DUPLICATE", "Registros", "BATCH", "Duplica registro"),
            definirMutacao("HEADER_DUPLICATE", "Registros", "BATCH", "Duplica header"),
            definirMutacao("TRAILER_MISSING", "Registros", "BATCH", "Remove trailer"),
            definirMutacao("RECORD_UNKNOWN", "Registros", "BATCH", "Troca identificador por ZZ"),
            definirMutacao("RECORD_REORDER", "Registros", "BATCH", "Troca registros adjacentes"),
            definirMutacao("EMPTY_LINE", "Linhas", "BATCH", "Insere linha vazia"),
            definirMutacao("WHITESPACE_LINE", "Linhas", "BATCH", "Insere linha de espacos"),
            definirMutacao("LINE_BREAK", "Linhas", "BATCH", "Quebra um registro internamente"),
            definirMutacao("LINE_JOIN", "Linhas", "BATCH", "Concatena duas linhas"),
            definirMutacao("MIXED_EOL", "Linhas", "BATCH", "Mistura CRLF, LF e CR"),
            definirMutacao("NO_FINAL_EOL", "Linhas", "BATCH", "Remove terminador final"),
            definirMutacao("WRONG_ENCODING", "Encoding", "BATCH,XML,JSON", "Converte bytes para encoding incompatível"),
            definirMutacao("BOM_INSERT", "Encoding", "BATCH,XML,JSON", "Insere BOM UTF-8"),
            definirMutacao("BOM_MIDDLE", "Encoding", "BATCH,XML,JSON", "Insere BOM no meio"),
            definirMutacao("INVALID_UTF8", "Encoding", "BATCH,XML,JSON", "Insere sequencia UTF-8 invalida"),
            definirMutacao("MIXED_ENCODING", "Encoding", "BATCH,XML,JSON", "Insere trecho UTF-16"),
            definirMutacao("MOJIBAKE", "Encoding", "BATCH,XML,JSON", "Insere texto com mojibake"),
            definirMutacao("NUL_BYTE", "Encoding", "BATCH,XML,JSON", "Insere byte NUL"),
            definirMutacao("CONTROL_BYTE", "Encoding", "BATCH,XML,JSON", "Insere controle inesperado"),
            definirMutacao("LINE_SHORT", "Posicional", "BATCH", "Encurta registro"),
            definirMutacao("LINE_LONG", "Posicional", "BATCH", "Alonga registro"),
            definirMutacao("COLUMN_SHIFT", "Posicional", "BATCH", "Desloca colunas"),
            definirMutacao("TAB_INSERT", "Posicional", "BATCH", "Insere tab"),
            definirMutacao("FIELD_MISSING", "Campos", "JSON", "Remove propriedade"),
            definirMutacao("FIELD_NULL", "Campos", "JSON", "Define null"), definirMutacao("FIELD_EMPTY", "Campos",
                    "JSON", "Define vazio"),
            definirMutacao("FIELD_VALUE", "Campos", "JSON", "Substitui valor"),
            definirMutacao("FIELD_TYPE", "Campos", "JSON", "Substitui por array"),
            definirMutacao("FIELD_DUPLICATE", "Estrutura", "JSON", "Duplica propriedade no texto"),
            definirMutacao("SYNTAX_INVALID", "Estrutura", "JSON,XML", "Trunca documento"),
            definirMutacao("XML_ELEMENT_MISSING", "Estrutura", "XML", "Remove elemento"),
            definirMutacao("XML_ELEMENT_DUPLICATE", "Estrutura", "XML", "Duplica elemento"),
            definirMutacao("XML_NAMESPACE", "Estrutura", "XML", "Altera namespace SOAP"),
            definirMutacao("POSITIONAL_VALUE", "Campos", "BATCH", "Sobrescreve intervalo de bytes"),
            definirMutacao("EMPTY_FILE", "Arquivos", "BATCH,XML,JSON", "Arquivo vazio"),
            definirMutacao("TRUNCATE", "Arquivos", "BATCH,XML,JSON", "Trunca em offset"),
            definirMutacao("VOLUME", "Volume", "BATCH,XML,JSON", "Repete payload (limite 100)"),
            definirMutacao("FILENAME", "Arquivos", "BATCH,XML,JSON", "Nome incompatível com conteúdo"),
            definirMutacao("MOVEMENT_DUPLICATE", "Jornadas", "JOURNEY", "Repete movimento"),
            definirMutacao("MOVEMENT_REORDER", "Jornadas", "JOURNEY", "Inverte sequencia"),
            definirMutacao("PREREQUISITE_MISSING", "Jornadas", "JOURNEY", "Remove pré-condição"));

    private static Definition definirMutacao(String identificador, String categoria, String formato, String descricao) {
        return new Definition(identificador, categoria, List.of(formato.split(",")), descricao);
    }

    public static Definition definition(String id) {
        return DEFINITIONS.stream()
                .filter(definicao -> definicao.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Mutacao desconhecida: " + id));
    }

    public static int stage(String id) {
        if (Set.of("FIELD_MISSING", "FIELD_NULL", "FIELD_EMPTY", "FIELD_VALUE", "FIELD_TYPE").contains(id)) {
            return 0;
        }
        if (Set.of("WRONG_ENCODING", "BOM_INSERT", "BOM_MIDDLE", "INVALID_UTF8", "MIXED_ENCODING", "MOJIBAKE",
                "NUL_BYTE", "CONTROL_BYTE", "POSITIONAL_VALUE", "TRUNCATE", "SYNTAX_INVALID", "EMPTY_FILE", "VOLUME")
                .contains(id)) {
            return 2;
        }

        return 1;
    }

    public byte[] apply(byte[] input, String format, Charset charset, Mutation mutation) {
        Definition definicao = definition(mutation.id());
        if (!definicao.formats().contains(format)) {
            throw new IllegalArgumentException("Mutacao " + definicao.id() + " nao se aplica a " + format);
        }

        Map<String, Object> parametrosMutacao = mutation.parameters();
        int deslocamento = lerNumero(parametrosMutacao, "offset", input.length / 2, 0, input.length);

        switch (definicao.id()) {
            case "EMPTY_FILE":
                return new byte[0];
            case "TRUNCATE", "SYNTAX_INVALID":
                return Arrays.copyOf(input, lerNumero(parametrosMutacao, "offset", Math.max(0, input.length - 1), 0,
                        input.length));
            case "BOM_INSERT":
                return inserirBytes(input, 0, new byte[] { (byte) 239, (byte) 187, (byte) 191 });
            case "BOM_MIDDLE":
                return inserirBytes(input, deslocamento, new byte[] { (byte) 239, (byte) 187, (byte) 191 });
            case "INVALID_UTF8":
                return inserirBytes(input, deslocamento, new byte[] { (byte) 195, 40 });
            case "MIXED_ENCODING":
                return inserirBytes(input, deslocamento, "é".getBytes(StandardCharsets.UTF_16LE));
            case "MOJIBAKE":
                return inserirBytes(input, deslocamento, "JoÃ£o".getBytes(charset));
            case "NUL_BYTE":
                return inserirBytes(input, deslocamento, new byte[] { 0 });
            case "CONTROL_BYTE":
                return inserirBytes(input, deslocamento, new byte[] { 26 });
            case "WRONG_ENCODING":
                return new String(input, charset)
                        .getBytes(Charset.forName(String.valueOf(parametrosMutacao.getOrDefault("encoding", "UTF-16LE"))));
            case "VOLUME": {
                int quantidadeBytes = lerNumero(parametrosMutacao, "count", 10, 2, 100);
                byte[] bytesDeSaida = new byte[Math.multiplyExact(input.length, quantidadeBytes)];

                for (int indice = 0; indice < quantidadeBytes; indice++) {
                    System.arraycopy(input, 0, bytesDeSaida, indice * input.length, input.length);
                }

                return bytesDeSaida;
            }
            case "POSITIONAL_VALUE": {
                int comprimento = lerNumero(parametrosMutacao, "length", 1, 1, Math.max(1, input.length - deslocamento));
                byte[] valor = String.valueOf(parametrosMutacao.getOrDefault("value", "X")).getBytes(charset);
                if (deslocamento + comprimento > input.length || valor.length != comprimento) {
                    throw new IllegalArgumentException("Valor deve ocupar exatamente length bytes");
                }

                byte[] bytesDeSaida = input.clone();
                System.arraycopy(valor, 0, bytesDeSaida, deslocamento, comprimento);
                return bytesDeSaida;
            }
            case "FILENAME":
                return input.clone();
        }

        String textoOriginal = new String(input, charset);
        if (format.equals("JSON")) {
            return aplicarMutacaoJson(textoOriginal, mutation).getBytes(charset);
        }
        if (format.equals("XML")) {
            return aplicarMutacaoXml(textoOriginal, mutation).getBytes(charset);
        }

        List<String> linhas = new ArrayList<>(Arrays.asList(textoOriginal.split("\\r\\n|\\n|\\r", -1)));
        boolean terminador = !linhas.isEmpty() && linhas.get(linhas.size() - 1).isEmpty();
        if (terminador) {
            linhas.remove(linhas.size() - 1);
        }
        if (linhas.isEmpty()) {
            throw new IllegalArgumentException("Arquivo sem registros");
        }

        int linha = lerNumero(parametrosMutacao, "line", Math.min(1, linhas.size() - 1), 0, linhas.size() - 1);
        if (mutation.target() != null && !mutation.target().isBlank()) {
            linha = -1;
            for (int indice = 0; indice < linhas.size(); indice++) {
                if (linhas.get(indice).startsWith(mutation.target())) {
                    linha = indice;
                    break;
                }
            }
            if (linha < 0) {
                throw new IllegalArgumentException("Registro alvo ausente: " + mutation.target());
            }
        }

        String valor = linhas.get(linha);
        switch (definicao.id()) {
            case "RECORD_MISSING":
                linhas.remove(linha);
                break;
            case "RECORD_DUPLICATE":
                linhas.add(linha, valor);
                break;
            case "HEADER_DUPLICATE":
                linhas.add(0, linhas.get(0));
                break;
            case "TRAILER_MISSING":
                linhas.remove(linhas.size() - 1);
                break;
            case "RECORD_UNKNOWN":
                linhas.set(linha, "ZZ" + valor.substring(Math.min(2, valor.length())));
                break;
            case "RECORD_REORDER":
                if (linha + 1 >= linhas.size()) {
                    throw new IllegalArgumentException("Sem registro seguinte");
                }
                Collections.swap(linhas, linha, linha + 1);
                break;
            case "EMPTY_LINE":
                linhas.add(linha, "");
                break;
            case "WHITESPACE_LINE":
                linhas.add(linha, "   ");
                break;
            case "LINE_BREAK": {
                int posicao = lerNumero(parametrosMutacao, "column", valor.length() / 2, 0, valor.length());
                linhas.set(linha, valor.substring(0, posicao) + "\r\n" + valor.substring(posicao));
                break;
            }
            case "LINE_JOIN":
                if (linha + 1 >= linhas.size()) {
                    throw new IllegalArgumentException("Sem linha seguinte");
                }
                linhas.set(linha, valor + linhas.remove(linha + 1));
                break;
            case "NO_FINAL_EOL":
                terminador = false;
                break;
            case "MIXED_EOL": {
                StringBuilder texto = new StringBuilder();
                for (int indice = 0; indice < linhas.size(); indice++) {
                    texto.append(linhas.get(indice)).append(indice % 3 == 0 ? "\n" : indice % 3 == 1 ? "\r" : "\r\n");
                }

                return texto.toString().getBytes(charset);
            }
            case "LINE_SHORT":
                linhas.set(linha, valor.substring(0, Math.max(0, valor.length() - 1)));
                break;
            case "LINE_LONG":
                linhas.set(linha, valor + "X");
                break;
            case "COLUMN_SHIFT":
                linhas.set(linha, " " + valor);
                break;
            case "TAB_INSERT":
                linhas.set(linha, valor.substring(0, Math.min(2, valor.length())) + "\t"
                        + valor.substring(Math.min(2, valor.length())));
                break;
            default:
                throw new IllegalArgumentException("Mutacao sem operador: " + definicao.id());
        }

        return (String.join("\r\n", linhas) + (terminador ? "\r\n" : "")).getBytes(charset);
    }

    private String aplicarMutacaoJson(String texto, Mutation mutacao) {
        try {
            if (mutacao.target() == null || !mutacao.target().matches("[A-Za-z0-9_-]+")) {
                throw new IllegalArgumentException("target deve ser propriedade JSON de primeiro nivel");
            }

            ObjectNode no = (ObjectNode) Catalog.JSON.readTree(texto);
            if (!no.has(mutacao.target())) {
                throw new IllegalArgumentException("Campo alvo ausente");
            }

            switch (mutacao.id()) {
                case "FIELD_MISSING":
                    no.remove(mutacao.target());
                    break;
                case "FIELD_NULL":
                    no.set(mutacao.target(), NullNode.instance);
                    break;
                case "FIELD_EMPTY":
                    no.put(mutacao.target(), "");
                    break;
                case "FIELD_TYPE":
                    no.set(mutacao.target(), Catalog.JSON.createArrayNode());
                    break;
                case "FIELD_VALUE":
                    no.set(mutacao.target(), Catalog.JSON.valueToTree(mutacao.parameters().getOrDefault("value",
                            "INVALIDO")));
                    break;
                case "FIELD_DUPLICATE":
                    return texto.substring(0, texto.lastIndexOf('}')) + ",\"" + mutacao.target() + "\":"
                            + no.get(mutacao.target())
                            + "}";
                default:
                    throw new IllegalArgumentException("Operador JSON ausente");
            }

            return Catalog.JSON.writeValueAsString(no);
        } catch (java.io.IOException excecao) {
            throw new IllegalArgumentException("Base JSON invalida", excecao);
        }
    }

    private String aplicarMutacaoXml(String texto, Mutation mutacao) {
        if (mutacao.id().equals("XML_NAMESPACE")) {
            return texto.replace("http://schemas.xmlsoap.org/soap/envelope/", "urn:invalid");
        }

        String tag = mutacao.target();
        if (tag == null || !tag.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new IllegalArgumentException("target deve ser nome de elemento XML");
        }

        var padrao = java.util.regex.Pattern.compile("<" + tag + "(?:\\s[^>]*)?>.*?</" + tag + ">",
                java.util.regex.Pattern.DOTALL);
        var correspondencia = padrao.matcher(texto);
        if (!correspondencia.find()) {
            throw new IllegalArgumentException("Elemento alvo ausente");
        }

        String substituicao = mutacao.id().equals("XML_ELEMENT_MISSING") ? "" : correspondencia.group()
                + correspondencia.group();
        return correspondencia.replaceFirst(java.util.regex.Matcher.quoteReplacement(substituicao));
    }

    private static int lerNumero(Map<String, Object> parametrosMutacao, String chave, int alternativa, int minimo,
            int maximo) {
        Object bruto = parametrosMutacao.getOrDefault(chave, alternativa);
        int numero;

        try {
            numero = Integer.parseInt(bruto.toString());
        } catch (Exception excecao) {
            throw new IllegalArgumentException("Parametro invalido: " + chave);
        }
        if (numero < minimo || numero > maximo) {
            throw new IllegalArgumentException(chave + " fora de " + minimo + ".." + maximo);
        }

        return numero;
    }

    private static byte[] inserirBytes(byte[] entrada, int posicaoInsercao, byte[] bytes) {
        byte[] bytesDeSaida = new byte[entrada.length + bytes.length];
        System.arraycopy(entrada, 0, bytesDeSaida, 0, posicaoInsercao);
        System.arraycopy(bytes, 0, bytesDeSaida, posicaoInsercao, bytes.length);
        System.arraycopy(entrada, posicaoInsercao, bytesDeSaida, posicaoInsercao + bytes.length,
                entrada.length - posicaoInsercao);
        return bytesDeSaida;
    }
}
