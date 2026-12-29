package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Case;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Field;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class WorkspaceData {

    private WorkspaceData() {
    }

    record Slot(Field field, String fileId, int line, String pointer, int xmlIndex, JsonNode definition) {
    }

    static final class Part {

        String id;
        String idArquivo;
        String registro = "";
        String produto = "";

        String proposta = "";
        String tipoDaProposta = "INSURER";
        String apolice = "";
        String apoliceAnterior = "";
        String endosso = "";
        String movimento = "ARQUIVO";
        List<Slot> posicoes = new ArrayList<>();
        Set<Integer> linhas = new LinkedHashSet<>();
        Map<String, String> referencias = new LinkedHashMap<>();
    }

    record Analysis(List<Case> cases, List<Part> parts, Map<String, Slot> slots, Map<String, List<Part>> caseParts,
            Map<String, List<Slot>> aliases) {
    }
}
