package io.aegistrace.replay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.aegistrace.identity.IdentityAccess;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/evaluations")
public class EvaluationController {
    private final IdentityAccess access;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final String url;
    private final String token;

    public EvaluationController(IdentityAccess access, ObjectMapper json,
                                @Value("${aegistrace.evaluation.url:}") String url,
                                @Value("${aegistrace.replay.internal-token:}") String token) {
        this.access = access;
        this.json = json;
        this.url = url;
        this.token = token;
    }

    @GetMapping("/suite")
    public JsonNode suite(@RequestParam(name = "seed", defaultValue = "7") int seed) {
        requireReviewer();
        if (seed < 0 || seed > 1_000_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid seed");
        }
        return forward("GET", null, "/suite?seed=" + seed);
    }

    @PostMapping
    public JsonNode evaluate(@RequestBody JsonNode request) {
        requireReviewer();
        byte[] body;
        try {
            body = json.writeValueAsBytes(request);
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid evaluation input");
        }
        if (body.length > 1_000_000) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Evaluation input is too large");
        }
        return forward("POST", body, "");
    }

    private void requireReviewer() {
        if (!("ADMINISTRATOR".equals(access.current().role())
                || "SECURITY_REVIEWER".equals(access.current().role())
                || "AUDITOR".equals(access.current().role()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Review permission required");
        }
    }

    private JsonNode forward(String method, byte[] body, String suffix) {
        if (url.isBlank() || token.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Evaluation service is not configured");
        }
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url + suffix))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + token);
            HttpRequest request = "GET".equals(method) ? builder.GET().build()
                    : builder.header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 422 || response.statusCode() == 400) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid evaluation input");
            }
            if (response.statusCode() != 200 || response.body().length() > 2_000_000) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Evaluation service rejected the request");
            }
            return json.readTree(response.body());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Evaluation service call interrupted");
        } catch (IOException | IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Evaluation service is unavailable");
        }
    }
}
