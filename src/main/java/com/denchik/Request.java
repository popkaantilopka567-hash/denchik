package com.denchik;

import java.util.Locale;

/** Пункты меню просьб. */
public enum Request {
    BREAK("Сломай блок"),
    MINE("Добудь ресы"),
    DROP("Скинь вещи"),
    AWAY("Отойди"),
    GUARD("Защити меня"),
    FOLLOW("За мной"),
    STAY("Отбой"),
    INFO("Инвентарь"),
    HELLO("Привет"),
    HIGHFIVE("Дай пять"),
    FOOD("Дай поесть"),
    RATE("Оцени шмот"),
    ADVICE("Дай совет"),
    ROCK("Камень"),
    SCISSORS("Ножницы"),
    PAPER("Бумага");

    public final String label;

    Request(String label) {
        this.label = label;
    }

    public String command() {
        return name().toLowerCase(Locale.ROOT);
    }
}
