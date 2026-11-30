package com.denchik;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * Память Дэнчика: отдельная запись на каждого игрока (по UUID) и его собственное состояние.
 * Лежит в папке мира, чистая Java без классов Minecraft.
 */
public final class Memory {
    private static final int HISTORY_LIMIT = 12;
    private static final int HISTORY_CHARS = 1600;
    private static final int FACTS_LIMIT = 10;
    private static final int SAID_LIMIT = 16;
    /** Ключ для разговоров, когда игроков рядом нет. */
    public static final String WORLD = "world";

    public static final class Line {
        public String role;
        public String content;

        Line(String role, String content) {
            this.role = role;
            this.content = content;
        }
    }

    public static final class Person {
        public String name = "";
        public int friendship;
        public int gifts;
        public int hits;
        public List<String> facts = new ArrayList<>();
        public List<Line> history = new ArrayList<>();
        public List<String> said = new ArrayList<>();
        public Set<String> biomes = new HashSet<>();
    }

    /** Состояние самого Дэнчика. */
    public static final class Self {
        public Mood mood = Mood.CALM;
        public long moodUntil;
        public String goal = "";
        public String nextGoal = "";
        public int goalCount;
        public int goalsDone;
    }

    private static final class Data {
        Map<String, Person> players = new LinkedHashMap<>();
        Self self = new Self();
    }

    private final Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private Data data = new Data();
    private Path file;
    private boolean dirty;
    /** Отношение из старой версии мода: достаётся первому знакомому игроку. */
    private int inherited;

