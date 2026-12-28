package br.com.speedyofficer.datalab;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class ApplicationDefaultsTest {

    @Test
    void publicDefaultsUseSpeedyDataLabAndPort8096() {
        var options = Arrays.asList(Application.withPublicDefaults(new String[0]));
        if (System.getProperty("server.port") == null && System.getenv("SERVER_PORT") == null) {
            assertTrue(options.contains("--server.port=8096"));
        }
        if (System.getProperty("spring.application.name") == null && System.getenv("SPRING_APPLICATION_NAME") == null) {
            assertTrue(options.contains("--spring.application.name=SpeedyDataLab"));
        }
    }

    @Test
    void explicitOptionsArePreserved() {
        String[] options = { "--server.port=9000", "--spring.application.name=custom" };
        assertArrayEquals(options, Application.withPublicDefaults(options));
    }
}
