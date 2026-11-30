package com.denchik.client;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

import com.denchik.DenchikMod;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/** Какой скин сейчас носит Дэнчик. Скачанный скин сохраняется и работает без интернета. */
public final class Skins {
    private Skins() {}

    private static final Identifier DEFAULT = DenchikMod.id("textures/entity/denchik.png");
    private static final Identifier CUSTOM = DenchikMod.id("skin/custom");
    private static final SkinService SERVICE = new SkinService();

    private static boolean custom;
    private static boolean slim = true;
    private static String status = "родной скин";
    /** Номер последнего запроса: ответы на старые игнорируются. */
    private static int request;

    public static Identifier texture() {
        return custom ? CUSTOM : DEFAULT;
    }

    public static boolean slim() {
        return !custom || slim;
    }

    public static String status() {
        return status;
    }

    /** Надеть скин игрока с этим ником; пустой ник возвращает родной. Вызывать из потока игры. */
    public static void use(String nick) {
        int number = ++request;
        if (nick.isEmpty()) {
            custom = false;
            status = "родной скин";
            return;
        }
        boolean cached = loadCache(nick);
        status = cached ? "скин " + nick : "загружаю скин " + nick + "...";
        CompletableFuture.supplyAsync(() -> {
            try {
                return SERVICE.fetch(nick);
            } catch (IOException e) {
                throw new IllegalStateException(e.getMessage());
            }
        }).whenComplete((skin, error) -> Minecraft.getInstance().execute(() -> {
            if (number != request) return;
            if (error == null) {
                try {
                    apply(skin.png(), skin.slim());
                    saveCache(nick, skin);
                    status = "скин " + skin.name();
                    if (!cached) Subtitles.add("Надел скин " + skin.name() + ". Ну как?");
                } catch (IOException | RuntimeException e) {
                    fail("не получилось показать скин: " + e.getMessage());
                }
            } else if (!cached) {
                custom = false;
                Throwable cause = error.getCause() == null ? error : error.getCause();
                fail(cause.getMessage());
            }
        }));
    }

    private static void fail(String reason) {
        status = reason;
        DenchikMod.LOGGER.warn("Скин: {}", reason);
        Subtitles.add("Скин не надел: " + reason + ".");
    }

    private static void apply(byte[] png, boolean thin) throws IOException {
        NativeImage image = NativeImage.read(new ByteArrayInputStream(png));
        // старая текстура с тем же именем закрывается игрой
        Minecraft.getInstance().getTextureManager()
                .register(CUSTOM, new DynamicTexture(() -> "denchik skin", image));
        slim = thin;
        custom = true;
    }

    private static Path cache(String nick, boolean thin) {
        return Settings.folder().resolve("skin-" + nick.toLowerCase(java.util.Locale.ROOT)
                + (thin ? "-slim" : "-wide") + ".png");
    }

    private static boolean loadCache(String nick) {
        if (!nick.matches("[A-Za-z0-9_]{1,16}")) return false;
        for (boolean thin : new boolean[] {true, false}) {
            try {
                if (Files.exists(cache(nick, thin))) {
                    apply(SkinService.normalize(Files.readAllBytes(cache(nick, thin))), thin);
                    return true;
                }
            } catch (IOException | RuntimeException e) {
                DenchikMod.LOGGER.warn("Сохранённый скин не прочитан: {}", e.toString());
            }
        }
        custom = false;
        return false;
    }

    private static void saveCache(String nick, SkinService.Skin skin) throws IOException {
        Files.createDirectories(Settings.folder());
        Files.deleteIfExists(cache(nick, !skin.slim()));
        Files.write(cache(nick, skin.slim()), skin.png());
    }
}
