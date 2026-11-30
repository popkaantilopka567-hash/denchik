package com.denchik;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Разобранный ответ нейросети: реплика и скрытые метки вроде [действие:follow].
 *
 * @param text     то, что увидит игрок (может быть пустым, если Дэнчик только действует)
 * @param actions  коды действий, не больше двух
 * @param mood     новое настроение или null
 * @param relation изменение отношения: -2..2
 * @param fact     что запомнить об игроке, или пустая строка
 */
public record Reply(String text, List<String> actions, Mood mood, int relation, String fact) {
    private static final int MAX_LENGTH = 400;
    private static final Pattern TAG = Pattern.compile(
            "\\[\\s*(действие|эмоция|отношение|запомнить)\\s*[:=]\\s*([^\\[\\]]*)\\]",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** Оборванная метка в конце и метки, придуманные моделью. */
    private static final Pattern JUNK = Pattern.compile(
            "\\[\\s*(действие|эмоция|отношение|запомнить|action|emotion)[^\\]]*(\\]|$)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    public static Reply parse(String raw) {
        List<String> actions = new ArrayList<>();
        Mood mood = null;
        int relation = 0;
        String fact = "";

        Matcher matcher = TAG.matcher(raw);
        while (matcher.find()) {
            String name = matcher.group(1).toLowerCase(Locale.ROOT);
            String value = matcher.group(2).trim();
            switch (name) {
                case "действие" -> {
                    for (String action : value.toLowerCase(Locale.ROOT).split("[,;]")) {
                        if (!action.isBlank() && actions.size() < 2) actions.add(action.trim());
                    }
                }
                case "эмоция" -> mood = Mood.parse(value);
                case "отношение" -> {
                    try {
                        relation = Math.max(-2, Math.min(2, Integer.parseInt(value.replace("+", "").trim())));
                    } catch (NumberFormatException ignored) {
                        relation = 0;
                    }
                }
                default -> fact = value;
            }
        }
        return new Reply(clean(JUNK.matcher(TAG.matcher(raw).replaceAll(" ")).replaceAll(" ")),
                List.copyOf(actions), mood, relation, fact);
    }

    private static String clean(String text) {
        String result = text.replaceAll("[\\r\\n\\t ]+", " ").replace("§", "").replace("*", "").trim();
        if (result.length() > 1 && (result.startsWith("\"") && result.endsWith("\"")
                || result.startsWith("«") && result.endsWith("»"))) {
            result = result.substring(1, result.length() - 1).trim();
        }
        if (result.length() > MAX_LENGTH) result = result.substring(0, MAX_LENGTH - 1).trim() + "…";
        return result;
    }
}
