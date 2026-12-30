package io.aegistrace.replay;

import com.fasterxml.jackson.databind.JsonNode;
import io.aegistrace.identity.IdentityAccess;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/replays")
public class ReplayController {

    private final ReplayService replay;
    private final IdentityAccess access;

    public ReplayController(ReplayService replay, IdentityAccess access) {
        this.replay = replay;
        this.access = access;
    }

    @PostMapping
    public JsonNode replay(@RequestBody ReplayService.ReplayRequest request) {
        return replay.replay(access.current(), request);
    }
}
