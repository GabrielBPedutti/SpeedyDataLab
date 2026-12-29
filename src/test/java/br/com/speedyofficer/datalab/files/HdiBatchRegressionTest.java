package br.com.speedyofficer.datalab.files;

import br.com.speedyofficer.datalab.catalog.Catalog;

import java.nio.charset.Charset;
import java.util.Base64;
import java.util.Locale;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HdiBatchRegressionTest {

    private static final String LAYOUT = "ACHDI-TProcessamentoTipado6572PropostasRecusadas";
    private static final String CPF = "52998224725";
    private static final Charset ENCODING = Charset.forName("windows-1252");

    private record Field(int start, int end) {
        int width() {
            return end - start;
        }
    }

    private Field localizarCampoDocumento(Catalog catalogo, String codigo) {
        for (var registro : catalogo.layout(LAYOUT).path("registros")) {
            if (!codigo.equals(registro.path("codigo").asText())) {
                continue;
            }

            for (var campo : registro.path("campos")) {
                String nome = campo.path("nome").asText().toLowerCase(Locale.ROOT);
                int inicio = campo.path("inicio").asInt() - 1;
                int fim = campo.path("fim").asInt();
                if ((nome.contains("cpf") || nome.contains("cgc") || nome.contains("cnpj"))
                        && fim - inicio >= CPF.length() && fim - inicio <= 14) {
                    return new Field(inicio, fim);
                }
            }
        }
        throw new AssertionError("Campo de documento ausente em " + codigo);
    }

    private String preencherDocumento(String linha, Field campo) {
        String valor = "0".repeat(campo.width() - CPF.length()) + CPF;
        return linha.substring(0, campo.start()) + valor + linha.substring(campo.end());
    }

    private String montarLinha(String codigo, int largura) {
        return codigo + " ".repeat(largura - codigo.length());
    }

    private boolean isValidoCpf(String valor) {
        if (!valor.matches("[0-9]{11}") || valor.chars().distinct().count() < 2) {
            return false;
        }

        for (int comprimento = 9; comprimento <= 10; comprimento++) {
            int soma = 0;
            for (int indice = 0; indice < comprimento; indice++) {
                soma += (valor.charAt(indice) - '0') * (comprimento + 1 - indice);
            }

            int resto = soma % 11;
            int digito = resto < 2 ? 0 : 11 - resto;
            if (valor.charAt(comprimento) - '0' != digito) {
                return false;
            }
        }

        return true;
    }

    @Test
    void repeatedCpfIsConsistentAndOnlyDocumentColumnsChange() {
        Catalog catalogo = new Catalog();
        FileSanitization servico = new FileSanitization(catalogo);
        Field campo = localizarCampoDocumento(catalogo, "CL");
        Field campoCe = localizarCampoDocumento(catalogo, "CE");
        String cabecalho = "HE" + " ".repeat(8) + "0000006572" + " ".repeat(47);
        String cliente = preencherDocumento(montarLinha("CL", 728), campo);

        for (int largura : List.of(545, 546)) {
            String proposta = preencherDocumento("CE06572" + " ".repeat(largura - 7), campoCe);
            for (boolean terminadorFinal : List.of(false, true)) {
                String origem = String.join("\r\n", cabecalho, cliente, proposta, montarLinha("C3", 104),
                        montarLinha("IE", 244), montarLinha("ME", 99), montarLinha("TR", 24)) + (terminadorFinal
                                ? "\r\n" : "");
                var requisicao = new FileSanitization.Request("lote.txt",
                        Base64.getEncoder().encodeToString(origem.getBytes(ENCODING)), null, LAYOUT);
                var arquivo = servico.sanitize(requisicao).files().get(0);
                String saida = new String(Base64.getDecoder().decode(arquivo.contentBase64()), ENCODING);
                String[] linhas = saida.split("\r\n", -1);
                String documentoCliente = linhas[1].substring(campo.start(), campo.end());
                String documentoProposta = linhas[2].substring(campoCe.start(), campoCe.end());
                String cpfNovo = documentoCliente.substring(documentoCliente.length() - 11);
                assertTrue(isValidoCpf(cpfNovo));
                assertNotEquals(CPF, cpfNovo);
                assertEquals("0".repeat(campo.width() - 11) + cpfNovo, documentoCliente);
                assertEquals("0".repeat(campoCe.width() - 11) + cpfNovo, documentoProposta);

                // Both document columns contain the same CPF. All other bytes must remain literal.
                String esperado = origem.replace(CPF, cpfNovo);
                assertArrayEquals(esperado.getBytes(ENCODING), Base64.getDecoder().decode(arquivo.contentBase64()));
                assertEquals(terminadorFinal, saida.endsWith("\r\n"));
            }
        }
    }
}
