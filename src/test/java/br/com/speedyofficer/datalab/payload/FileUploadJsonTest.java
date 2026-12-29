package br.com.speedyofficer.datalab.payload;

import br.com.speedyofficer.datalab.catalog.Catalog;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FileUploadJsonTest {

    record Upload(String contentBase64) {
    }

    @Test
    void acceptsLargeFileEnvelopesWithoutChangingOrdinaryParserLimits() {
        int limiteNormal = Catalog.JSON.getFactory().streamReadConstraints().getMaxStringLength();
        String conteudo = "A".repeat(limiteNormal + 1);
        Upload envio = FileUploadJson.read("{\"contentBase64\":\"" + conteudo + "\"}", Upload.class);
        assertEquals(conteudo.length(), envio.contentBase64().length());
        assertEquals(limiteNormal, Catalog.JSON.getFactory().streamReadConstraints().getMaxStringLength());
        assertThrows(IllegalArgumentException.class, () -> FileUploadJson.read("{", Upload.class));
    }
}
