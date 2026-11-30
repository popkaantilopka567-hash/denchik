package com.denchik.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.denchik.DenchikMod;
import com.denchik.Personas;
import net.fabricmc.loader.api.FabricLoader;

/** Действующие настройки клиента и их применение. */
public final class Settings {
    private Settings() {}

    private static ClientSettings current = new ClientSettings();

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("denchik-client.json");
    }

    /** Папка для своих файлов: config/denchik. */
    public static Path folder() {
        return FabricLoader.getInstance().getConfigDir().resolve("denchik");
    }

    public static ClientSettings get() {
        return current;
    }

    public static void load() {
        current = ClientSettings.load(file());
        try {
            Files.createDirectories(folder());
        } catch (IOException e) {
            DenchikMod.LOGGER.warn("Не создана папка {}: {}", folder(), e.toString());
        }
    }

    /** Применить скин и голос. Свои у персоны важнее общих. Вызывать, когда игра уже запущена. */
    public static void apply() {
        Personas.Persona persona = DenchikMod.PERSONAS.active();
        CustomVoice.load(persona == null || persona.voiceFile.isEmpty() ? current.voiceFile : persona.voiceFile);
        Skins.use(persona == null || persona.skinNick.isEmpty() ? current.skinNick : persona.skinNick);
    }

    public static void saveAndApply() {
        try {
            current.save(file());
        } catch (IOException e) {
            DenchikMod.LOGGER.warn("Настройки не сохранены: {}", e.toString());
        }
        apply();
    }
}
