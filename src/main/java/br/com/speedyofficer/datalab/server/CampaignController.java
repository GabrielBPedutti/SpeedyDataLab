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

    private final CampaignEngine campaigns;
    private final ExecutionHistory history;

    public CampaignController(CampaignEngine campaigns, ExecutionHistory history) {
        this.campaigns = campaigns;
        this.history = history;
    }

    @PostMapping("/campaigns")
    public Object campaignUpload(@RequestBody String body) {
        return campaign(FileUploadJson.read(body, CampaignSpec.class));
    }

    public Object campaign(CampaignSpec spec) {
        String id = campaigns.start(spec);
        history.save(id, "CAMPAIGN", "QUEUED", spec);
        return Map.of("id", id);
    }

    @GetMapping("/campaigns/{id}")
    public Object progress(@PathVariable String id) {
        return campaigns.progress(id);
    }

    @PostMapping("/campaigns/{id}/cancel")
    public Object cancel(@PathVariable String id) {
        campaigns.cancel(id);
        return Map.of("requested", true);
    }
}
