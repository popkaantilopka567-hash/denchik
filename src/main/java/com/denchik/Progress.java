package com.denchik;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/** Развитие Дэнчика: опыт, кирка и отношение к игроку. Хранится в мире и не пропадает после смерти. */
public final class Progress {
    private Progress() {}

    public static final int MAX_LEVEL = 10;

    private static MinecraftServer loadedFor;
    private static int xp;
    private static int pickaxe;
    private static int friendship;

    private static Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("denchik-progress.txt");
    }

    private static void load(MinecraftServer server) {
        if (loadedFor == server) return;
        loadedFor = server;
        xp = 0;
        pickaxe = 0;
        friendship = 0;
        try {
            if (Files.exists(file(server))) {
                String[] parts = Files.readString(file(server)).trim().split(" ");
                xp = Integer.parseInt(parts[0]);
                pickaxe = Integer.parseInt(parts[1]);
                if (parts.length > 2) friendship = Integer.parseInt(parts[2]);
            }
        } catch (IOException | RuntimeException e) {
            DenchikMod.LOGGER.warn("Не прочитан прогресс Дэнчика: {}", e.toString());
        }
    }

    private static void save(MinecraftServer server) {
        try {
            Files.writeString(file(server), xp + " " + pickaxe + " " + friendship);
        } catch (IOException e) {
            DenchikMod.LOGGER.warn("Не сохранён прогресс Дэнчика: {}", e.toString());
        }
    }

    /** Уровни: 2-й за 10 опыта, 3-й за 40, 4-й за 90 и так далее. */
    public static int level(MinecraftServer server) {
        load(server);
        return Math.min(MAX_LEVEL, 1 + (int) Math.sqrt(xp / 10.0));
    }

    public static int xpForNext(MinecraftServer server) {
        int level = level(server);
        return level >= MAX_LEVEL ? 0 : level * level * 10 - xp;
    }

    public static void addXp(MinecraftServer server, int amount) {
        load(server);
        xp += amount;
        save(server);
    }

    /** 0 нет кирки, 1 дерево, 2 камень, 3 железо, 4 алмаз. */
    public static int pickaxe(MinecraftServer server) {
        load(server);
        return pickaxe;
    }

    public static void setPickaxe(MinecraftServer server, int tier) {
        load(server);
        pickaxe = tier;
        save(server);
    }

    /** Отношение к игроку: от -30 (враг) до 60 (друг). */
    public static int friendship(MinecraftServer server) {
        load(server);
        return friendship;
    }

    public static void addFriendship(MinecraftServer server, int amount) {
        load(server);
        friendship = Math.max(-30, Math.min(60, friendship + amount));
        save(server);
    }
}
