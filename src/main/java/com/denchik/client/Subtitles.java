package com.denchik.client;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import com.denchik.DenchikMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Субтитры с эффектом печатной машинки. */
public final class Subtitles {
    private Subtitles() {}

    /** Букв за тик (20 тиков в секунде). */
    private static final float SPEED = 1.3f;
    private static final int MAX_WIDTH = 300;
    /** Размер окна при настройке 100% относительно обычного интерфейса. */
    private static final float BASE_SCALE = 0.75f;
    /** Длительность появления и исчезновения, мс. */
    private static final long ANIMATION = 250;

    private record Message(String name, String text) {}

    private static final Deque<Message> queue = new ArrayDeque<>();
    private static String name = "";
    private static String text;
    private static float typed;
    private static int hold;
    private static TypingSound sound;
    private static long shownAt;
    private static long closingAt;

    /** Служебное сообщение самого клиента, от имени выбранной персоны. */
    public static void add(String line) {
        add(DenchikMod.PERSONAS.name(), line);
    }

    public static void add(String speaker, String line) {
        if (queue.size() >= 3) queue.removeFirst();
        queue.addLast(new Message(speaker, line));
    }

    public static void tick(Minecraft client) {
        if (client.level == null) {
            stopSound(client);
            queue.clear();
            text = null;
            return;
        }
        if (client.isPaused()) return;

        if (text == null) {
            Message next = queue.pollFirst();
            if (next == null) return;
            name = next.name();
            text = next.text();
            typed = 0;
            hold = 0;
            shownAt = System.currentTimeMillis();
            closingAt = 0;
            return;
        }

        // сначала окно появляется, потом начинается печать
        if (System.currentTimeMillis() - shownAt < ANIMATION) return;
        if (closingAt != 0) {
            if (System.currentTimeMillis() - closingAt >= ANIMATION) text = null;
            return;
        }
        if (typed == 0 && Settings.get().volume > 0) {
            sound = new TypingSound();
            client.getSoundManager().play(sound);
        }

        if (typed < text.length()) {
            // длинные ответы печатаются быстрее
            typed = Math.min(text.length(), typed + Math.max(SPEED, text.length() / 120.0f));
            if (typed >= text.length()) stopSound(client); // текст дописан: звук кончается
            return;
        }

        // держим готовый текст на экране
        hold++;
        int need = queue.isEmpty() ? 50 + text.length() / 2 : 25;
        if (hold >= need) closingAt = System.currentTimeMillis();
    }

    private static void stopSound(Minecraft client) {
        if (sound != null) {
            client.getSoundManager().stop(sound);
            sound = null;
        }
    }

    public static void draw(GuiGraphicsExtractor graphics) {
        if (text == null) return;
        Minecraft client = Minecraft.getInstance();
        Font font = client.font;
        int screenWidth = client.getWindow().getGuiScaledWidth();
        int screenHeight = client.getWindow().getGuiScaledHeight();
        float scale = BASE_SCALE * Settings.get().subtitleSize / 100.0f;
        int maxWidth = Math.min(MAX_WIDTH, (int) ((screenWidth - 40) / scale));

        // строки считаем по полному тексту, чтобы слова не прыгали во время печати
        List<String> lines = wrap(font, text, maxWidth);
        int widest = font.width(name);
        for (String line : lines) widest = Math.max(widest, font.width(line));

        int boxWidth = widest + 12;
        int boxHeight = 19 + lines.size() * 10;

        // 0 окно скрыто, 1 полностью видно
        long now = System.currentTimeMillis();
        float shown = closingAt != 0
                ? 1.0f - (now - closingAt) / (float) ANIMATION
                : (now - shownAt) / (float) ANIMATION;
        shown = Math.max(0.0f, Math.min(1.0f, shown));
        float eased = 1.0f - (1.0f - shown) * (1.0f - shown) * (1.0f - shown);
        // выезжает снизу и проявляется, при исчезновении наоборот
        float bottom = screenHeight - 62 + (1.0f - eased) * 14;
        // совсем прозрачный текст игра рисует непрозрачным, поэтому такой кадр пропускаем
        if (eased < 0.05f) return;

        // дальше координаты считаются от середины нижнего края окна
        graphics.pose().pushMatrix();
        graphics.pose().translate(screenWidth / 2.0f, bottom);
        graphics.pose().scale(scale, scale);
        int x = -boxWidth / 2;
        int y = -boxHeight;

        graphics.fill(x, y, x + boxWidth, y + boxHeight, fade(0xB0101010, eased));
        graphics.text(font, name, x + 6, y + 5, fade(0xFFFFD54A, eased), true);

        int left = (int) typed;
        int lineY = y + 16;
        for (String line : lines) {
            if (left <= 0) break;
            graphics.text(font, line.substring(0, Math.min(left, line.length())), x + 6, lineY, fade(0xFFFFFFFF, eased), true);
            left -= line.length() + 1;
            lineY += 10;
        }
        graphics.pose().popMatrix();
    }

    private static int fade(int color, float amount) {
        int alpha = Math.round((color >>> 24) * amount);
        return alpha << 24 | color & 0xFFFFFF;
    }

    private static List<String> wrap(Font font, String source, int maxWidth) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : source.split(" ")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (!line.isEmpty() && font.width(candidate) > maxWidth) {
                lines.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(candidate);
            }
        }
        if (!line.isEmpty()) lines.add(line.toString());
        return lines;
    }
}
