package br.com.speedyofficer.datalab.payload;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.File;
import java.io.IOException;

/** JSON envelopes containing local file bytes; ordinary API parsing keeps its defaults. */
public final class FileUploadJson {

    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    static {
        JSON.getFactory()
                .setStreamReadConstraints(
                        JSON.getFactory().streamReadConstraints().rebuild().maxStringLength(Integer.MAX_VALUE).build());
    }

    private FileUploadJson() {
    }

    public static ObjectMapper mapperCopy() {
        return JSON.copy();
    }

    public static <T> T read(String body, Class<T> type) {
        try {
            return JSON.readValue(body, type);
        } catch (IOException excecao) {
            throw new IllegalArgumentException("Requisicao JSON invalida");
        }
    }

    public static <T> T read(File file, Class<T> type) throws IOException {
        return JSON.readValue(file, type);
    }
}
