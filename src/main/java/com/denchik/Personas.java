package com.denchik;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * Персоны: свои персонажи вместо Дэнчика. Лежат в config/denchik-personas.json.
 * Пустой id означает самого Дэнчика. Чистая Java без классов Minecraft.
 */
public final class Personas {
    public static final String DEFAULT_NAME = "Дэнчик";
    private static final int NAME_LIMIT = 24;
    private static final int CHARACTER_LIMIT = 5000;

    public static final class Persona {
        public String id = "";
        public String name = "";
        /** Характер: по мысли на строку. */
        public List<String> character = new ArrayList<>();
        public String skinNick = "";
        public String voiceFile = "";

        public Persona copy() {
            Persona copy = new Persona();
            copy.id = id;
            copy.name = name;
            copy.character = new ArrayList<>(character);
            copy.skinNick = skinNick;
            copy.voiceFile = voiceFile;
            return copy;
        }
    }

    private static final class Data {
        String active = "";
        List<Persona> list = new ArrayList<>();
    }

    private final Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private Data data = new Data();
    private Path file;
    private volatile int revision;

    /** Читает файл. Возвращает текст ошибки или null. */
    public synchronized String load(Path path) {
        file = path;
        data = new Data();
        revision++;
        try {
            if (Files.exists(path)) {
                String text = Files.readString(path, StandardCharsets.UTF_8).replace("﻿", "");
                Data read = gson.fromJson(text, Data.class);
                if (read != null) data = repair(read.list, read.active);
            }
            return null;
        } catch (IOException | RuntimeException e) {
            try {
                Files.copy(path, path.resolveSibling(path.getFileName() + ".bad"),
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                // копию сделать не вышло, сообщим только об ошибке чтения
            }
            return "не читается " + path.getFileName() + ": " + e.getMessage();
        }
    }

    /** Заменяет список персон и выбранную. Возвращает текст ошибки или null. */
    public synchronized String save(List<Persona> list, String active) {
        data = repair(list, active);
        revision++;
        if (file == null) return null;
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, gson.toJson(data), StandardCharsets.UTF_8);
            return null;
        } catch (IOException e) {
            return "персоны не сохранены: " + e.getMessage();
        }
    }

    /** Отбрасывает персон без имени, чинит пустые поля и плохие id (id попадает в имя файла памяти). */
    private static Data repair(List<Persona> list, String active) {
        Data result = new Data();
        Set<String> ids = new HashSet<>();
        if (list != null) {
            for (Persona source : list) {
                if (source == null || source.name == null || source.name.isBlank()) continue;
                Persona persona = new Persona();
                persona.name = cut(source.name.replace("§", "").replaceAll("\\s+", " ").trim(), NAME_LIMIT);
                if (persona.name.isEmpty()) continue;
                int length = 0;
                if (source.character != null) {
                    for (String line : source.character) {
                        if (line == null || line.isBlank() || length >= CHARACTER_LIMIT) continue;
                        String kept = cut(line.trim(), CHARACTER_LIMIT - length);
                        length += kept.length();
                        persona.character.add(kept);
                    }
                }
                persona.skinNick = source.skinNick == null ? "" : source.skinNick.trim();
                persona.voiceFile = source.voiceFile == null ? "" : source.voiceFile.trim();
                String id = source.id;
                if (id == null || !id.matches("[a-z0-9]{1,16}") || ids.contains(id)) {
                    id = newId();
                    if (source.id != null && source.id.equals(active)) active = id;
                }
                persona.id = id;
                ids.add(id);
                result.list.add(persona);
            }
        }
        result.active = active != null && ids.contains(active) ? active : "";
        return result;
    }

    private static String cut(String text, int limit) {
        return text.length() > limit ? text.substring(0, limit).trim() : text;
    }

    public static String newId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    /** Растёт при каждом изменении: по нему сервер замечает, что персону сменили. */
    public int revision() {
        return revision;
    }

    public synchronized List<Persona> list() {
        List<Persona> copies = new ArrayList<>();
        data.list.forEach(persona -> copies.add(persona.copy()));
        return copies;
    }

    public synchronized String activeId() {
        return data.active;
    }

    /** Выбранная персона или null, если выбран Дэнчик. */
    public synchronized Persona active() {
        for (Persona persona : data.list) {
            if (persona.id.equals(data.active)) return persona.copy();
        }
        return null;
    }

    public synchronized String name() {
        Persona persona = active();
        return persona == null ? DEFAULT_NAME : persona.name;
    }

    /** Описание персонажа для нейросети; null означает стандартный промпт Дэнчика. */
    public synchronized String systemPrompt() {
        Persona persona = active();
        if (persona == null) return null;
        String character = persona.character.isEmpty()
                ? "Характер не описан: придумай его по имени и держись одного образа."
                : String.join("\n", persona.character);
        return "Ты — " + persona.name + ", самостоятельный персонаж в мире Minecraft, а не помощник и не чат-бот. "
                + "Тебя зовут только так.\n\n# ТВОЙ ПЕРСОНАЖ\n" + character + "\n\n# КАК ГОВОРИТЬ\n"
                + "Говори по-русски, если в описании персонажа не сказано иначе. Обычно 1-3 предложения. "
                + "Всегда оставайся в образе, не говори, что ты ИИ, и не придумывай событий, которых не было.";
    }
}
