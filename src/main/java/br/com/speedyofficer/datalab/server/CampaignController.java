package br.com.speedyofficer.datalab.server;

import br.com.speedyofficer.datalab.execution.CampaignEngine;
import br.com.speedyofficer.datalab.payload.FileUploadJson;
import br.com.speedyofficer.datalab.storage.ExecutionHistory;

import java.util.Map;

import org.springframework.web.bind.annotation.*;

import static br.com.speedyofficer.datalab.model.Model.*;

@RestController
@RequestMapping("/api")
public class CampaignController {

    private final CampaignEngine motorDeCampanhas;
    private final ExecutionHistory historicoDeExecucoes;

    public CampaignController(CampaignEngine campanhas, ExecutionHistory historico) {
        this.motorDeCampanhas = campanhas;
        this.historicoDeExecucoes = historico;
    }

    @PostMapping("/campaigns")
    public Object campaignUpload(@RequestBody String body) {
        return campaign(FileUploadJson.read(body, CampaignSpec.class));
    }

    public Object campaign(CampaignSpec spec) {
        String identificador = motorDeCampanhas.start(spec);
        historicoDeExecucoes.save(identificador, "CAMPAIGN", "QUEUED", spec);
        return Map.of("id", identificador);
    }

    @GetMapping("/campaigns/{id}")
    public Object progress(@PathVariable String id) {
        return motorDeCampanhas.progress(id);
    }

    @PostMapping("/campaigns/{id}/cancel")
    public Object cancel(@PathVariable String id) {
        motorDeCampanhas.cancel(id);
        return Map.of("requested", true);
    }
}
