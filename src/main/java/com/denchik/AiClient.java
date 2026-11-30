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
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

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
    /** Только технические правила: характер целиком задаётся в denchik_prompt.txt. */
    private static final String RULES = """
            ТЕХНИЧЕСКИЕ ПРАВИЛА ИГРЫ:
            - Ответ виден в субтитрах: без эмодзи, разметки, кавычек вокруг ответа и своего имени в начале, не длиннее 350 символов.
            - «[Событие]» означает то, что прямо сейчас произошло: отреагируй. «[Чат]» означает слова игрока. «[Инициатива]» означает, что ты можешь сам начать разговор.
            - В круглых скобках дана актуальная информация о мире. Это факты. Используй только то, что относится к разговору, и не перечисляй всё подряд.
            - Не повторяй свои прошлые реплики и шутки.
            - После реплики можно добавить скрытые метки в квадратных скобках, игрок их не видит:
              [действие:код] если ты сам решил что-то сделать. Коды: follow (идти за игроком), guard (охранять), stay (заняться своими делами), away (отойти), come (подойти), wood (рубить дерево), ore (копать руду), chest (проверить сундук), explore (пройтись на разведку), drop (отдать свои вещи), food (угостить едой), wave (махнуть рукой), jump (подпрыгнуть), crouch (присесть пару раз), look (посмотреть на игрока), attack (напасть на игрока, крайне редко и только во вражде).
              [эмоция:название] спокоен, доволен, благодарен, заинтересован, скучает, раздражён, злой, напуган, устал.
              [отношение:+1] или [отношение:-1] если разговор изменил твоё отношение к игроку.
              [запомнить:краткий факт] только важное об игроке: имя, обещание, поступок, планы.
            - Действие произойдёт только с такой меткой. Если отказываешься, метку не ставь. Не обещай того, чего нет в списке кодов.
            - Без мата, оскорблений по национальности, полу или религии и без тем 18+.""";

    /** Начало промпта версии 1.2: такой заменяется на новый. */
    private static final String OLD_PROMPT_START = "Ты Дэнчик, NPC в Minecraft, напарник";

    private static final int MAX_PER_MINUTE = 20;
    private static final int QUEUE_LIMIT = 6;

    /** Чем выше в списке, тем раньше очередь; wait задаёт, сколько запрос ещё актуален. */
    public enum Priority {
        CHAT(60_000), EVENT(20_000), AMBIENT(8_000);

        final long wait;

        Priority(long wait) {
            this.wait = wait;
        }
    }

    /** Запрос отменён: повтор, переполнение очереди или устарел. Надо просто промолчать. */
    public static final class Skipped extends RuntimeException {
        /** true: фразу не нужно заменять даже готовой репликой. */
        final boolean silent;

        Skipped(String reason, boolean silent) {
            super(reason);
            this.silent = silent;
        }
    }

    public static boolean isSilent(Throwable error) {
        return error instanceof Skipped skipped && skipped.silent;
    }

    private static final class Job {
        final String who;
        String content;
        String context;
        final Priority priority;
        long created;
        boolean retriedLimit;
        final CompletableFuture<Reply> result = new CompletableFuture<>();

        Job(String who, String content, String context, Priority priority, long created) {
            this.who = who;
            this.content = content;
            this.context = context;
            this.priority = priority;
            this.created = created;
        }
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final List<Job> queue = new ArrayList<>();
    private final Deque<Long> recent = new ArrayDeque<>();
    /** Недавно принятые запросы: ключ и время, чтобы не спрашивать одно и то же дважды. */
    private final Map<String, Long> seen = new HashMap<>();
    private final Memory memory;
    private final Path file;

    private String apiKey = "";
    private String url = DEFAULT_URL;
    private String model = DEFAULT_MODEL;
    private String prompt = "";
    /** Описание своей персоны; null означает промпт Дэнчика. */
    private String persona;
    private boolean busy;
    private boolean scheduled;
    private long blockedUntil;
    private long lastSent;
    private int generation;
    /** Пауза между запросами, мс. */
    long spacing = 2000;

    public AiClient(Path file, Memory memory) {
        this.file = file;
        this.memory = memory;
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
            String character = persona != null ? persona : own.isEmpty() ? resource("denchik_prompt.txt") : own;
            prompt = character + "\n\n" + RULES;
            return null;
        } catch (IOException | RuntimeException e) {
            apiKey = "";
            return "не читается " + file.getFileName() + ": " + e.getMessage();
        }
    }

    /** Сменить характер: текст персоны или null для Дэнчика. */
    public synchronized String setPersona(String text) {
        persona = text;
        return load();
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

    /** Отменить всё, что ждёт в очереди (при смене мира). */
    public void forget() {
        List<Job> dropped;
        synchronized (this) {
            generation++;
            dropped = new ArrayList<>(queue);
            queue.clear();
            seen.clear();
            busy = false;
            blockedUntil = 0;
        }
        dropped.forEach(job -> job.result.completeExceptionally(new Skipped("мир сменился", true)));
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
     * Ставит запрос в очередь. Запросы уходят по одному, чат раньше событий.
     * Возвращает null, если ключа нет. Отменённый запрос завершается ошибкой Skipped.
     *
     * @param who     UUID игрока: у каждого своя история разговора
     * @param content то, что запоминается в истории
     * @param context обстановка на этот момент, в историю не попадает
     */
    public CompletableFuture<Reply> ask(String who, String content, String context, Priority priority) {
        List<Job> dropped = new ArrayList<>();
        Job job;
        synchronized (this) {
            if (apiKey.isEmpty()) return null;
            long now = System.currentTimeMillis();
            long window = priority == Priority.CHAT ? 3_000 : priority == Priority.EVENT ? 10_000 : 30_000;
            seen.values().removeIf(time -> now - time > 30_000);
            String key = who + '|' + content;
            Long last = seen.get(key);
            if (last != null && now - last < window) {
                return CompletableFuture.failedFuture(new Skipped("повтор", true));
            }
            // сервис просил подождать: событиям нет смысла стоять в очереди
            if (priority != Priority.CHAT && blockedUntil - now > 5_000) {
                return CompletableFuture.failedFuture(new Skipped("лимит", false));
            }
            seen.put(key, now);

            job = new Job(who, content, context, priority, now);
            if (priority == Priority.CHAT) {
                // пока ждали очередь, игрок дописал ещё: отвечаем на всё разом
                for (Job waiting : List.copyOf(queue)) {
                    if (waiting.priority == Priority.CHAT && waiting.who.equals(who)
                            && waiting.content.length() + job.content.length() < 600) {
                        job.content = waiting.content + "\n" + job.content;
                        queue.remove(waiting);
                        dropped.add(waiting);
                    }
                }
            }
            queue.add(job);
            while (queue.size() > QUEUE_LIMIT) {
                Job worst = queue.get(0);
                for (Job other : queue) {
                    if (other.priority.compareTo(worst.priority) > 0) worst = other;
                }
                queue.remove(worst);
                dropped.add(worst);
            }
        }
        dropped.forEach(old -> old.result.completeExceptionally(new Skipped("очередь", false)));
        pump();
        return job.result;
    }

    /** Отправляет следующий запрос, если сейчас можно. */
    private void pump() {
        List<Job> expired = new ArrayList<>();
        Job job = null;
        int turn;
        synchronized (this) {
            turn = generation;
            long now = System.currentTimeMillis();
            for (Job waiting : List.copyOf(queue)) {
                if (now - waiting.created > waiting.priority.wait) {
                    queue.remove(waiting);
                    expired.add(waiting);
                }
            }
            if (!busy && !queue.isEmpty()) {
                while (!recent.isEmpty() && now - recent.peekFirst() > 60_000) recent.removeFirst();
                long start = Math.max(blockedUntil, lastSent + spacing);
                if (recent.size() >= MAX_PER_MINUTE) start = Math.max(start, recent.peekFirst() + 60_001);
                if (start > now) {
                    if (!scheduled) {
                        scheduled = true;
                        CompletableFuture.delayedExecutor(Math.min(start - now, 2_000), TimeUnit.MILLISECONDS)
                                .execute(() -> {
                                    synchronized (this) {
                                        scheduled = false;
                                    }
                                    pump();
                                });
                    }
                } else {
                    for (Job waiting : queue) {
                        if (job == null || waiting.priority.compareTo(job.priority) < 0) job = waiting;
                    }
                    queue.remove(job);
                    busy = true;
                    lastSent = now;
                    recent.addLast(now);
                }
            }
        }
        expired.forEach(old -> old.result.completeExceptionally(new Skipped("устарел", false)));
        if (job != null) start(job, turn);
    }

    private void start(Job job, int turn) {
        CompletableFuture<Reply> answer;
        try {
            answer = exchange(job, "").thenCompose(reply -> {
                if (reply.text().isEmpty() || !memory.isRepeat(job.who, reply.text())) {
                    return CompletableFuture.completedFuture(reply);
                }
                // нейросеть повторилась: один раз просим сказать иначе
                return exchange(job, "Ты это уже говорил: «" + reply.text() + "». Ответь совсем по-другому.")
                        .thenApply(second -> {
                            if (job.priority != Priority.CHAT && memory.isRepeat(job.who, second.text())) {
                                throw new Skipped("повторяется", false);
                            }
                            return second;
                        });
            });
        } catch (RuntimeException e) {
            answer = CompletableFuture.failedFuture(e);
        }
        answer.whenComplete((reply, error) -> {
            Throwable cause = error != null && error.getCause() != null ? error.getCause() : error;
            boolean stale;
            boolean again = false;
            synchronized (this) {
                stale = turn != generation;
                if (!stale) {
                    busy = false;
                    if (cause instanceof Limited limited) {
                        blockedUntil = System.currentTimeMillis() + limited.millis;
                        if (job.priority == Priority.CHAT && !job.retriedLimit && limited.millis <= 30_000) {
                            job.retriedLimit = true;
                            job.created = System.currentTimeMillis();
                            queue.add(0, job);
                            again = true;
                        }
                    }
                }
            }
            if (stale) {
                job.result.completeExceptionally(new Skipped("мир сменился", true));
                return;
            }
            if (!again) {
                if (cause == null) {
                    memory.addExchange(job.who, job.content,
                            reply.text().isEmpty() ? "(молча делаешь)" : reply.text());
                    job.result.complete(reply);
                } else {
                    job.result.completeExceptionally(cause);
                }
            }
            pump();
        });
    }

    private static final class Limited extends IllegalStateException {
        final long millis;

        Limited(String message, long millis) {
            super(message);
            this.millis = millis;
        }
    }

    private CompletableFuture<Reply> exchange(Job job, String extra) {
        String full = job.context.isEmpty() ? job.content : job.content + " " + job.context;
        if (!extra.isEmpty()) full = full + " " + extra;
        boolean talk = job.priority == Priority.CHAT;
        HttpRequest request;
        HttpRequest smaller;
        synchronized (this) {
            try {
                request = request(prompt, memory.history(job.who), full, talk);
                smaller = request(prompt, List.of(), full, talk);
            } catch (IllegalArgumentException e) {
                return CompletableFuture.failedFuture(new IOException("неверный url или api_key в настройках"));
            }
        }
        return send(request)
                // 413: запрос не влез в лимит, повторяем без истории
                .thenCompose(response -> response.statusCode() == 413
                        ? send(smaller) : CompletableFuture.completedFuture(response))
                .thenApply(response -> {
                    if (response.statusCode() == 429) {
                        throw new Limited(explain(429), retryAfter(response));
                    }
                    if (response.statusCode() != 200) {
                        throw new IllegalStateException(explain(response.statusCode()));
                    }
                    Reply reply = Reply.parse(JsonParser.parseString(response.body()).getAsJsonObject()
                            .getAsJsonArray("choices").get(0).getAsJsonObject()
                            .getAsJsonObject("message").get("content").getAsString());
                    if (reply.text().isEmpty() && reply.actions().isEmpty()) {
                        throw new IllegalStateException("пустой ответ");
                    }
                    return reply;
                });
    }

    private static long retryAfter(HttpResponse<?> response) {
        try {
            double seconds = Double.parseDouble(response.headers().firstValue("retry-after").orElse("15"));
            return (long) (Math.max(1, Math.min(60, seconds)) * 1000);
        } catch (NumberFormatException e) {
            return 15_000;
        }
    }

    private HttpRequest request(String system, List<Memory.Line> history, String content, boolean talk) {
        JsonArray messages = new JsonArray();
        messages.add(message("system", system));
        history.forEach(line -> messages.add(message(line.role, line.content)));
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
}
