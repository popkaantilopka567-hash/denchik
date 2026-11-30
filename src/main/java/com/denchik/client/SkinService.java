package com.denchik.client;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import javax.imageio.ImageIO;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Скачивает скин лицензионного игрока по нику с серверов Mojang. Чистая Java. */
public final class SkinService {
    /** @param png готовая картинка 64x64, @param slim тонкие руки */
    public record Skin(byte[] png, boolean slim, String name) {}

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final String profiles;
    private final String sessions;
    private final String textures;

    public SkinService() {
        this("https://api.mojang.com/users/profiles/minecraft/",
                "https://sessionserver.mojang.com/session/minecraft/profile/",
                "https://textures.minecraft.net/");
    }

    SkinService(String profiles, String sessions, String textures) {
        this.profiles = profiles;
        this.sessions = sessions;
        this.textures = textures;
    }

    /** Долгая сетевая работа: вызывать не из потока игры. Текст ошибки пригоден для показа игроку. */
    public Skin fetch(String nick) throws IOException {
        if (!nick.matches("[A-Za-z0-9_]{1,16}")) {
            throw new IOException("ник пишется латиницей, цифрами и _, до 16 знаков");
        }
        try {
            JsonObject profile = json(profiles + nick, "игрок " + nick + " не найден");
            String id = profile.get("id").getAsString();
            if (!id.matches("[0-9a-fA-F]{32}")) throw new IOException("странный ответ сервера");
            JsonObject session = json(sessions + id, "у игрока " + nick + " нет профиля");

            JsonObject skin = null;
            for (JsonElement element : session.getAsJsonArray("properties")) {
                JsonObject property = element.getAsJsonObject();
                if (!property.get("name").getAsString().equals("textures")) continue;
                String decoded = new String(Base64.getDecoder().decode(property.get("value").getAsString()),
                        StandardCharsets.UTF_8);
                skin = JsonParser.parseString(decoded).getAsJsonObject()
                        .getAsJsonObject("textures").getAsJsonObject("SKIN");
            }
            if (skin == null) throw new IOException("у игрока " + nick + " стандартный скин");

            boolean slim = skin.has("metadata") && skin.getAsJsonObject("metadata").has("model")
                    && skin.getAsJsonObject("metadata").get("model").getAsString().equals("slim");
            String url = skin.get("url").getAsString()
                    .replace("http://textures.minecraft.net/", "https://textures.minecraft.net/");
            if (!url.startsWith(textures)) throw new IOException("скин лежит на постороннем сайте");
            byte[] picture = get(url).body();
            if (picture.length > 200_000) throw new IOException("слишком большой файл скина");
            return new Skin(normalize(picture), slim, profile.get("name").getAsString());
        } catch (IOException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IOException("не удалось разобрать ответ сервера");
        }
    }

    private JsonObject json(String url, String missing) throws IOException {
        HttpResponse<byte[]> response = get(url);
        if (response.statusCode() == 204 || response.statusCode() == 404) throw new IOException(missing);
        if (response.statusCode() == 429) throw new IOException("Mojang просит подождать минуту");
        if (response.statusCode() != 200) throw new IOException("ошибка Mojang " + response.statusCode());
        return JsonParser.parseString(new String(response.body(), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private HttpResponse<byte[]> get(String url) throws IOException {
        try {
            return http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("загрузка прервана");
        } catch (IOException e) {
            throw new IOException("нет связи с серверами Mojang");
        }
    }

    /** Приводит скин к 64x64: старый формат 64x32 дополняется левой рукой и ногой. */
    static byte[] normalize(byte[] source) throws IOException {
        BufferedImage read = ImageIO.read(new ByteArrayInputStream(source));
        if (read == null || read.getWidth() != 64 || read.getHeight() != 64 && read.getHeight() != 32) {
            throw new IOException("поддерживаются только скины 64x64 и 64x32");
        }
        BufferedImage skin = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < read.getHeight(); y++) {
            for (int x = 0; x < 64; x++) skin.setRGB(x, y, read.getRGB(x, y));
        }
        if (read.getHeight() == 32) {
            // нога: из (0,16) в левую ногу
            mirror(skin, 4, 16, 16, 32, 4, 4);
            mirror(skin, 8, 16, 16, 32, 4, 4);
            mirror(skin, 0, 20, 24, 32, 4, 12);
            mirror(skin, 4, 20, 16, 32, 4, 12);
            mirror(skin, 8, 20, 8, 32, 4, 12);
            mirror(skin, 12, 20, 16, 32, 4, 12);
            // рука
            mirror(skin, 44, 16, -8, 32, 4, 4);
            mirror(skin, 48, 16, -8, 32, 4, 4);
            mirror(skin, 40, 20, 0, 32, 4, 12);
            mirror(skin, 44, 20, -8, 32, 4, 12);
            mirror(skin, 48, 20, -16, 32, 4, 12);
            mirror(skin, 52, 20, -8, 32, 4, 12);
            // в старых скинах пустой слой шапки бывает залит сплошным цветом
            if (isSolid(skin, 32, 0, 64, 32)) {
                for (int y = 0; y < 16; y++) {
                    for (int x = 32; x < 64; x++) skin.setRGB(x, y, 0);
                }
            }
        }
        // основной слой не должен быть прозрачным
        opaque(skin, 0, 0, 32, 16);
        opaque(skin, 0, 16, 64, 32);
        opaque(skin, 16, 48, 48, 64);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(skin, "png", out);
        return out.toByteArray();
    }

    private static void mirror(BufferedImage image, int x, int y, int dx, int dy, int width, int height) {
        for (int row = 0; row < height; row++) {
            for (int column = 0; column < width; column++) {
                image.setRGB(x + dx + width - 1 - column, y + dy + row, image.getRGB(x + column, y + row));
            }
        }
    }

    private static boolean isSolid(BufferedImage image, int x1, int y1, int x2, int y2) {
        for (int y = y1; y < y2; y++) {
            for (int x = x1; x < x2; x++) {
                if (image.getRGB(x, y) >>> 24 < 128) return false;
            }
        }
        return true;
    }

    private static void opaque(BufferedImage image, int x1, int y1, int x2, int y2) {
        for (int y = y1; y < y2; y++) {
            for (int x = x1; x < x2; x++) image.setRGB(x, y, image.getRGB(x, y) | 0xFF000000);
        }
    }
}
