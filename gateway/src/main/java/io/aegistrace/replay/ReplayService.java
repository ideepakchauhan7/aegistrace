package io.aegistrace.replay;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.aegistrace.identity.AuthenticatedActor;
import io.aegistrace.ledger.LedgerService;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ReplayService {

    private static final Set<String> STATE_KEYS = Set.of("runs", "authorizations", "toolCalls",
            "completed", "failed", "uncertain", "rejected", "unresolved", "orphanOutcomes", "actions");

    private final LedgerService ledger;
    private final ObjectMapper json;
    private final HttpClient http;
    private final String url;
    private final String token;

    public ReplayService(LedgerService ledger, ObjectMapper json,
                         @Value("${aegistrace.replay.url:}") String url,
                         @Value("${aegistrace.replay.internal-token:}") String token) {
        if (!token.isBlank() && token.length() < 32) {
            throw new IllegalArgumentException("Replay internal token must contain at least 32 characters");
        }
        this.ledger = ledger;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        this.url = url;
        this.token = token;
    }

    public JsonNode replay(AuthenticatedActor actor, ReplayRequest request) {
        int limit = request.limit() == null ? 100 : request.limit();
        long after = request.after() == null ? 0 : request.after();
        LedgerService.Snapshot snapshot = ledger.snapshot(actor, after, limit);
        boolean invalidFingerprint = request.expectedFingerprint() != null
                && !request.expectedFingerprint().matches("[0-9a-f]{64}");
        boolean invalidState = request.expectedState() != null && request.expectedState().entrySet().stream()
                .anyMatch(ReplayService::invalidComparisonEntry);
        if (invalidFingerprint || invalidState) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid replay comparison");
        }
        if (url.isBlank() || token.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Replay service is not configured");
        }
        byte[] body;
        try {
            body = json.writeValueAsBytes(new InternalRequest(1, actor.tenantId(), actor.workspaceId(),
                    after, snapshot.headSequence(), snapshot.events(), request.expectedState(),
                    request.expectedFingerprint()));
        } catch (JsonProcessingException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Replay input cannot be serialized");
        }
        try {
            HttpRequest message = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            HttpResponse<String> response = http.send(message, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Replay service rejected the request");
            }
            JsonNode result = json.readTree(response.body());
            if (result == null || !"recorded".equals(result.path("mode").asText())
                    || !result.path("state").isObject() || !result.path("trajectory").isArray()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Replay service returned invalid data");
            }
            return result;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Replay service call interrupted");
        } catch (IOException | IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Replay service is unavailable");
        }
    }

    private static boolean invalidComparisonEntry(Map.Entry<String, Object> entry) {
        if (!STATE_KEYS.contains(entry.getKey())) {
            return true;
        }
        if ("actions".equals(entry.getKey())) {
            if (!(entry.getValue() instanceof Map<?, ?> actions) || actions.size() > 100) {
                return true;
            }
            return actions.entrySet().stream().anyMatch(action ->
                    !(action.getKey() instanceof String) || !(action.getValue() instanceof String));
        }
        return !(entry.getValue() instanceof Integer count) || count < 0;
    }

    public record ReplayRequest(Long after, Integer limit, Map<String, Object> expectedState,
                                String expectedFingerprint) { }

    private record InternalRequest(int schemaVersion, UUID tenantId, UUID workspaceId, long after,
                                   long headSequence, java.util.List<LedgerService.RecordedEvent> events,
                                   Map<String, Object> expectedState, String expectedFingerprint) { }
}
