package br.com.speedyofficer.datalab.payload;

import br.com.speedyofficer.datalab.catalog.Catalog;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FileUploadJsonTest {

    record Upload(String contentBase64) {
    }

    @Test
    void acceptsLargeFileEnvelopesWithoutChangingOrdinaryParserLimits() {
        int ordinaryLimit = Catalog.JSON.getFactory().streamReadConstraints().getMaxStringLength();
        String content = "A".repeat(ordinaryLimit + 1);
        Upload upload = FileUploadJson.read("{\"contentBase64\":\"" + content + "\"}", Upload.class);
        assertEquals(content.length(), upload.contentBase64().length());
        assertEquals(ordinaryLimit, Catalog.JSON.getFactory().streamReadConstraints().getMaxStringLength());
        assertThrows(IllegalArgumentException.class, () -> FileUploadJson.read("{", Upload.class));
    }
}
