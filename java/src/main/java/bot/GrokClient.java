package bot;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Streaming client for Grok (xAI) or Groq: both speak the same OpenAI-style chat API. The key
 * decides which: Groq keys start with "gsk_", xAI keys with "xai-". Time limits and friendly errors.
 *
 * <p>Time limits: Grok must send its first word within {@code firstWord}, and never go silent for
 * longer than that mid-reply. The whole reply must finish within {@code total}.
 */
public final class GrokClient implements ReplySource {

    public static final String XAI_BASE_URL = "https://api.x.ai/v1";

    /** Where a key belongs, and that service's default model. */
    public enum Provider {
        XAI("Grok", XAI_BASE_URL, "grok-4", "GROK_MODEL", List.of()),
        GROQ("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", "GROQ_MODEL",
            List.of("llama-3.3-70b-versatile", "openai/gpt-oss-120b", "openai/gpt-oss-20b", "llama-3.1-8b-instant"));

        private final String label;
        private final String baseUrl;
        private final String defaultModel;
        private final String modelSetting;
        private final List<String> preferred;

        Provider(String label, String baseUrl, String defaultModel, String modelSetting, List<String> preferred) {
            this.label = label;
            this.baseUrl = baseUrl;
            this.defaultModel = defaultModel;
            this.modelSetting = modelSetting;
            this.preferred = preferred;
        }

        /** The .env setting that names this service's model. */
        public String modelSetting() {
            return modelSetting;
        }

        public String label() {
            return label;
        }

        public String baseUrl() {
            return baseUrl;
        }

        public String defaultModel() {
            return defaultModel;
        }

        public static Provider forKey(String key) {
            return key != null && key.strip().startsWith("gsk_") ? GROQ : XAI;
        }
    }

    /** A client for whichever service the key belongs to; {@code model} null means its default. */
    public static GrokClient forKey(String key, String model, Duration firstWord, Duration total) {
        Provider p = Provider.forKey(key);
        String m = model == null || model.isBlank() ? p.defaultModel() : model.strip();
        return new GrokClient(key, m, firstWord, total, p.baseUrl());
    }

    private final String apiKey;
    private volatile String model;
    private volatile java.util.function.Consumer<String> onModelChange = m -> {};
    private final Duration firstWord;
    private final Duration total;
    private final String baseUrl;
    private final HttpClient http;

