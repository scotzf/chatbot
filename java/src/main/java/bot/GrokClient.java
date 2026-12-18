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
        XAI("Grok", XAI_BASE_URL, "grok-4"),
        GROQ("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile");

        private final String label;
        private final String baseUrl;
        private final String defaultModel;

        Provider(String label, String baseUrl, String defaultModel) {
            this.label = label;
            this.baseUrl = baseUrl;
            this.defaultModel = defaultModel;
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
    private final String model;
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
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.add("messages", msgs);
        body.addProperty("stream", true);

        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
            .timeout(firstWord) // until Grok starts answering
            .header("Authorization", "Bearer " + apiKey)
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
            .build();

        return new Stream(request, deadline);
    }

    /** Turn a failed response into a message, using the error text when it says more than the code. */
    static GrokError errorFor(int status, String body) {
        String text = body == null ? "" : body.toLowerCase(java.util.Locale.ROOT);
        if (text.contains("credit")) return new GrokError("No credit", "Add credit to your account");
        if (status == 401 || status == 403 || text.contains("api key")) {
            return new GrokError("Bad API key", "Type /key to change it");
        }
        if (status == 404 || text.contains("model") && (text.contains("not exist") || text.contains("not found"))) {
            return new GrokError("Unknown model", "Check GROK_MODEL in .env");
        }
        if (status == 429) return new GrokError("Rate limited", "Wait a moment and try again");
        return new GrokError("Grok error", "Something went wrong on Grok's side (" + status + ")");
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
        private final HttpRequest request;
        private final long deadline;
        private final Thread worker;
        private volatile InputStream body;
        private volatile boolean closed;
        private String next;
        private boolean done;

        Stream(HttpRequest request, long deadline) {
            this.request = request;
            this.deadline = deadline;
            // The request runs here too, so the chat can show a spinner and Ctrl+C works while waiting.
            worker = new Thread(this::run, "grok-stream");
            worker.setDaemon(true);
            worker.start();
        }

        private void run() {
            HttpResponse<InputStream> response;
            try {
                response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            } catch (HttpConnectTimeoutException | ConnectException e) {
                fail(new GrokError("No internet", "Couldn't reach Grok"));
                return;
            } catch (HttpTimeoutException e) {
                fail(new GrokError("Timed out", "Grok took too long to answer"));
                return;
            } catch (IOException e) {
                fail(new GrokError("No internet", "Couldn't reach Grok"));
                return;
            } catch (InterruptedException e) {
                return; // stopped with close()
            }
            body = response.body();
            if (closed) {
                closeQuietly(body);
                return;
            }
            if (response.statusCode() != 200) {
                String text = "";
                try (InputStream b = body) {
                    text = new String(b.readNBytes(4096), StandardCharsets.UTF_8);
                } catch (IOException ignored) {
                    // the status code alone will do
                }
                fail(errorFor(response.statusCode(), text));
                return;
            }
            read();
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
                if (!closed) queue.add(new GrokError("No internet", "Connection to Grok dropped"));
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
                    : new GrokError("Timed out", "Grok went quiet");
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
