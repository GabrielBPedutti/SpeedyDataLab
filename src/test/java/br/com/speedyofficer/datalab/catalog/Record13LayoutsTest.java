package br.com.speedyofficer.datalab.catalog;

import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.generation.Generator;
import br.com.speedyofficer.datalab.identity.TaxDocument;
import br.com.speedyofficer.datalab.model.Model;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;
import br.com.speedyofficer.datalab.support.ZipFixture;
import br.com.speedyofficer.datalab.validation.Validator;

import org.junit.jupiter.api.Test;
import java.nio.charset.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class Record13LayoutsTest {

    final String proposal = "000123456789";

    String line(String codigo, int largura) {
        return codigo + proposal + " ".repeat(largura - 14);
    }

    String person(String tipo) {
        char[] linha = line("05", 300).toCharArray();
        linha[251] = tipo.equals("F") ? '1' : '2';
        return new String(linha);
    }

    String field(String origem, int inicio, String valor) {
        char[] caracteres = origem.toCharArray();
        valor.getChars(0, valor.length(), caracteres, inicio - 1);
        return new String(caracteres);
    }

    @Test
    void realSaPfIncludesSocialNameAndPjDoesNotTreatItAsPersonalField() {
        String pessoaFisica = field(line("13", 300), 176, "José Original");
        var visualizacao = Record13Layouts.view("santander-emissao-propostas", "F", pessoaFisica);
        assertEquals(300, visualizacao.path("width").asInt());
        assertTrue(java.util.stream.StreamSupport.stream(visualizacao.path("campos").spliterator(), false)
                .anyMatch(campoCatalogo -> campoCatalogo.path("nome").asText().equals("NomeSocial")
                    && campoCatalogo.path("inicio").asInt() == 176
                        && campoCatalogo.path("fim").asInt() == 295));
        assertThrows(IllegalArgumentException.class, () -> Record13Layouts.view("ACSA-TProcesso", "F", pessoaFisica));
        assertThrows(IllegalArgumentException.class, () -> Record13Layouts.view("santander-emissao-propostas", "J",
                field(line("13", 300), 236, "fora do contrato")));
    }

    @Test
    void ansiSaDetectionAndSanitizationPreserveOriginal300ColumnsAndBytesOutsideEdits() throws Exception {
        var codificacao = Charset.forName("windows-1252");
        String nomeSocial = field(line("13", 300), 176, "José Original");
        String origem = person("F") + "\r\n" + nomeSocial + "\r\n" + line("20", 300) + "\r\n";
        byte[] original = origem.getBytes(codificacao);
        var auxiliar = new ZipFixture();
        String arquivoCompactado = auxiliar.zip(Map.of("entrada.txt", original));
        var entrada = auxiliar.tool.inspect(new ZipSanitizer.InspectRequest(arquivoCompactado)).entries().get(0);
        assertEquals("BATCH", entrada.format());
        assertEquals("santander-emissao-propostas", entrada.layout());
        assertEquals("windows-1252", entrada.encoding());
        var resultado = new Sanitizer(new Catalog()).sanitize(new Sanitizer.Request(List.of(new Sanitizer.Input("BATCH",
                null, entrada.layout(), entrada.encoding(), Base64.getEncoder().encodeToString(original))), null));
        var saida = resultado.files().get(0);
        byte[] alterado = Base64.getDecoder().decode(saida.contentBase64());
        String sanitizado = new String(alterado, codificacao);
        assertFalse(sanitizado.contains("José Original"));
        assertEquals(3, sanitizado.lines().count());
        sanitizado.lines().forEach(linha -> assertEquals(300, linha.length()));
        assertTrue(sanitizado.endsWith("\r\n"));
        assertEquals(codificacao.name(), saida.encoding());
        int antes = 0, depois = 0;

        for (var edicao : saida.edits()) {
            int inicio = edicao.startByte(), fim = edicao.endByte();
            assertArrayEquals(Arrays.copyOfRange(original, antes, inicio),
                    Arrays.copyOfRange(alterado, depois, depois + inicio - antes));
            depois += inicio - antes + edicao.replacementBytes();
            antes = fim;
        }
        assertArrayEquals(Arrays.copyOfRange(original, antes, original.length),
                Arrays.copyOfRange(alterado, depois, alterado.length));
    }

    @Test
    void missingOrConflictingOriginalPersonTypeBlocksInsteadOfGuessing() {
        var tipos = Record13Layouts.originalTypes(person("F") + "\n" + person("J"));
        assertEquals("UNKNOWN", tipos.get(proposal));
        assertThrows(IllegalArgumentException.class,
                () -> Record13Layouts.view("santander-emissao-propostas", tipos.get(proposal), line("13", 300)));
        assertFalse(Record13Layouts.isLarguraCompativel("santander-emissao-propostas", 299));
    }

    @Test
    void catalogExposesRealFieldsAndNeverTheTemporaryResto() {
        var campos = new Catalog().generationFields("SA", "EMISSAO", "BATCH");
        var chaves = new HashSet<String>();
        campos.forEach(campoCatalogo -> chaves.add(campoCatalogo.path("key").asText()));
        assertFalse(chaves.contains("batch.IDA.13.resto"));
        assertTrue(chaves.contains("batch.IDA.13.NomeSocial"));
        assertTrue(chaves.contains("batch.IDA.13.CPFCNPJSocioCotista"));
    }

    @Test
    void insuredDocumentKindComesFromOriginalProposalInsteadOfPaddedLength() {
        var catalogo = new Catalog();
        var registro = catalogo.layout("santander-emissao-propostas").path("registros");
        int inicio = 0;

        for (var registroCatalogo : registro) {
            if (registroCatalogo.path("codigo").asText().equals("10")) {
                for (var campoCatalogo : registroCatalogo.path("campos")) {
                    if (campoCatalogo.path("nome").asText().equals("numeroDoCPFOuCGC")) {
                        inicio = campoCatalogo.path("inicio").asInt();
                    }
                }
            }
        }
        assertTrue(inicio > 0);
        String linha = field(line("10", 300), inicio, "00000000000191");
        var codificacao = Charset.forName("windows-1252");
        String origem = person("J") + "\r\n" + linha + "\r\n";
        var resultado = new Sanitizer(catalogo)
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input("BATCH", null, "santander-emissao-propostas",
                                        codificacao.name(), Base64.getEncoder().encodeToString(origem.getBytes(codificacao)))),
                                null));
        String alterado = new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()),
                codificacao).lines()
                .skip(1)
                .findFirst()
                .orElseThrow();
        assertFalse(alterado.substring(inicio - 1, inicio + 13).equals("00000000000191"));
        assertTrue(TaxDocument.validCnpj(alterado.substring(inicio - 1, inicio + 13)));
    }

    @Test
    void generatorUsesTheSelectedConcretePersonLayout() {
        Catalog catalogo = new Catalog();
        Generator gerador = new Generator(catalogo);

        for (String tipo : List.of("1", "2")) {
            String chave = tipo.equals("1") ? "batch.IDA.13.NomeSocial" : "batch.IDA.13.NomeDoSocioRazaoSocial";
            var item = new Model.MovementSpec("emissao", "EMISSAO", "BATCH", "RCF", null, Map.of("personType", tipo),
                    Map.of(chave, "Pessoa Ficticia"), List.of());
            var especificacao = new Model.ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 1589,
                    java.time.LocalDate.of(2026, 10, 8), false, Map.of(), Map.of(), List.of(), List.of(item));
            var pacote = gerador.generate(especificacao);
            var artefatoDeRetorno = pacote.artifacts()
                    .stream()
                    .filter(artefato -> artefato.format().equals("BATCH") && artefato.direction().equals("IDA"))
                    .findFirst()
                    .orElseThrow();
            String texto = new String(Base64.getDecoder().decode(artefatoDeRetorno.contentBase64()),
                    Charset.forName(artefatoDeRetorno.encoding()));
            String linha = texto.lines().filter(linhaRegistro -> linhaRegistro.startsWith("13")).findFirst().orElseThrow();
            assertEquals(300, linha.length());
            assertTrue(linha.contains("Pessoa Ficticia"));
            assertTrue(new Validator(catalogo).validate(pacote, true).valid());
        }

        var itemIncorreto = new Model.MovementSpec("emissao", "EMISSAO", "BATCH", "RCF", null, Map.of("personType", "2"),
                Map.of("batch.IDA.13.NomeSocial", "Pessoa Ficticia"), List.of());
        var incorreto = new Model.ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 1589,
                java.time.LocalDate.of(2026, 10, 8), false, Map.of(), Map.of(), List.of(), List.of(itemIncorreto));
        assertThrows(IllegalArgumentException.class, () -> gerador.generate(incorreto));
    }
}
