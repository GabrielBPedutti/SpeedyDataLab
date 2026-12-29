package br.com.speedyofficer.datalab.storage;

import br.com.speedyofficer.datalab.catalog.Catalog;

import java.io.IOException;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class ExecutionHistory {

    private final JdbcTemplate acessoAoHistorico;

    public ExecutionHistory(JdbcTemplate bancoLocal) {
        this.acessoAoHistorico = bancoLocal;
    }

    public Object list() {
        return acessoAoHistorico.queryForList("select id,kind,status,created_at from executions order by created_at desc limit 100");
    }

    public void save(String id, String kind, String status, Object documento) {
        try {
            acessoAoHistorico.update("MERGE INTO executions (id,kind,status,document) KEY(id) VALUES (?,?,?,?)", id,
                    kind, status,
                    Catalog.JSON.writeValueAsString(documento));
        } catch (IOException excecao) {
            throw new IllegalStateException(excecao);
        }
    }
}
