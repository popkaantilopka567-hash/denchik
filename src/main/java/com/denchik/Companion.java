package com.denchik;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.storage.LevelResource;

/** Следит, чтобы в мире был один Дэнчик и появлялся рядом с игроком. */
public final class Companion {
    private Companion() {}

    private static MinecraftServer loadedFor;
    private static UUID current;

    private static Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("denchik.txt");
    }

    public static UUID current(MinecraftServer server) {
        if (loadedFor != server) {
            loadedFor = server;
            current = null;
            try {
                if (Files.exists(file(server))) {
                    String text = Files.readString(file(server)).trim();
                    if (!text.isEmpty()) current = UUID.fromString(text);
                }
            } catch (IOException | IllegalArgumentException ignored) {
                current = null;
            }
        }
        return current;
    }

    public static void remember(MinecraftServer server, UUID id) {
        loadedFor = server;
        current = id;
        try {
            Files.writeString(file(server), id == null ? "" : id.toString());
        } catch (IOException ignored) {
            // не удалось записать: после перезахода появится новый Дэнчик
        }
    }

    private static DenchikEntity find(MinecraftServer server) {
        UUID id = current(server);
        if (id == null) return null;
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(id);
            if (entity instanceof DenchikEntity denchik && denchik.isAlive()) return denchik;
        }
        return null;
    }

    /** Переносит Дэнчика к игроку, а если его нет, создаёт нового. */
    public static void bring(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        MinecraftServer server = level.getServer();
        DenchikEntity old = find(server);
        double x = player.getX() + 1.0;
        double y = player.getY();
        double z = player.getZ() + 1.0;
        if (!level.isEmptyBlock(player.blockPosition().offset(1, 0, 1))
                || !level.isEmptyBlock(player.blockPosition().offset(1, 1, 1))) {
            x = player.getX();
            z = player.getZ();
        }

        if (old != null && old.level() == level) {
            old.reset();
            old.teleportTo(x, y, z);
            old.say(Phrases.SPAWN);
            return;
        }

        DenchikEntity denchik = DenchikMod.DENCHIK.create(level, EntitySpawnReason.COMMAND);
        if (denchik == null) return;
        denchik.snapTo(x, y, z, 0.0f, 0.0f);
        if (old != null) {
            denchik.takeOver(old);
            old.discard();
        }
        remember(server, denchik.getUUID());
        level.addFreshEntity(denchik);
        denchik.say(Phrases.SPAWN);
    }
}