    /** Открывает память мира. Возвращает текст ошибки или null. */
    public synchronized String open(Path path, int oldFriendship) {
        file = path;
        data = new Data();
        dirty = false;
        inherited = oldFriendship;
        try {
            if (Files.exists(path)) {
                Data read = gson.fromJson(Files.readString(path, StandardCharsets.UTF_8), Data.class);
                if (read != null) data = repair(read);
                inherited = 0;
            }
            return null;
        } catch (IOException | RuntimeException e) {
            // испорченный файл откладываем, чтобы не затереть
            try {
                Files.move(path, path.resolveSibling(path.getFileName() + ".bad"),
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                file = null;
            }
            return e.toString();
        }
    }

    private static Data repair(Data read) {
        if (read.players == null) read.players = new LinkedHashMap<>();
        if (read.self == null) read.self = new Self();
        if (read.self.mood == null) read.self.mood = Mood.CALM;
        if (read.self.goal == null) read.self.goal = "";
        if (read.self.nextGoal == null) read.self.nextGoal = "";
        read.players.values().removeIf(person -> person == null);
        for (Person person : read.players.values()) {
            if (person.name == null) person.name = "";
            if (person.facts == null) person.facts = new ArrayList<>();
            if (person.history == null) person.history = new ArrayList<>();
            if (person.said == null) person.said = new ArrayList<>();
            if (person.biomes == null) person.biomes = new HashSet<>();
            person.history.removeIf(line -> line == null || line.role == null || line.content == null);
        }
        return read;
    }

    public synchronized void save() {
        if (file == null || !dirty) return;
        try {
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, gson.toJson(data), StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            dirty = false;
        } catch (IOException e) {
            // попробуем в следующий раз
        }
    }

    public synchronized void close() {
        save();
        file = null;
        data = new Data();
    }

    private Person person(String who) {
        return data.players.computeIfAbsent(who, key -> {
            Person person = new Person();
            if (!WORLD.equals(key)) {
                person.friendship = inherited;
                inherited = 0;
            }
            dirty = true;
            return person;
        });
    }

    // ---------- Отношения ----------

    public synchronized void meet(String who, String name) {
        Person person = person(who);
        if (!name.equals(person.name)) {
            person.name = name;
            dirty = true;
        }
    }

    /** Отношение: от -30 (враг) до 60 (друг). */
    public synchronized int friendship(String who) {
        return person(who).friendship;
    }

    public synchronized void addFriendship(String who, int amount) {
        Person person = person(who);
        person.friendship = Math.max(-30, Math.min(60, person.friendship + amount));
        dirty = true;
    }

    public synchronized void countGift(String who) {
        person(who).gifts++;
        dirty = true;
    }

    public synchronized void countHit(String who) {
        person(who).hits++;
        dirty = true;
    }

    public static String attitude(int friendship) {
        if (friendship < -10) return "враждебное";
        if (friendship < 10) return "настороженное, вы мало знакомы";
        if (friendship < 30) return "нормальное";
        return "дружеское";
    }

    public synchronized void addFact(String who, String fact) {
        String text = fact.trim();
        if (text.isEmpty()) return;
        if (text.length() > 100) text = text.substring(0, 100);
        Person person = person(who);
        for (String known : person.facts) {
            if (similar(known, text)) return;
        }
        person.facts.add(text);
        while (person.facts.size() > FACTS_LIMIT) person.facts.remove(0);
        dirty = true;
    }

    /** Кратко об игроке для нейросети. */
    public synchronized String describe(String who) {
        Person person = person(who);
        StringBuilder text = new StringBuilder("(Память об игроке");
        if (!person.name.isEmpty()) text.append(' ').append(person.name);
        text.append(": отношение ").append(attitude(person.friendship));
        if (person.gifts > 0) text.append("; дарил тебе вещи, раз: ").append(person.gifts);
        if (person.hits > 0) text.append("; бил тебя, раз: ").append(person.hits);
        if (!person.facts.isEmpty()) text.append("; ты запомнил: ").append(String.join(" | ", person.facts));
        return text.append(".)").toString();
    }

    /** Возвращает true, если игрок попал в этот биом впервые (и это не самый первый его биом). */
    public synchronized boolean visit(String who, String biome) {
        Person person = person(who);
        boolean first = person.biomes.isEmpty();
        if (!person.biomes.add(biome)) return false;
        dirty = true;
        return !first;
    }

    // ---------- Разговор и повторы ----------

    public synchronized List<Line> history(String who) {
        return new ArrayList<>(person(who).history);
    }

    public synchronized void addExchange(String who, String content, String answer) {
        Person person = person(who);
        person.history.add(new Line("user", content));
        person.history.add(new Line("assistant", answer));
        while (person.history.size() > HISTORY_LIMIT
                || person.history.size() > 2 && length(person.history) > HISTORY_CHARS) {
            person.history.remove(0);
            person.history.remove(0);
        }
        addSaid(who, answer);
    }

    private static int length(List<Line> lines) {
        return lines.stream().mapToInt(line -> line.content.length()).sum();
    }

    public synchronized void addSaid(String who, String text) {
        if (text.isEmpty()) return;
        List<String> said = person(who).said;
        said.add(text);
        while (said.size() > SAID_LIMIT) said.remove(0);
        dirty = true;
    }

    public synchronized boolean isRepeat(String who, String text) {
        for (String old : person(who).said) {
            if (similar(old, text)) return true;
        }
        return false;
    }

    /** Случайная готовая реплика из тех, что давно не звучали. */
    public synchronized String fresh(String who, String[] lines, String tail) {
        List<String> said = person(who).said;
        List<String> unused = new ArrayList<>();
        for (String line : lines) {
            if (!said.contains(line + tail)) unused.add(line);
        }
        String line;
        if (!unused.isEmpty()) {
            line = unused.get(ThreadLocalRandom.current().nextInt(unused.size()));
        } else {
            // все уже звучали: берём ту, что была раньше всех
            line = lines[0];
            for (String other : lines) {
                if (said.lastIndexOf(other + tail) < said.lastIndexOf(line + tail)) line = other;
            }
        }
        return line + tail;
    }

    private static Set<String> words(String text) {
        Set<String> words = new HashSet<>();
        for (String word : text.toLowerCase(Locale.ROOT).replace('ё', 'е').split("[^\\p{L}\\p{N}]+")) {
            if (!word.isEmpty()) words.add(word);
        }
        return words;
    }

    /** Одинаковые или почти одинаковые фразы. Короткие сравниваются только целиком. */
    static boolean similar(String a, String b) {
        Set<String> first = words(a);
        Set<String> second = words(b);
        if (first.equals(second)) return true;
        if (first.size() < 4 || second.size() < 4) return false;
        Set<String> common = new HashSet<>(first);
        common.retainAll(second);
        return common.size() >= 0.7 * (first.size() + second.size() - common.size());
    }

    // ---------- Сам Дэнчик ----------

    public synchronized Mood mood() {
        if (data.self.mood != Mood.CALM && System.currentTimeMillis() > data.self.moodUntil) {
            data.self.mood = Mood.CALM;
            dirty = true;
        }
        return data.self.mood;
    }

    public synchronized void feel(Mood mood, int seconds) {
        data.self.mood = mood;
        data.self.moodUntil = System.currentTimeMillis() + seconds * 1000L;
        dirty = true;
    }

    /** Изменяемое состояние; после правок нужно вызвать changed(). */
    public synchronized Self self() {
        return data.self;
    }

    public synchronized void changed() {
        dirty = true;
    }
}
