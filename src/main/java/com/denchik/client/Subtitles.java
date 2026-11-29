package com.denchik.client;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Субтитры с эффектом печатной машинки. */
public final class Subtitles {
    private Subtitles() {}

    /** Букв за тик (20 тиков в секунде). */
    private static final float SPEED = 1.3f;
    private static final int MAX_WIDTH = 260;

    private static final Deque<String> queue = new ArrayDeque<>();
    private static String text;
    private static float typed;
    private static int hold;
    private static TypingSound sound;

    public static void add(String line) {
        if (queue.size() >= 3) queue.removeFirst();
        queue.addLast(line);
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
            text = queue.pollFirst();
            if (text == null) return;
            typed = 0;
            hold = 0;
            sound = new TypingSound();
            client.getSoundManager().play(sound);
        }

        if (typed < text.length()) {
            typed = Math.min(text.length(), typed + SPEED);
            if (typed >= text.length()) stopSound(client); // текст дописан: звук кончается
            return;
        }

        // держим готовый текст на экране
        hold++;
        int need = queue.isEmpty() ? 50 + text.length() / 2 : 25;
        if (hold >= need) text = null;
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
        int maxWidth = Math.min(MAX_WIDTH, screenWidth - 40);

        // строки считаем по полному тексту, чтобы слова не прыгали во время печати
        List<String> lines = wrap(font, text, maxWidth);
        int widest = font.width("Дэнчик");
        for (String line : lines) widest = Math.max(widest, font.width(line));

        int boxWidth = widest + 16;
        int boxHeight = 22 + lines.size() * 10;
        int x = (screenWidth - boxWidth) / 2;
        int y = screenHeight - 68 - boxHeight;

        graphics.fill(x, y, x + boxWidth, y + boxHeight, 0xB0101010);
        graphics.text(font, "Дэнчик", x + 8, y + 6, 0xFFFFD54A, true);

        int left = (int) typed;
        int lineY = y + 18;
        for (String line : lines) {
            if (left <= 0) break;
            graphics.text(font, line.substring(0, Math.min(left, line.length())), x + 8, lineY, 0xFFFFFFFF, true);
            left -= line.length() + 1;
            lineY += 10;
        }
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
