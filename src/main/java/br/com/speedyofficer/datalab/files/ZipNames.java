package br.com.speedyofficer.datalab.files;

import java.nio.*;
import java.nio.charset.*;
import java.util.zip.*;

/** ZIP's Unicode Path extra field carries the UTF-8 name and CRC of the legacy name. */
final class ZipNames {

    static final Charset LEGACY = Charset.forName("IBM437");

    private ZipNames() {
    }

    static String name(ZipEntry entry) {
        String original = entry.getName(), result = original;
        byte[] extra = entry.getExtra();
        if (extra == null) {
            return result;
        }
        boolean found = false;
        for (int offset = 0; offset + 4 <= extra.length;) {
            int type = u16(extra, offset), length = u16(extra, offset + 2);
            offset += 4;
            if (length > extra.length - offset) {
                throw new IllegalArgumentException("Metadados ZIP truncados");
            }
            if (type == 0x7075 && length >= 5 && extra[offset] == 1) {
                long expected = Integer
                        .toUnsignedLong(ByteBuffer.wrap(extra, offset + 1, 4).order(ByteOrder.LITTLE_ENDIAN).getInt());
                if (crc(original, LEGACY) == expected || crc(original, StandardCharsets.UTF_8) == expected) {
                    String unicode;
                    try {
                        unicode = StandardCharsets.UTF_8.newDecoder()
                                .onMalformedInput(CodingErrorAction.REPORT)
                                .onUnmappableCharacter(CodingErrorAction.REPORT)
                                .decode(ByteBuffer.wrap(extra, offset + 5, length - 5))
                                .toString();
                    } catch (CharacterCodingException e) {
                        throw new IllegalArgumentException("Nome Unicode ZIP invalido");
                    }
                    if (found && !result.equals(unicode)) {
                        throw new IllegalArgumentException("Nomes Unicode ZIP contraditorios");
                    }
                    result = unicode;
                    found = true;
                }
            }
            offset += length;
        }
        if (entry.isDirectory() != result.endsWith("/")) {
            throw new IllegalArgumentException("Tipo de entrada ZIP contradiz o nome Unicode");
        }
        return result;
    }

    private static int u16(byte[] bytes, int offset) {
        return (bytes[offset] & 255) | ((bytes[offset + 1] & 255) << 8);
    }

    private static long crc(String name, Charset charset) {
        if (!charset.newEncoder().canEncode(name)) {
            return -1;
        }
        var crc = new CRC32();
        crc.update(name.getBytes(charset));
        return crc.getValue();
    }
}
