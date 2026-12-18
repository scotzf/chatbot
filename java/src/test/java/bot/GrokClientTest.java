package bot;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** GrokClient against a local fake of xAI's streaming endpoint. */
class GrokClientTest {

    enum Mode { OK, SILENT, SLOW, AUTH, NOT_FOUND, RATE, BAD_KEY_400, MODEL_GONE, NO_CHAT_MODELS }

    HttpServer server;
    final AtomicReference<Mode> mode = new AtomicReference<>(Mode.OK);
    final AtomicReference<String> lastBody = new AtomicReference<>();
    static final List<Message> HI = List.of(new Message("user", "hi"));

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", this::handle);
        server.createContext("/v1/models", this::models);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    static String chunk(String text) {
        return "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"" + text + "\"}}]}\n\n";
    }

    void models(HttpExchange ex) throws IOException {
        String list = mode.get() == Mode.NO_CHAT_MODELS
            ? "{\"object\":\"list\",\"data\":[{\"id\":\"whisper-large-v3\"}]}"
            : "{\"object\":\"list\",\"data\":[{\"id\":\"whisper-large-v3\"},{\"id\":\"good-model\"}]}";
        byte[] b = list.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(200, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }

    void handle(HttpExchange ex) throws IOException {
        lastBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        boolean modelGone = (mode.get() == Mode.MODEL_GONE || mode.get() == Mode.NO_CHAT_MODELS)
            && !lastBody.get().contains("\"model\":\"good-model\"");
        if (modelGone) {
            byte[] b = "{\"error\":{\"message\":\"The model `bad-model` does not exist or you do not have access to it.\",\"code\":\"model_not_found\"}}"
                .getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(404, b.length);
            ex.getResponseBody().write(b);
            ex.close();
            return;
        }
        int status = switch (mode.get()) {
            case AUTH -> 401;
            case NOT_FOUND -> 404;
            case RATE -> 429;
            case BAD_KEY_400 -> 400;
            default -> 200;
        };
        if (status != 200) {
            String err = mode.get() == Mode.BAD_KEY_400 ? "Incorrect API key provided." : "x";
            byte[] b = ("{\"error\":\"" + err + "\"}").getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(status, b.length);
            ex.getResponseBody().write(b);
            ex.close();
            return;
        }
        try {
            if (mode.get() == Mode.SILENT) Thread.sleep(2000);
            ex.getResponseHeaders().add("Content-Type", "text/event-stream");
            ex.sendResponseHeaders(200, 0);
            OutputStream out = ex.getResponseBody();
            out.write(": keep-alive comment\n\n".getBytes(StandardCharsets.UTF_8));
            for (String w : new String[] {"Hello", " there", "!"}) {
                if (mode.get() == Mode.SLOW) Thread.sleep(300);
                out.write(chunk(w).getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            out.write("data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n".getBytes(StandardCharsets.UTF_8));
            out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (InterruptedException | IOException e) {
            ex.close();
        }
    }

    GrokClient client(Duration firstWord, Duration total) {
        return new GrokClient("test-key", "grok-4", firstWord, total, url());
    }

    GrokClient client() {
        return client(Duration.ofSeconds(10), Duration.ofSeconds(60));
    }

    static List<String> drain(Chunks c) {
        List<String> out = new ArrayList<>();
        try (c) {
            while (c.hasNext()) out.add(c.next());
        }
        return out;
    }

    static String titleOf(Runnable r) {
        GrokError e = assertThrows(GrokError.class, r::run);
        return e.title();
    }

    @Test
    void streamsWords() {
        assertEquals(List.of("Hello", " there", "!"), drain(client().stream(HI)));
        assertTrue(lastBody.get().contains("\"stream\":true"));
        assertTrue(lastBody.get().contains("\"model\":\"grok-4\""));
    }

    @Test
    void firstWordTimeout() {
        mode.set(Mode.SILENT);
        assertEquals("Timed out", titleOf(() -> drain(client(Duration.ofMillis(500), Duration.ofSeconds(60)).stream(HI))));
    }

    @Test
    void totalTimeout() {
        mode.set(Mode.SLOW);
        assertEquals("Too slow", titleOf(() -> drain(client(Duration.ofSeconds(10), Duration.ofMillis(500)).stream(HI))));
    }

    @Test
    void badKey() {
        mode.set(Mode.AUTH);
        assertEquals("Bad API key", titleOf(() -> drain(client().stream(HI))));
    }

    @Test
    void unknownModel() {
        mode.set(Mode.NOT_FOUND);
        assertEquals("Unknown model", titleOf(() -> drain(client().stream(HI))));
    }

    @Test
    void rateLimited() {
        mode.set(Mode.RATE);
        assertEquals("Rate limited", titleOf(() -> drain(client().stream(HI))));
    }

    @Test
    void noServer() {
        var c = new GrokClient("k", "grok-4", Duration.ofSeconds(2), Duration.ofSeconds(5), "http://127.0.0.1:9/v1");
        String title = titleOf(() -> drain(c.stream(HI)));
        assertTrue(title.equals("No internet") || title.equals("Timed out"), title);
    }

    @Test
    void missingKey() {
        GrokError e = assertThrows(GrokError.class, () -> new GrokClient(null, "grok-4").stream(HI));
        assertEquals("No API key", e.title());
        assertTrue(e.hint().contains("/key"));
    }

    @Test
    void closeStopsStream() {
        mode.set(Mode.SLOW);
        Chunks c = client().stream(HI);
        assertTrue(c.hasNext());
        assertEquals("Hello", c.next());
        c.close();
        assertThrows(Chunks.Cancelled.class, c::hasNext);
    }

    @Test
    void streamReturnsAtOnceAndCanBeStoppedWhileWaiting() {
        mode.set(Mode.SILENT);
        long t0 = System.nanoTime();
        Chunks c = client().stream(HI);
        assertTrue(System.nanoTime() - t0 < 500_000_000L, "stream() must not wait for Grok");
        new Thread(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException ignored) {
                // test thread
            }
            c.close(); // like Ctrl+C
        }).start();
        long t1 = System.nanoTime();
        assertThrows(Chunks.Cancelled.class, c::hasNext);
        assertTrue(System.nanoTime() - t1 < 1_500_000_000L, "stop must be quick");
    }

    @Test
    void errorsReadFromBody() {
        // what xAI really sends for a wrong key
        String xaiBadKey = "{\"code\":\"invalid-argument\",\"error\":\"Incorrect API key provided. "
            + "You can obtain an API key from https://console.x.ai.\"}";
        assertEquals("Bad API key", GrokClient.errorFor(400, xaiBadKey).title());
        assertEquals("Bad API key", GrokClient.errorFor(401, "").title());
        assertEquals("No credit", GrokClient.errorFor(403, "{\"error\":\"Your team doesn't have any credits\"}").title());
        assertEquals("Unknown model", GrokClient.errorFor(400, "{\"error\":\"The model grok-x does not exist\"}").title());
        assertEquals("Unknown model", GrokClient.errorFor(404, "").title());
        assertEquals("Rate limited", GrokClient.errorFor(429, "").title());
        assertEquals("AI error", GrokClient.errorFor(500, "boom").title());
    }

    @Test
    void badKeyAs400FromServer() {
        mode.set(Mode.BAD_KEY_400);
        assertEquals("Bad API key", titleOf(() -> drain(client().stream(HI))));
    }

    @Test
    void providerFromKey() {
        assertEquals(GrokClient.Provider.GROQ, GrokClient.Provider.forKey("gsk_abc"));
        assertEquals(GrokClient.Provider.XAI, GrokClient.Provider.forKey("xai-abc"));
        assertEquals(GrokClient.Provider.XAI, GrokClient.Provider.forKey("something-else"));
        assertEquals(GrokClient.Provider.XAI, GrokClient.Provider.forKey(null));
        assertEquals("https://api.groq.com/openai/v1", GrokClient.Provider.GROQ.baseUrl());
        assertEquals("Groq", GrokClient.Provider.GROQ.label());
        assertEquals("Grok", GrokClient.Provider.XAI.label());
    }

    @Test
    void forKeyPicksProviderAndDefaultModel() {
        GrokClient groq = GrokClient.forKey(" gsk_abc ", null, Duration.ofSeconds(10), Duration.ofSeconds(60));
        assertEquals(GrokClient.Provider.GROQ, groq.provider());
        assertEquals("llama-3.3-70b-versatile", groq.model());
        GrokClient xai = GrokClient.forKey("xai-abc", null, Duration.ofSeconds(10), Duration.ofSeconds(60));
        assertEquals("grok-4", xai.model());
        assertEquals("my-model", GrokClient.forKey("gsk_abc", "my-model", Duration.ofSeconds(10), Duration.ofSeconds(60)).model());
    }

    @Test
    void unknownModelFallsBackToOneTheServiceOffers() {
        mode.set(Mode.MODEL_GONE);
        GrokClient c = new GrokClient("test-key", "bad-model", Duration.ofSeconds(10), Duration.ofSeconds(60), url());
        List<String> changed = new ArrayList<>();
        c.onModelChange(changed::add);
        assertEquals(List.of("Hello", " there", "!"), drain(c.stream(HI)));
        assertEquals("good-model", c.model());
        assertEquals(List.of("good-model"), changed);
        assertEquals(List.of("Hello", " there", "!"), drain(c.stream(HI))); // next time: straight away
        assertEquals(List.of("good-model"), changed);
    }

    @Test
    void unknownModelWithNothingUsableNamesTheModel() {
        mode.set(Mode.NO_CHAT_MODELS);
        GrokClient c = new GrokClient("test-key", "bad-model", Duration.ofSeconds(10), Duration.ofSeconds(60), url());
        GrokError e = assertThrows(GrokError.class, () -> drain(c.stream(HI)));
        assertEquals("Unknown model", e.title());
        assertTrue(e.hint().contains("bad-model"), e.hint());
    }

    @Test
    void pickModel() {
        var groq = GrokClient.Provider.GROQ;
        assertEquals("openai/gpt-oss-20b",
            GrokClient.pickModel(groq, List.of("whisper-large-v3", "openai/gpt-oss-20b", "llama-3.1-8b-instant")));
        assertEquals("some-new-chat",
            GrokClient.pickModel(groq, List.of("whisper-large-v3", "meta-llama/llama-guard-4-12b", "some-new-chat")));
        assertEquals("grok-5",
            GrokClient.pickModel(GrokClient.Provider.XAI, List.of("grok-2-image", "grok-4", "grok-5")));
        assertNull(GrokClient.pickModel(groq, List.of("whisper-large-v3", "playai-tts")));
        assertNull(GrokClient.pickModel(groq, List.of()));
    }

    @Test
    void decommissionedModelIsUnknownModel() {
        assertEquals("Unknown model", GrokClient.errorFor(400,
            "{\"error\":{\"message\":\"The model `x` has been decommissioned\"}}").title());
    }

    @Test
    void parsesSseLines() {
        assertEquals("Hi", GrokClient.contentOf("data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}"));
        assertNull(GrokClient.contentOf("data: {\"choices\":[{\"delta\":{}}]}"));
        assertNull(GrokClient.contentOf(": comment"));
        assertNull(GrokClient.contentOf(""));
        assertNull(GrokClient.contentOf("data: not json"));
    }
}