    public GrokClient(String apiKey, String model, Duration firstWord, Duration total, String baseUrl) {
        this.apiKey = apiKey == null || apiKey.isBlank() ? null : apiKey.strip();
        this.model = model;
        this.firstWord = firstWord;
        this.total = total;
        this.baseUrl = baseUrl;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    public GrokClient(String apiKey, String model) {
        this(apiKey, model, Duration.ofSeconds(10), Duration.ofSeconds(60), XAI_BASE_URL);
    }

    public boolean hasKey() {
        return apiKey != null;
    }

    public Provider provider() {
        return Provider.forKey(apiKey);
    }

    public String model() {
        return model;
    }

    /** Called when the configured model was unavailable and another one was picked. */
    public void onModelChange(java.util.function.Consumer<String> listener) {
        this.onModelChange = listener;
    }

    /** Words in model names that aren't for chatting. */
    private static final List<String> NOT_CHAT = List.of(
        "whisper", "tts", "guard", "embed", "image", "vision", "imagine", "orpheus", "speech",
        "audio", "transcri", "moderation");

    /** A good chat model from what the service offers, or null if none fits. */
    static String pickModel(Provider provider, List<String> ids) {
        List<String> usable = new java.util.ArrayList<>();
        for (String id : ids) {
            String lower = id.toLowerCase(java.util.Locale.ROOT);
            if (NOT_CHAT.stream().noneMatch(lower::contains)) usable.add(id);
        }
        for (String p : provider.preferred) if (usable.contains(p)) return p;
        if (provider == Provider.XAI) {
            // Newest Grok: names sort by version (grok-3 < grok-4 < grok-5).
            String best = usable.stream().filter(id -> id.contains("grok")).max(String::compareTo).orElse(null);
            if (best != null) return best;
        }
        return usable.isEmpty() ? null : usable.get(0);
    }

    /** The model ids this key may use, or an empty list if the service won't say. */
    List<String> listModels() {
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/models"))
            .timeout(firstWord)
            .header("Authorization", "Bearer " + apiKey)
            .GET()
            .build();
        List<String> ids = new java.util.ArrayList<>();
        try {
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() != 200) return ids;
            JsonArray data = JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonArray("data");
            if (data == null) return ids;
            for (JsonElement e : data) {
                JsonObject m = e.getAsJsonObject();
                if (m.has("active") && !m.get("active").getAsBoolean()) continue;
                if (m.has("id")) ids.add(m.get("id").getAsString());
            }
        } catch (IOException | RuntimeException e) {
            return ids;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return ids;
    }

    private HttpRequest chatRequest(JsonArray msgs, String useModel) {
        JsonObject body = new JsonObject();
        body.addProperty("model", useModel);
        body.add("messages", msgs);
        body.addProperty("stream", true);
        return HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
            .timeout(firstWord) // until the service starts answering
            .header("Authorization", "Bearer " + apiKey)
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
            .build();
    }

    @Override
    public Chunks stream(List<Message> messages) {
        if (apiKey == null) throw new GrokError("No API key", "Type /key to add one");
        long deadline = System.nanoTime() + total.toNanos();

        JsonArray msgs = new JsonArray();
        for (Message m : messages) {
            JsonObject o = new JsonObject();
            o.addProperty("role", m.role());
            o.addProperty("content", m.content());
            msgs.add(o);
        }
        return new Stream(msgs, deadline);
    }

    /** Turn a failed response into a message, using the error text when it says more than the code. */
    static GrokError errorFor(int status, String body) {
        String text = body == null ? "" : body.toLowerCase(java.util.Locale.ROOT);
        if (text.contains("credit")) return new GrokError("No credit", "Add credit to your account");
        if (status == 401 || status == 403 || text.contains("api key")) {
            return new GrokError("Bad API key", "Type /key to change it");
        }
        if (status == 404 || text.contains("model")
                && (text.contains("not exist") || text.contains("not found") || text.contains("decommissioned"))) {
            return new GrokError("Unknown model", "Model not available");
        }
        if (status == 429) return new GrokError("Rate limited", "Wait a moment and try again");
        return new GrokError("AI error", "Something went wrong on its side (" + status + ")");
    }

    /** The text in one server-sent-event line, or null if it carries none. */
    static String contentOf(String line) {
        if (!line.startsWith("data:")) return null;
        String data = line.substring(5).strip();
        if (data.isEmpty() || data.equals("[DONE]")) return null;
        try {
            JsonArray choices = JsonParser.parseString(data).getAsJsonObject().getAsJsonArray("choices");
            if (choices == null || choices.isEmpty()) return null;
            JsonObject delta = choices.get(0).getAsJsonObject().getAsJsonObject("delta");
            if (delta == null) return null;
            JsonElement content = delta.get("content");
            if (content == null || content.isJsonNull()) return null;
            String s = content.getAsString();
            return s.isEmpty() ? null : s;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Reads the event stream on a background thread; the chat pulls pieces with time limits. */
    private final class Stream implements Chunks {
        private static final Object END = new Object();
        private static final Object CANCEL = new Object();

        private final BlockingQueue<Object> queue = new LinkedBlockingQueue<>();
        private final JsonArray msgs;
        private final long deadline;
        private final Thread worker;
        private volatile InputStream body;
        private volatile boolean closed;
        private String next;
        private boolean done;

        Stream(JsonArray msgs, long deadline) {
            this.msgs = msgs;
            this.deadline = deadline;
            // The request runs here too, so the chat can show a spinner and Ctrl+C works while waiting.
            worker = new Thread(this::run, "grok-stream");
            worker.setDaemon(true);
            worker.start();
        }

        private void run() {
            for (int attempt = 0; attempt < 2; attempt++) {
                if (!attempt()) return;
            }
        }

        /** One try. Returns true to try again (the model was swapped for one that exists). */
        private boolean attempt() {
            String useModel = model;
            HttpResponse<InputStream> response;
            try {
                response = http.send(chatRequest(msgs, useModel), HttpResponse.BodyHandlers.ofInputStream());
            } catch (HttpConnectTimeoutException | ConnectException e) {
                fail(new GrokError("No internet", "Couldn't reach the AI"));
                return false;
            } catch (HttpTimeoutException e) {
                fail(new GrokError("Timed out", "The AI took too long to answer"));
                return false;
            } catch (IOException e) {
                fail(new GrokError("No internet", "Couldn't reach the AI"));
                return false;
            } catch (InterruptedException e) {
                return false; // stopped with close()
            }
            body = response.body();
            if (closed) {
                closeQuietly(body);
                return false;
            }
            if (response.statusCode() != 200) {
                String text = "";
                try (InputStream b = body) {
                    text = new String(b.readNBytes(4096), StandardCharsets.UTF_8);
                } catch (IOException ignored) {
                    // the status code alone will do
                }
                GrokError error = errorFor(response.statusCode(), text);
                if (error.title().equals("Unknown model")) {
                    // Ask the service what this key may use, and switch to a good chat model.
                    String other = pickModel(provider(), listModels());
                    if (other != null && !other.equals(useModel) && !closed) {
                        model = other;
                        try {
                            onModelChange.accept(other);
                        } catch (RuntimeException ignored) {
                            // remembering it is a bonus
                        }
                        return true;
                    }
                    error = new GrokError("Unknown model", useModel + " isn't available");
                }
                fail(error);
                return false;
            }
            read();
            return false;
        }

        private void fail(GrokError e) {
            if (!closed) queue.add(e);
        }

        private void read() {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    if (line.strip().equals("data: [DONE]")) break;
                    String text = contentOf(line);
                    if (text != null) queue.add(text);
                }
                queue.add(END);
            } catch (IOException e) {
                if (!closed) queue.add(new GrokError("No internet", "Connection dropped"));
            }
        }

        @Override
        public boolean hasNext() {
            if (closed) throw new Cancelled();
            if (next != null) return true;
            if (done) return false;
            Object item;
            try {
                long left = Math.min(firstWord.toNanos(), deadline - System.nanoTime());
                item = left > 0 ? queue.poll(left, TimeUnit.NANOSECONDS) : queue.poll();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                close();
                throw new Cancelled();
            }
            if (item == CANCEL || closed) throw new Cancelled();
            if (item == null) {
                boolean overTotal = System.nanoTime() >= deadline;
                close();
                throw overTotal
                    ? new GrokError("Too slow", "No full reply within " + total.toSeconds() + "s")
                    : new GrokError("Timed out", "The AI went quiet");
            }
            if (item == END) {
                done = true;
                return false;
            }
            if (item instanceof GrokError e) throw e;
            if (System.nanoTime() > deadline) {
                close();
                throw new GrokError("Too slow", "No full reply within " + total.toSeconds() + "s");
            }
            next = (String) item;
            return true;
        }

        @Override
        public String next() {
            if (!hasNext()) throw new NoSuchElementException();
            String s = next;
            next = null;
            return s;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            queue.add(CANCEL);
            InputStream b = body;
            if (b != null) closeQuietly(b);
            else worker.interrupt(); // still waiting for Grok to answer
        }
    }

    private static void closeQuietly(InputStream in) {
        try {
            in.close();
        } catch (IOException ignored) {
            // stopping anyway
        }
    }
}
