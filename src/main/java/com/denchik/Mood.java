package com.denchik;

import java.util.Locale;

/** Настроение Дэнчика. Влияет на ответы нейросети и на движения. */
public enum Mood {
    CALM("спокоен"),
    PLEASED("доволен"),
    GRATEFUL("благодарен"),
    INTERESTED("заинтересован"),
    BORED("скучает"),
    ANNOYED("раздражён"),
    ANGRY("злой"),
    SCARED("напуган"),
    TIRED("устал");

    public final String title;

    Mood(String title) {
        this.title = title;
    }

    /** Разбирает название из ответа нейросети. Возвращает null, если не понял. */
    public static Mood parse(String text) {
        String value = text.trim().toLowerCase(Locale.ROOT).replace('ё', 'е');
        if (value.length() < 3) return null;
        for (Mood mood : values()) {
            String title = mood.title.replace('ё', 'е');
            if (value.equals(mood.name().toLowerCase(Locale.ROOT))
                    || value.startsWith(title.substring(0, Math.min(4, title.length())))) {
                return mood;
            }
        }
        return null;
    }
}
