package com.denchik;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Связь с нейросетью по API-ключу (формат OpenAI, по умолчанию Groq).
 * Запросы идут в фоне, игра их не ждёт.
 */
public final class AiClient {
    private static final String DEFAULT_URL = "https://api.groq.com/openai/v1/chat/completions";
    private static final String DEFAULT_MODEL = "openai/gpt-oss-120b";
    /** Технические правила, добавляются к любому характеру. */
    private static final String RULES = """
            Технические правила:
            - Отвечай по-русски. Обычно одна-две фразы; если разговор требует, можно подробнее, но не длиннее 350 символов: ответ виден в субтитрах.
            - Без эмодзи, разметки, кавычек вокруг ответа и своего имени в начале.
            - «[Событие]» означает то, что прямо сейчас произошло: отреагируй на это. «[Чат]» означает слова игрока: ответь по смыслу. «[Инициатива]» означает, что ты сам начинаешь разговор.
            - В круглых скобках дана настоящая обстановка. Опирайся на неё и не зачитывай без нужды.
            - Ещё слэнг: «лоу хп» (мало здоровья), «сосо» (насмешка после смерти игрока), «был бы тал крушителя, я бы тебя победил» (когда игрок победил тебя).
            - Разговором ты не выполняешь действия. Если просят что-то сделать, скажи ткнуть по тебе правой кнопкой с пустой рукой: там меню просьб.
            - Без мата, оскорблений по национальности, полу или религии и без тем 18+.""";

    /** Начало промпта версии 1.2: такой заменяется на новый. */
    private static final String OLD_PROMPT_START = "Ты Дэнчик, NPC в Minecraft, напарник";

    private static final int HISTORY_LIMIT = 16;
    /** Ограничение истории по буквам, чтобы уложиться в лимиты сервиса. */
    private static final int HISTORY_CHARS = 2200;
    private static final int MAX_PER_MINUTE = 20;
    private static final int MAX_LENGTH = 400;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final Deque<JsonObject> history = new ArrayDeque<>();
    private final Deque<Long> recent = new ArrayDeque<>();
    private final Path file;

    private String apiKey = "";
    private String url = DEFAULT_URL;
    private String model = DEFAULT_MODEL;
    private String prompt = "";
    /** Запасной короткий промпт, если полный не проходит по лимиту. */
    private String shortPrompt = "";
    private long lastRequest;

    public AiClient(Path file) {
        this.file = file;
    }

    /** Читает настройки; если файла нет, создаёт его. Возвращает текст ошибки или null. */
    public synchronized String load() {
        try {
            if (!Files.exists(file)) write(defaults());
            JsonObject json = parse();
            if (read(json, "prompt", "").startsWith(OLD_PROMPT_START)) {
                json.addProperty("prompt", "");
                write(json);
            }
            apiKey = read(json, "api_key", "");
            url = read(json, "url", DEFAULT_URL);
            model = read(json, "model", DEFAULT_MODEL);
            String own = read(json, "prompt", "");
            if (own.isEmpty()) {
                String character = resource("denchik_prompt.txt");
                prompt = character + "\n\n" + resource("denchik_mind.txt") + "\n\n" + RULES;
                shortPrompt = character + "\n\n" + RULES;
            } else {
                prompt = own + "\n\n" + RULES;
                shortPrompt = prompt;
            }
            return null;
        } catch (IOException | RuntimeException e) {
            apiKey = "";
            return "не читается " + file.getFileName() + ": " + e.getMessage();
        }
    }

    /** Сохраняет настройки из меню. Свой промпт в файле не трогает. */
    public synchronized String save(String newKey, String newUrl, String newModel) {
        try {
            JsonObject json;
            try {
                json = Files.exists(file) ? parse() : defaults();
            } catch (RuntimeException broken) {
                json = defaults();
            }
            json.addProperty("api_key", newKey.trim());
            json.addProperty("url", newUrl.trim().isEmpty() ? DEFAULT_URL : newUrl.trim());
            json.addProperty("model", newModel.trim().isEmpty() ? DEFAULT_MODEL : newModel.trim());
            write(json);
            return load();
        } catch (IOException e) {
            return "не удалось сохранить настройки: " + e.getMessage();
        }
    }

    private static JsonObject defaults() {
        JsonObject json = new JsonObject();
        json.addProperty("api_key", "");
        json.addProperty("url", DEFAULT_URL);
        json.addProperty("model", DEFAULT_MODEL);
        json.addProperty("prompt", "");
        return json;
    }

