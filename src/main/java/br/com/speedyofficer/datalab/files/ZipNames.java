package br.com.speedyofficer.datalab.files;

import java.nio.*;
import java.nio.charset.*;
import java.util.zip.*;

/** ZIP's Unicode Path extra field carries the UTF-8 name and CRC of the legacy name. */
final class ZipNames {

    static final Charset LEGACY = Charset.forName("IBM437");

    private ZipNames() {
    }

    static String obterNomeDaEntrada(ZipEntry entrada) {
        String original = entrada.getName(), resultado = original;
        byte[] adicional = entrada.getExtra();
        if (adicional == null) {
            return resultado;
        }

        boolean temNomeUnicode = false;
        for (int deslocamento = 0; deslocamento + 4 <= adicional.length;) {
            int tipo = lerInteiroSemSinal(adicional, deslocamento), comprimento = lerInteiroSemSinal(adicional,
                    deslocamento + 2);
            deslocamento += 4;
            if (comprimento > adicional.length - deslocamento) {
                throw new IllegalArgumentException("Metadados ZIP truncados");
            }
            if (tipo == 0x7075 && comprimento >= 5 && adicional[deslocamento] == 1) {
                long esperado = Integer
                        .toUnsignedLong(ByteBuffer.wrap(adicional, deslocamento + 1,
                            4).order(ByteOrder.LITTLE_ENDIAN).getInt());
                if (calcularCrc(original, LEGACY) == esperado || calcularCrc(original,
                        StandardCharsets.UTF_8) == esperado) {
                    String unicode;
                    try {
                        unicode = StandardCharsets.UTF_8.newDecoder()
                                .onMalformedInput(CodingErrorAction.REPORT)
                                .onUnmappableCharacter(CodingErrorAction.REPORT)
                                .decode(ByteBuffer.wrap(adicional, deslocamento + 5, comprimento - 5))
                                .toString();
                    } catch (CharacterCodingException excecao) {
                        throw new IllegalArgumentException("Nome Unicode ZIP invalido");
                    }
                    if (temNomeUnicode && !resultado.equals(unicode)) {
                        throw new IllegalArgumentException("Nomes Unicode ZIP contraditorios");
                    }
                    resultado = unicode;
                    temNomeUnicode = true;
                }
            }
            deslocamento += comprimento;
        }
        if (entrada.isDirectory() != resultado.endsWith("/")) {
            throw new IllegalArgumentException("Tipo de entrada ZIP contradiz o nome Unicode");
        }

        return resultado;
    }

    private static int lerInteiroSemSinal(byte[] bytes, int deslocamento) {
        return (bytes[deslocamento] & 255) | ((bytes[deslocamento + 1] & 255) << 8);
    }

    private static long calcularCrc(String nome, Charset codificacao) {
        if (!codificacao.newEncoder().canEncode(nome)) {
            return -1;
        }

        var crc = new CRC32();
        crc.update(nome.getBytes(codificacao));
        return crc.getValue();
    }
}
