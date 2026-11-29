package com.denchik;

import java.util.Locale;

/** Пункты меню просьб. */
public enum Request {
    BREAK("Сломай блок"),
    MINE("Добудь ресурсы"),
    DROP("Скинь вещи"),
    AWAY("Отойди"),
    GUARD("Защити меня"),
    FOLLOW("За мной"),
    STAY("Отбой"),
    INFO("Что у тебя есть?");

    public final String label;

    Request(String label) {
        this.label = label;
    }

    public String command() {
        return name().toLowerCase(Locale.ROOT);
    }
}
