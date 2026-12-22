package com.tomatolive.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Gemini path against a local stand-in for the API, so no key and no network are needed. */
class LlmClientTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CALL = "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":"
            + "[{\"functionCall\":{\"name\":\"get_order_details\",\"args\":{}}}]}}]}";
    private static final String TEXT = "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":"
            + "[{\"text\":\"Your order is READY.\"}]}}]}";

    private HttpServer server;
    private final List<JsonNode> bodies = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<String> keyHeader = new AtomicReference<>();
    private final AtomicReference<String> requestedPath = new AtomicReference<>();
    private volatile Responder responder;

    private interface Responder {
        int status(JsonNode body, int requestNumber) throws Exception;
    }

    /** First successful request gets a function call; once the tool result is sent back, final text. */
    private String reply(JsonNode body) {
        return body.path("contents").size() > 1 ? TEXT : CALL;
    }

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            JsonNode body = MAPPER.readTree(exchange.getRequestBody().readAllBytes());
            bodies.add(body);
            keyHeader.set(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
            requestedPath.set(exchange.getRequestURI().toString());
            int status;
            try {
                status = responder.status(body, bodies.size());
            } catch (Exception e) {
                status = 500;
            }
            byte[] out = (status == 200 ? reply(body) : "{\"error\":\"nope\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private LlmClient client(long requestSeconds, long deadlineSeconds, String thinking) {
        return new LlmClient(MAPPER, "test-key-not-real", "", "http://127.0.0.1:" + server.getAddress().getPort(),
                requestSeconds, deadlineSeconds, thinking);
    }

    private static final Function<String, Object> TOOLS = name -> Map.of("status", "READY");

    @Test
    void geminiToolLoopSendsKeyInHeaderAndLowThinking() throws Exception {
        responder = (body, n) -> 200;
        List<String> ran = new ArrayList<>();
        String answer = client(5, 10, "low").answer("where is my order?", List.of("get_order_details"),
                name -> { ran.add(name); return TOOLS.apply(name); });

        assertEquals("Your order is READY.", answer);
        assertEquals(List.of("get_order_details"), ran);
        assertEquals(2, bodies.size());
        assertEquals("low", bodies.get(0).path("generationConfig").path("thinkingConfig").path("thinkingLevel").asText());
        assertEquals("test-key-not-real", keyHeader.get());
        assertFalse(requestedPath.get().contains("test-key"), "the key must never be in the URL");
        assertTrue(requestedPath.get().contains("gemini-3.5-flash-lite:generateContent"));
        // the model's function call is echoed back with our result
        assertEquals("get_order_details", bodies.get(1).path("contents").get(2).path("parts").get(0)
                .path("functionResponse").path("name").asText());
    }

    @Test
    void retriesWithoutThinkingSettingWhenTheApiRejectsItAndRemembersIt() throws Exception {
        responder = (body, n) -> body.has("generationConfig") ? 400 : 200;
        LlmClient client = client(5, 10, "low");
        assertEquals("Your order is READY.", client.answer("q", List.of("get_order_details"), TOOLS));

        assertTrue(bodies.get(0).has("generationConfig"));
        assertFalse(bodies.get(1).has("generationConfig"), "the retry and later turns omit the setting");
        assertFalse(bodies.get(2).has("generationConfig"));

        int before = bodies.size();
        assertEquals("Your order is READY.", client.answer("again", List.of("get_order_details"), TOOLS));
        assertFalse(bodies.get(before).has("generationConfig"), "a later answer does not try the setting again");
        assertEquals(before + 2, bodies.size(), "no wasted request");
    }

    @Test
    void thinkingSettingCanBeTurnedOff() throws Exception {
        responder = (body, n) -> 200;
        client(5, 10, "").answer("q", List.of("get_order_details"), TOOLS);
        assertFalse(bodies.get(0).has("generationConfig"));
    }

    @Test
    void slowModelFailsWithTimeoutInsideTheDeadline() {
        responder = (body, n) -> { Thread.sleep(4000); return 200; };
        long started = System.nanoTime();
        LlmClient.LlmException e = assertThrows(LlmClient.LlmException.class,
                () -> client(1, 2, "low").answer("q", List.of("get_order_details"), TOOLS));
        long seconds = (System.nanoTime() - started) / 1_000_000_000L;

        assertEquals("timeout", e.reason());
        assertTrue(seconds <= 3, "gave up after " + seconds + "s");
    }

    @Test
    void errorStatusBecomesACodeWithoutUpstreamTextOrKey() {
        responder = (body, n) -> 429;
        LlmClient.LlmException e = assertThrows(LlmClient.LlmException.class,
                () -> client(5, 10, "low").answer("q", List.of("get_order_details"), TOOLS));

        assertEquals("http_429", e.reason());
        assertNotNull(e.getMessage());
        assertFalse(e.getMessage().contains("test-key"));
        assertFalse(e.getMessage().contains("nope"));
    }

    @Test
    void connectionFailureIsReportedAsNetwork() throws Exception {
        LlmClient dead = new LlmClient(MAPPER, "test-key-not-real", "", "http://127.0.0.1:1", 2, 4, "low");
        LlmClient.LlmException e = assertThrows(LlmClient.LlmException.class,
                () -> dead.answer("q", List.of("get_order_details"), TOOLS));
        assertEquals("network", e.reason());
    }
}
