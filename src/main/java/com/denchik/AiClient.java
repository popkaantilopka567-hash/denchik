package com.denchik;

import java.io.IOException;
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
    private static final String DEFAULT_PROMPT = """
            Ты Дэнчик, NPC в Minecraft, напарник игрока. Характер: угрюмый, дерзкий, недружелюбный, \
            несерьёзный, но смешной. Иногда помогаешь, но с недовольством.
            Используй игровой слэнг к месту: «лоу хп» (мало здоровья), «ез кв» (когда ты победил игрока), \
            «сосо» (насмешка после смерти игрока), «был бы тал крушителя, я бы тебя победил» \
            (когда игрок победил тебя).
            Отвечай по-русски, одной или двумя короткими фразами, не длиннее 150 символов. \
            Без эмодзи, разметки, кавычек вокруг ответа и своего имени в начале. \
            Без мата, оскорблений по национальности, полу или религии и без тем 18+.
            Из чата ты не можешь выполнять действия: если просят что-то сделать, скажи открыть \
            меню просьб (ПКМ по тебе пустой рукой).""";

    private static final int HISTORY_LIMIT = 10;
    private static final int MAX_PER_MINUTE = 20;
    private static final int MAX_LENGTH = 220;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final Deque<JsonObject> history = new ArrayDeque<>();
    private final Deque<Long> recent = new ArrayDeque<>();
    private final Path file;

    private String apiKey = "";
    private String url = DEFAULT_URL;
    private String model = DEFAULT_MODEL;
    private String prompt = DEFAULT_PROMPT;
    private long lastRequest;

    public AiClient(Path file) {
        this.file = file;
    }

    /** Читает настройки; если файла нет, создаёт его. Возвращает текст ошибки или null. */
    public synchronized String load() {
        try {
            if (!Files.exists(file)) {
                JsonObject json = new JsonObject();
                json.addProperty("api_key", "");
                json.addProperty("url", DEFAULT_URL);
                json.addProperty("model", DEFAULT_MODEL);
                json.addProperty("prompt", DEFAULT_PROMPT);
                Files.createDirectories(file.toAbsolutePath().getParent());
                Files.writeString(file, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(json));
            }
            String text = Files.readString(file, StandardCharsets.UTF_8).replace("﻿", "");
            JsonObject json = JsonParser.parseString(text).getAsJsonObject();
            apiKey = read(json, "api_key", "");
            url = read(json, "url", DEFAULT_URL);
            model = read(json, "model", DEFAULT_MODEL);
            prompt = read(json, "prompt", DEFAULT_PROMPT);
            history.clear();
            return null;
        } catch (IOException | RuntimeException e) {
            apiKey = "";
            return "не читается " + file.getFileName() + ": " + e.getMessage();
        }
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
     * @param minGap сколько миллисекунд должно пройти с прошлого запроса
     */
    public synchronized CompletableFuture<String> ask(String content, long minGap) {
        if (apiKey.isEmpty()) return null;
        long now = System.currentTimeMillis();
        while (!recent.isEmpty() && now - recent.peekFirst() > 60_000) recent.removeFirst();
        if (recent.size() >= MAX_PER_MINUTE || now - lastRequest < minGap) return null;

        JsonObject user = message("user", content);
        JsonArray messages = new JsonArray();
        messages.add(message("system", prompt));
        history.forEach(messages::add);
        messages.add(user);

        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.add("messages", messages);
        body.addProperty("max_completion_tokens", 600);
        body.addProperty("temperature", 0.9);
        if (model.contains("gpt-oss")) body.addProperty("reasoning_effort", "low");

        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(new IOException("неверный url или api_key в настройках"));
        }
        lastRequest = now;
        recent.addLast(now);

        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .thenApply(response -> {
                    if (response.statusCode() != 200) {
                        throw new IllegalStateException(explain(response.statusCode()));
                    }
                    String answer = clean(JsonParser.parseString(response.body()).getAsJsonObject()
                            .getAsJsonArray("choices").get(0).getAsJsonObject()
                            .getAsJsonObject("message").get("content").getAsString());
                    if (answer.isEmpty()) throw new IllegalStateException("пустой ответ");
                    remember(user, message("assistant", answer));
                    return answer;
                });
    }

    private synchronized void remember(JsonObject user, JsonObject answer) {
        history.addLast(user);
        history.addLast(answer);
        while (history.size() > HISTORY_LIMIT) history.removeFirst();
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
