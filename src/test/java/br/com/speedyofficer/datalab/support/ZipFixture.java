package br.com.speedyofficer.datalab.support;

import java.io.*;
import java.util.*;
import java.util.zip.*;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.files.ZipSanitizer;

public class ZipFixture {

    protected final Catalog catalog = new Catalog();
    public final ZipSanitizer tool = new ZipSanitizer(catalog);

    public String zip(Map<String, byte[]> files) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var itemDoMapa : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(itemDoMapa.getKey()));
                zip.write(itemDoMapa.getValue());
                zip.closeEntry();
            }
        }

        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    public Map<String, byte[]> unzip(String base64) throws Exception {
        var saida = new LinkedHashMap<String, byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(base64)))) {
            ZipEntry entradaZip;
            while ((entradaZip = zip.getNextEntry()) != null) {
                saida.put(entradaZip.getName(), zip.readAllBytes());
            }
        }

        return saida;
    }
}
