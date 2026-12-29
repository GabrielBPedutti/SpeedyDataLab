package br.com.speedyofficer.datalab.server;

import java.io.IOException;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice(basePackageClasses = ApiExceptionHandler.class)
public class ApiExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<?> bad(IllegalArgumentException excecao) {
        return ResponseEntity.badRequest().body(Map.of("error", excecao.getMessage()));
    }

    // Falhas de I/O podem incluir caminhos locais na mensagem original.
    @ExceptionHandler(IOException.class)
    public ResponseEntity<?> io(IOException excecao) {
        return ResponseEntity.status(500).body(Map.of("error", "Falha ao acessar artefatos locais"));
    }
}
