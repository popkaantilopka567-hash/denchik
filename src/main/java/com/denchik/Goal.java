package com.denchik;

/** Собственные цели Дэнчика. Прогресс считается по тому, что у него есть на самом деле. */
public enum Goal {
    WOOD("запастись деревом", "нарубить брёвен", 8),
    COAL("накопать угля", "найти открытую угольную руду", 6),
    IRON("раздобыть железо", "найти открытую железную руду", 3),
    SWORD("обзавестись нормальным мечом", "добыть железо и дерево или найти меч в сундуке", 1),
    PICKAXE("сделать железную кирку", "добыть железо, уголь и дерево", 1),
    LOOT("порыться в сундуках", "проверить сундуки и бочки поблизости", 3),
    EXPLORE("осмотреть окрестности", "несколько раз сходить на разведку", 5),
    FOOD("запастись едой", "поискать еду в сундуках", 3);

    public final String title;
    public final String plan;
    public final int need;

    Goal(String title, String plan, int need) {
        this.title = title;
        this.plan = plan;
        this.need = need;
    }

    public static Goal parse(String name) {
        for (Goal goal : values()) {
            if (goal.name().equals(name)) return goal;
        }
        return null;
    }
}
