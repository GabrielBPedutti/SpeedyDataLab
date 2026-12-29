package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.File;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

final class WorkspaceContent {

    private WorkspaceContent() {
    }

    static String removerBom(String texto) {
        return texto.startsWith("\uFEFF") ? texto.substring(1) : texto;
    }

    static String decodificar(File arquivo) {
        if (arquivo.format().equals("EMPTY")) {
            return "";
        }

        try {
            return Charset.forName(arquivo.encoding())
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(Base64.getDecoder().decode(arquivo.contentBase64())))
                    .toString();
        } catch (Exception excecao) {
            throw erroDeValidacao("Encoding invalido no arquivo " + arquivo.id());
        }
    }

    static byte[] codificar(File arquivo, String texto) {
        if (arquivo.format().equals("EMPTY")) {
            return new byte[0];
        }

        try {
            ByteBuffer buffer = Charset.forName(arquivo.encoding())
                    .newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(texto));
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            return bytes;
        } catch (Exception excecao) {
            throw erroDeValidacao("Caracteres nao representaveis no encoding original");
        }
    }

    static String montarArquivoZip(Map<String, byte[]> arquivos) {
        try {
            var bytesDeSaida = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(bytesDeSaida)) {
                for (var entrada : arquivos.entrySet()) {
                    zip.putNextEntry(new ZipEntry(entrada.getKey()));
                    zip.write(entrada.getValue());
                    zip.closeEntry();
                }
            }

            String base64 = Base64.getEncoder().encodeToString(bytesDeSaida.toByteArray());
            ZipSanitizer.readEntries(base64);
            return base64;
        } catch (IOException excecao) {
            throw erroDeValidacao("Falha ao montar ZIP");
        }
    }

    static LinkedHashMap<String, byte[]> obterConteudosDoManifesto(Map<String, byte[]> bruto, JsonNode manifesto) {
        if (!manifesto.path("steps").isArray() || !manifesto.path("artifacts").isArray()) {
            throw erroDeValidacao("Manifesto invalido");
        }

        var artefatos = new HashMap<String, JsonNode>();
        for (JsonNode noJson : manifesto.path("artifacts")) {
            if (artefatos.put(noJson.path("name").asText(), noJson) != null) {
                throw erroDeValidacao("Artefato repetido no manifesto");
            }
        }

        var saida = new LinkedHashMap<String, byte[]>();
        Set<String> passos = new HashSet<>(), usado = new HashSet<>();

        for (JsonNode passo : manifesto.path("steps")) {
            String identificador = passo.path("id").asText();
            if (!passos.add(identificador)) {
                throw erroDeValidacao("Passo repetido");
            }

            for (JsonNode dependencia : passo.path("dependsOn")) {
                if (dependencia.asText().equals(identificador) || !passos.contains(dependencia.asText())) {
                    throw erroDeValidacao("Dependencia invalida no manifesto");
                }
            }

            for (JsonNode nome : passo.path("artifacts")) {
                String chave = nome.asText();
                JsonNode meta = artefatos.get(chave);
                byte[] bytes = bruto.get("payloads/" + chave), base = bruto.get("base/" + chave);
                if (meta == null || bytes == null || base == null || !usado.add(chave)
                        || !Synthetic.hash(bytes).equals(meta.path("sha256").asText())
                        || !Synthetic.hash(base).equals(meta.path("baseSha256").asText())) {
                    throw erroDeValidacao("Artefato divergente do manifesto");
                }
                saida.put("payloads/" + chave, bytes);
            }
        }
        if (usado.size() != artefatos.size() || bruto.keySet()
                .stream()
                .anyMatch(caminho -> !Set.of("manifest.json", "validation.json").contains(caminho) && !usado.stream()
                        .anyMatch(nome -> caminho.equals("payloads/" + nome) || caminho.equals("base/" + nome)))) {
            throw erroDeValidacao("ZIP contem arquivos fora do manifesto");
        }

        return saida;
    }

    static List<String> separarLinhas(String texto) {
        var saida = new ArrayList<String>();
        var correspondencia = Pattern.compile("([^\\r\\n]*)(?:\\r\\n|\\r|\\n|$)").matcher(texto);

        while (correspondencia.find()) {
            if (correspondencia.start() < texto.length()) {
                saida.add(correspondencia.group(1));
            }
        }

        return saida;
    }

    static List<Integer> obterPosicoes(String texto) {
        var saida = new ArrayList<Integer>();
        var correspondencia = Pattern.compile("([^\\r\\n]*)(?:\\r\\n|\\r|\\n|$)").matcher(texto);

        while (correspondencia.find()) {
            if (correspondencia.start() < texto.length()) {
                saida.add(correspondencia.start());
            }
        }

        return saida;
    }

    static void coletarElementosXml(Element no, List<Element> saida) {
        saida.add(no);
        for (Node noFilho = no.getFirstChild(); noFilho != null; noFilho = noFilho.getNextSibling()) {
            if (noFilho instanceof Element elemento) {
                coletarElementosXml(elemento, saida);
            }
        }
    }

    static String preencherEspacos(String valor, int largura) {
        return "0".repeat(Math.max(0, largura - valor.length())) + valor;
    }

    static IllegalArgumentException erroDeValidacao(String mensagem) {
        return new IllegalArgumentException(mensagem);
    }
}