    private JsonObject parse() throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8).replace("\uFEFF", "");
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private void write(JsonObject json) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.writeString(file, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(json));
    }

    private static String resource(String name) throws IOException {
        try (InputStream stream = AiClient.class.getResourceAsStream("/" + name)) {
            if (stream == null) throw new IOException("в моде нет " + name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).trim();
        }
    }

    /** Забыть разговор (при смене мира). */
    public synchronized void forget() {
        history.clear();
    }

    public synchronized String apiKey() {
        return apiKey;
    }

    public synchronized String url() {
        return url;
    }

    public static String defaultUrl() {
        return DEFAULT_URL;
    }

    public static String defaultModel() {
        return DEFAULT_MODEL;
    }

    private static String read(JsonObject json, String name, String fallback) {
        if (!json.has(name) || json.get(name).isJsonNull()) return fallback;
        String value = json.get(name).getAsString().trim();
        return value.isEmpty() ? fallback : value;
    }

    public synchronized boolean enabled() {
        return !apiKey.isEmpty();
    }

    public synchronized String model() {
        return model;
    }

    /**
     * Спрашивает нейросеть. Возвращает null, если ключа нет или запросы идут слишком часто.
     *
     * @param content то, что запоминается в истории разговора
     * @param context обстановка на этот момент, в историю не попадает
     * @param minGap  сколько миллисекунд должно пройти с прошлого запроса
     */
    public synchronized CompletableFuture<String> ask(String content, String context, long minGap) {
        if (apiKey.isEmpty()) return null;
        long now = System.currentTimeMillis();
        while (!recent.isEmpty() && now - recent.peekFirst() > 60_000) recent.removeFirst();
        if (recent.size() >= MAX_PER_MINUTE || now - lastRequest < minGap) return null;

        boolean talk = content.startsWith("[Чат]");
        String full = context.isEmpty() ? content : content + " " + context;
        HttpRequest request;
        HttpRequest smaller;
        try {
            request = request(prompt, true, full, talk);
            smaller = request(shortPrompt, false, full, talk);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(new IOException("неверный url или api_key в настройках"));
        }
        lastRequest = now;
        recent.addLast(now);

        return send(request)
                // 413: запрос не влез в лимит, повторяем без истории и с коротким промптом
                .thenCompose(response -> response.statusCode() == 413
                        ? send(smaller) : CompletableFuture.completedFuture(response))
                .thenApply(response -> {
                    if (response.statusCode() != 200) {
                        throw new IllegalStateException(explain(response.statusCode()));
                    }
                    String answer = clean(JsonParser.parseString(response.body()).getAsJsonObject()
                            .getAsJsonArray("choices").get(0).getAsJsonObject()
                            .getAsJsonObject("message").get("content").getAsString());
                    if (answer.isEmpty()) throw new IllegalStateException("пустой ответ");
                    remember(message("user", content), message("assistant", answer));
                    return answer;
                });
    }

    private HttpRequest request(String system, boolean withHistory, String content, boolean talk) {
        JsonArray messages = new JsonArray();
        messages.add(message("system", system));
        if (withHistory) history.forEach(messages::add);
        messages.add(message("user", content));

        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.add("messages", messages);
        body.addProperty("max_completion_tokens", talk ? 900 : 600);
        body.addProperty("temperature", 0.8);
        if (model.contains("gpt-oss")) body.addProperty("reasoning_effort", talk ? "medium" : "low");

        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(25))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
    }

    private CompletableFuture<HttpResponse<String>> send(HttpRequest request) {
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private synchronized void remember(JsonObject user, JsonObject answer) {
        history.addLast(user);
        history.addLast(answer);
        while (history.size() > HISTORY_LIMIT || history.size() > 2 && historyLength() > HISTORY_CHARS) {
            history.removeFirst();
            history.removeFirst();
        }
    }

    private int historyLength() {
        return history.stream().mapToInt(entry -> entry.get("content").getAsString().length()).sum();
    }

    private static JsonObject message(String role, String content) {
        JsonObject json = new JsonObject();
        json.addProperty("role", role);
        json.addProperty("content", content);
        return json;
    }

    private static String explain(int status) {
        return switch (status) {
            case 401, 403 -> "ошибка " + status + ": проверь api_key";
            case 404 -> "ошибка 404: проверь url и model";
            case 413 -> "ошибка 413: запрос слишком большой для лимита сервиса";
            case 429 -> "ошибка 429: лимит запросов, подожди";
            default -> "ошибка " + status;
        };
    }

    static String clean(String text) {
        String result = text.replaceAll("[\\r\\n\\t ]+", " ").replace("§", "").replace("*", "").trim();
        if (result.length() > 1 && (result.startsWith("\"") && result.endsWith("\"")
                || result.startsWith("«") && result.endsWith("»"))) {
            result = result.substring(1, result.length() - 1).trim();
        }
        if (result.length() > MAX_LENGTH) result = result.substring(0, MAX_LENGTH - 1).trim() + "…";
        return result;
    }
}
