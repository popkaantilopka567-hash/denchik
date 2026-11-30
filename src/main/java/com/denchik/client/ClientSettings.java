package com.denchik.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/** Настройки внешнего вида и звука: config/denchik-client.json. Чистая Java. */
public final class ClientSettings {
    /** Ник игрока, чей скин носит Дэнчик. Пусто: родной скин. */
    public String skinNick = "";
    /** Файл голоса в папке config/denchik. Пусто: родной голос. */
    public String voiceFile = "";
    /** Громкость голоса, 0..100. */
    public int volume = 35;
    /** Размер субтитров в процентах, 50..200. */
    public int subtitleSize = 100;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** Читает настройки; при любой ошибке возвращает стандартные. */
    public static ClientSettings load(Path file) {
        ClientSettings settings = null;
        try {
            if (Files.exists(file)) {
                settings = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), ClientSettings.class);
            }
        } catch (IOException | RuntimeException ignored) {
            settings = null;
        }
        if (settings == null) settings = new ClientSettings();
        settings.fix();
        return settings;
    }

    public void save(Path file) throws IOException {
        fix();
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.writeString(file, GSON.toJson(this), StandardCharsets.UTF_8);
    }

    private void fix() {
        skinNick = skinNick == null ? "" : skinNick.trim();
        voiceFile = voiceFile == null ? "" : voiceFile.trim();
        volume = Math.max(0, Math.min(100, volume));
        subtitleSize = Math.max(50, Math.min(200, subtitleSize));
    }
}
