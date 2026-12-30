package io.aegistrace.replay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.aegistrace.identity.AuthenticatedActor;
import io.aegistrace.ledger.LedgerService;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class ReplayServiceTests {

    private static final String TOKEN = "test-replay-internal-token-at-least-32-characters";
    private final ObjectMapper json = new ObjectMapper();
    private final AuthenticatedActor actor = new AuthenticatedActor(UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), null, "AUDITOR", "USER", false);

    @Test
    void forwardsOnlyScopedRecordedEventsToVersionedAuthenticatedApi() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/replays", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"mode\":\"recorded\",\"state\":{},\"trajectory\":[]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (var output = exchange.getResponseBody()) {
                output.write(response);
            }
        });
        server.start();
        try {
            LedgerService ledger = ledger(new LedgerService.Snapshot(1,
                    List.of(new LedgerService.RecordedEvent(1, "{\"type\":\"RUN_STARTED\"}",
                            "0".repeat(64), "a".repeat(64)))));
            ReplayService replay = new ReplayService(ledger, json,
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/internal/v1/replays", TOKEN);

            var result = replay.replay(actor, new ReplayService.ReplayRequest(0L, 1, Map.of("runs", 1), null));

            assertThat(result.path("mode").asText()).isEqualTo("recorded");
            assertThat(authorization.get()).isEqualTo("Bearer " + TOKEN);
            var sent = json.readTree(body.get());
            assertThat(sent.path("schemaVersion").asInt()).isEqualTo(1);
            assertThat(sent.path("tenantId").asText()).isEqualTo(actor.tenantId().toString());
            assertThat(sent.path("workspaceId").asText()).isEqualTo(actor.workspaceId().toString());
            assertThat(sent.path("events").get(0).path("eventJson").asText())
                    .isEqualTo("{\"type\":\"RUN_STARTED\"}");
            assertThat(sent.path("expectedState").path("runs").asInt()).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void refusesReplayWhenLedgerVerificationFails() {
        LedgerService ledger = new LedgerService(null, json, null) {
            @Override
            public Snapshot snapshot(AuthenticatedActor caller, long after, int limit) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Ledger integrity check failed");
            }
        };
        ReplayService replay = new ReplayService(ledger, json, "http://127.0.0.1:1/internal/v1/replays", TOKEN);

        assertThatThrownBy(() -> replay.replay(actor, new ReplayService.ReplayRequest(0L, 1, null, null)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
    }

    @Test
    void rejectsInvalidComparisonBeforeCallingReplayService() {
        ReplayService replay = new ReplayService(ledger(new LedgerService.Snapshot(0, List.of())),
                json, "", "");

        assertThatThrownBy(() -> replay.replay(actor,
                new ReplayService.ReplayRequest(0L, 1, Map.of("completed", -1), null)))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("400");
        assertThatThrownBy(() -> replay.replay(actor,
                new ReplayService.ReplayRequest(0L, 1, null, "not-a-fingerprint")))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("400");
        assertThatThrownBy(() -> replay.replay(actor,
                new ReplayService.ReplayRequest(0L, 1, Map.of("actions", Map.of("id", 1)), null)))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("400");
    }

    private LedgerService ledger(LedgerService.Snapshot snapshot) {
        return new LedgerService(null, json, null) {
            @Override
            public Snapshot snapshot(AuthenticatedActor caller, long after, int limit) {
                assertThat(caller).isEqualTo(actor);
                assertThat(after).isZero();
                assertThat(limit).isEqualTo(1);
                return snapshot;
            }
        };
    }
}
