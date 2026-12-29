package br.com.speedyofficer.datalab;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class ApplicationDefaultsTest {

    @Test
    void publicDefaultsUseSpeedyDataLabAndPort8096() {
        var opcoes = Arrays.asList(Application.aplicarPadroesDeInicializacao(new String[0]));
        if (System.getProperty("server.port") == null && System.getenv("SERVER_PORT") == null) {
            assertTrue(opcoes.contains("--server.port=8096"));
        }
        if (System.getProperty("spring.application.name") == null && System.getenv("SPRING_APPLICATION_NAME") == null) {
            assertTrue(opcoes.contains("--spring.application.name=SpeedyDataLab"));
        }
    }

    @Test
    void explicitOptionsArePreserved() {
        String[] opcoes = { "--server.port=9000", "--spring.application.name=custom" };
        assertArrayEquals(opcoes, Application.aplicarPadroesDeInicializacao(opcoes));
    }
}
