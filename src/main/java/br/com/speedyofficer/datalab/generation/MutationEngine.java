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
            d("RECORD_MISSING", "Registros", "BATCH", "Remove registro selecionado"),
            d("RECORD_DUPLICATE", "Registros", "BATCH", "Duplica registro"),
            d("HEADER_DUPLICATE", "Registros", "BATCH", "Duplica header"),
            d("TRAILER_MISSING", "Registros", "BATCH", "Remove trailer"),
            d("RECORD_UNKNOWN", "Registros", "BATCH", "Troca identificador por ZZ"),
            d("RECORD_REORDER", "Registros", "BATCH", "Troca registros adjacentes"),
            d("EMPTY_LINE", "Linhas", "BATCH", "Insere linha vazia"),
            d("WHITESPACE_LINE", "Linhas", "BATCH", "Insere linha de espacos"),
            d("LINE_BREAK", "Linhas", "BATCH", "Quebra um registro internamente"),
            d("LINE_JOIN", "Linhas", "BATCH", "Concatena duas linhas"),
            d("MIXED_EOL", "Linhas", "BATCH", "Mistura CRLF, LF e CR"),
            d("NO_FINAL_EOL", "Linhas", "BATCH", "Remove terminador final"),
            d("WRONG_ENCODING", "Encoding", "BATCH,XML,JSON", "Converte bytes para encoding incompatível"),
            d("BOM_INSERT", "Encoding", "BATCH,XML,JSON", "Insere BOM UTF-8"),
            d("BOM_MIDDLE", "Encoding", "BATCH,XML,JSON", "Insere BOM no meio"),
            d("INVALID_UTF8", "Encoding", "BATCH,XML,JSON", "Insere sequencia UTF-8 invalida"),
            d("MIXED_ENCODING", "Encoding", "BATCH,XML,JSON", "Insere trecho UTF-16"),
            d("MOJIBAKE", "Encoding", "BATCH,XML,JSON", "Insere texto com mojibake"),
            d("NUL_BYTE", "Encoding", "BATCH,XML,JSON", "Insere byte NUL"),
            d("CONTROL_BYTE", "Encoding", "BATCH,XML,JSON", "Insere controle inesperado"),
            d("LINE_SHORT", "Posicional", "BATCH", "Encurta registro"),
            d("LINE_LONG", "Posicional", "BATCH", "Alonga registro"),
            d("COLUMN_SHIFT", "Posicional", "BATCH", "Desloca colunas"),
            d("TAB_INSERT", "Posicional", "BATCH", "Insere tab"),
            d("FIELD_MISSING", "Campos", "JSON", "Remove propriedade"),
            d("FIELD_NULL", "Campos", "JSON", "Define null"), d("FIELD_EMPTY", "Campos", "JSON", "Define vazio"),
            d("FIELD_VALUE", "Campos", "JSON", "Substitui valor"),
            d("FIELD_TYPE", "Campos", "JSON", "Substitui por array"),
            d("FIELD_DUPLICATE", "Estrutura", "JSON", "Duplica propriedade no texto"),
            d("SYNTAX_INVALID", "Estrutura", "JSON,XML", "Trunca documento"),
            d("XML_ELEMENT_MISSING", "Estrutura", "XML", "Remove elemento"),
            d("XML_ELEMENT_DUPLICATE", "Estrutura", "XML", "Duplica elemento"),
            d("XML_NAMESPACE", "Estrutura", "XML", "Altera namespace SOAP"),
            d("POSITIONAL_VALUE", "Campos", "BATCH", "Sobrescreve intervalo de bytes"),
            d("EMPTY_FILE", "Arquivos", "BATCH,XML,JSON", "Arquivo vazio"),
            d("TRUNCATE", "Arquivos", "BATCH,XML,JSON", "Trunca em offset"),
            d("VOLUME", "Volume", "BATCH,XML,JSON", "Repete payload (limite 100)"),
            d("FILENAME", "Arquivos", "BATCH,XML,JSON", "Nome incompatível com conteúdo"),
            d("MOVEMENT_DUPLICATE", "Jornadas", "JOURNEY", "Repete movimento"),
            d("MOVEMENT_REORDER", "Jornadas", "JOURNEY", "Inverte sequencia"),
            d("PREREQUISITE_MISSING", "Jornadas", "JOURNEY", "Remove pré-condição"));

    private static Definition d(String id, String cat, String fmt, String desc) {
        return new Definition(id, cat, List.of(fmt.split(",")), desc);
    }

    public static Definition definition(String id) {
        return DEFINITIONS.stream()
                .filter(d -> d.id().equals(id))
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
        Definition def = definition(mutation.id());
        if (!def.formats().contains(format)) {
            throw new IllegalArgumentException("Mutacao " + def.id() + " nao se aplica a " + format);
        }
        Map<String, Object> p = mutation.parameters();
        int offset = number(p, "offset", input.length / 2, 0, input.length);
        switch (def.id()) {
            case "EMPTY_FILE":
                return new byte[0];
            case "TRUNCATE", "SYNTAX_INVALID":
                return Arrays.copyOf(input, number(p, "offset", Math.max(0, input.length - 1), 0, input.length));
            case "BOM_INSERT":
                return insert(input, 0, new byte[] { (byte) 239, (byte) 187, (byte) 191 });
            case "BOM_MIDDLE":
                return insert(input, offset, new byte[] { (byte) 239, (byte) 187, (byte) 191 });
            case "INVALID_UTF8":
                return insert(input, offset, new byte[] { (byte) 195, 40 });
            case "MIXED_ENCODING":
                return insert(input, offset, "é".getBytes(StandardCharsets.UTF_16LE));
            case "MOJIBAKE":
                return insert(input, offset, "JoÃ£o".getBytes(charset));
            case "NUL_BYTE":
                return insert(input, offset, new byte[] { 0 });
            case "CONTROL_BYTE":
                return insert(input, offset, new byte[] { 26 });
            case "WRONG_ENCODING":
                return new String(input, charset)
                        .getBytes(Charset.forName(String.valueOf(p.getOrDefault("encoding", "UTF-16LE"))));
            case "VOLUME": {
                int n = number(p, "count", 10, 2, 100);
                byte[] out = new byte[Math.multiplyExact(input.length, n)];
                for (int i = 0; i < n; i++) {
                    System.arraycopy(input, 0, out, i * input.length, input.length);
                }
                return out;
            }
            case "POSITIONAL_VALUE": {
                int length = number(p, "length", 1, 1, Math.max(1, input.length - offset));
                byte[] value = String.valueOf(p.getOrDefault("value", "X")).getBytes(charset);
                if (offset + length > input.length || value.length != length) {
                    throw new IllegalArgumentException("Valor deve ocupar exatamente length bytes");
                }
                byte[] out = input.clone();
                System.arraycopy(value, 0, out, offset, length);
                return out;
            }
            case "FILENAME":
                return input.clone();
        }
        String text = new String(input, charset);
        if (format.equals("JSON")) {
            return json(text, mutation).getBytes(charset);
        }
        if (format.equals("XML")) {
            return xml(text, mutation).getBytes(charset);
        }
        List<String> lines = new ArrayList<>(Arrays.asList(text.split("\\r\\n|\\n|\\r", -1)));
        boolean ending = !lines.isEmpty() && lines.get(lines.size() - 1).isEmpty();
        if (ending) {
            lines.remove(lines.size() - 1);
        }
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("Arquivo sem registros");
        }
        int line = number(p, "line", Math.min(1, lines.size() - 1), 0, lines.size() - 1);
        if (mutation.target() != null && !mutation.target().isBlank()) {
            line = -1;
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).startsWith(mutation.target())) {
                    line = i;
                    break;
                }
            }
            if (line < 0) {
                throw new IllegalArgumentException("Registro alvo ausente: " + mutation.target());
            }
        }
        String value = lines.get(line);
        switch (def.id()) {
            case "RECORD_MISSING":
                lines.remove(line);
                break;
            case "RECORD_DUPLICATE":
                lines.add(line, value);
                break;
            case "HEADER_DUPLICATE":
                lines.add(0, lines.get(0));
                break;
            case "TRAILER_MISSING":
                lines.remove(lines.size() - 1);
                break;
            case "RECORD_UNKNOWN":
                lines.set(line, "ZZ" + value.substring(Math.min(2, value.length())));
                break;
            case "RECORD_REORDER":
                if (line + 1 >= lines.size()) {
                    throw new IllegalArgumentException("Sem registro seguinte");
                }
                Collections.swap(lines, line, line + 1);
                break;
            case "EMPTY_LINE":
                lines.add(line, "");
                break;
            case "WHITESPACE_LINE":
                lines.add(line, "   ");
                break;
            case "LINE_BREAK": {
                int pos = number(p, "column", value.length() / 2, 0, value.length());
                lines.set(line, value.substring(0, pos) + "\r\n" + value.substring(pos));
                break;
            }
            case "LINE_JOIN":
                if (line + 1 >= lines.size()) {
                    throw new IllegalArgumentException("Sem linha seguinte");
                }
                lines.set(line, value + lines.remove(line + 1));
                break;
            case "NO_FINAL_EOL":
                ending = false;
                break;
            case "MIXED_EOL": {
                StringBuilder s = new StringBuilder();
                for (int i = 0; i < lines.size(); i++) {
                    s.append(lines.get(i)).append(i % 3 == 0 ? "\n" : i % 3 == 1 ? "\r" : "\r\n");
                }
                return s.toString().getBytes(charset);
            }
            case "LINE_SHORT":
                lines.set(line, value.substring(0, Math.max(0, value.length() - 1)));
                break;
            case "LINE_LONG":
                lines.set(line, value + "X");
                break;
            case "COLUMN_SHIFT":
                lines.set(line, " " + value);
                break;
            case "TAB_INSERT":
                lines.set(line, value.substring(0, Math.min(2, value.length())) + "\t"
                        + value.substring(Math.min(2, value.length())));
                break;
            default:
                throw new IllegalArgumentException("Mutacao sem operador: " + def.id());
        }
        return (String.join("\r\n", lines) + (ending ? "\r\n" : "")).getBytes(charset);
    }

    private String json(String text, Mutation m) {
        try {
            if (m.target() == null || !m.target().matches("[A-Za-z0-9_-]+")) {
                throw new IllegalArgumentException("target deve ser propriedade JSON de primeiro nivel");
            }
            ObjectNode node = (ObjectNode) Catalog.JSON.readTree(text);
            if (!node.has(m.target())) {
                throw new IllegalArgumentException("Campo alvo ausente");
            }
            switch (m.id()) {
                case "FIELD_MISSING":
                    node.remove(m.target());
                    break;
                case "FIELD_NULL":
                    node.set(m.target(), NullNode.instance);
                    break;
                case "FIELD_EMPTY":
                    node.put(m.target(), "");
                    break;
                case "FIELD_TYPE":
                    node.set(m.target(), Catalog.JSON.createArrayNode());
                    break;
                case "FIELD_VALUE":
                    node.set(m.target(), Catalog.JSON.valueToTree(m.parameters().getOrDefault("value", "INVALIDO")));
                    break;
                case "FIELD_DUPLICATE":
                    return text.substring(0, text.lastIndexOf('}')) + ",\"" + m.target() + "\":" + node.get(m.target())
                            + "}";
                default:
                    throw new IllegalArgumentException("Operador JSON ausente");
            }
            return Catalog.JSON.writeValueAsString(node);
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("Base JSON invalida", e);
        }
    }

    private String xml(String text, Mutation m) {
        if (m.id().equals("XML_NAMESPACE")) {
            return text.replace("http://schemas.xmlsoap.org/soap/envelope/", "urn:invalid");
        }
        String tag = m.target();
        if (tag == null || !tag.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new IllegalArgumentException("target deve ser nome de elemento XML");
        }
        var pattern = java.util.regex.Pattern.compile("<" + tag + "(?:\\s[^>]*)?>.*?</" + tag + ">",
                java.util.regex.Pattern.DOTALL);
        var matcher = pattern.matcher(text);
        if (!matcher.find()) {
            throw new IllegalArgumentException("Elemento alvo ausente");
        }
        String replacement = m.id().equals("XML_ELEMENT_MISSING") ? "" : matcher.group() + matcher.group();
        return matcher.replaceFirst(java.util.regex.Matcher.quoteReplacement(replacement));
    }

    private static int number(Map<String, Object> p, String key, int fallback, int min, int max) {
        Object raw = p.getOrDefault(key, fallback);
        int n;
        try {
            n = Integer.parseInt(raw.toString());
        } catch (Exception e) {
            throw new IllegalArgumentException("Parametro invalido: " + key);
        }
        if (n < min || n > max) {
            throw new IllegalArgumentException(key + " fora de " + min + ".." + max);
        }
        return n;
    }

    private static byte[] insert(byte[] input, int at, byte[] bytes) {
        byte[] out = new byte[input.length + bytes.length];
        System.arraycopy(input, 0, out, 0, at);
        System.arraycopy(bytes, 0, out, at, bytes.length);
        System.arraycopy(input, at, out, at + bytes.length, input.length - at);
        return out;
    }
}
