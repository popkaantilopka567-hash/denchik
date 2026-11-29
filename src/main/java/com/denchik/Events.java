package com.denchik;

import java.util.Map;
import java.util.Set;

/** Описания событий для нейросети. Реплики из Phrases остаются запасными. */
public final class Events {
    private Events() {}

    private static final Map<String[], String> TEXT = Map.ofEntries(
            Map.entry(Phrases.LEVEL_UP, "Ты получил новый уровень."),
            Map.entry(Phrases.CRAFT, "Ты сам скрафтил вещь, похвастайся: "),
            Map.entry(Phrases.MATERIAL, "Игрок подарил тебе ресурсы: "),
            Map.entry(Phrases.SPAWN, "Ты только что появился рядом с игроком."),
            Map.entry(Phrases.DEATH, "Ты погибаешь."),
            Map.entry(Phrases.KILLED_BY_PLAYER, "Игрок победил и убил тебя."),
            Map.entry(Phrases.EZ, "Ты победил и убил игрока."),
            Map.entry(Phrases.SOSO, "Игрок только что умер, насмехайся."),
            Map.entry(Phrases.LOW_HP, "У тебя мало здоровья."),
            Map.entry(Phrases.SCARED, "Ты испугался монстра и убегаешь."),
            Map.entry(Phrases.CREEPER, "Рядом крипер, ты убегаешь."),
            Map.entry(Phrases.ATTACK, "Ты нападаешь на монстра."),
            Map.entry(Phrases.WIN, "Ты победил монстра."),
            Map.entry(Phrases.HURT, "Ты получил урон."),
            Map.entry(Phrases.ATE, "Ты поел."),
            Map.entry(Phrases.HUNGRY, "Ты голоден, а еды нет."),
            Map.entry(Phrases.WARNING, "Игрок ударил тебя в первый раз, пригрози ему."),
            Map.entry(Phrases.ANGRY, "Ты разозлился на игрока и бросаешься на него."),
            Map.entry(Phrases.RANDOM_ATTACK, "Ты вдруг решил без причины напасть на игрока."),
            Map.entry(Phrases.CALM, "Ты успокоился и перестал драться."),
            Map.entry(Phrases.FORGIVE, "Игрок угостил тебя едой, и ты его простил."),
            Map.entry(Phrases.MINE_START, "Ты идёшь добывать блок."),
            Map.entry(Phrases.MINE_DONE, "Ты добыл блок."),
            Map.entry(Phrases.CHEST_GO, "Ты идёшь заглянуть в сундук."),
            Map.entry(Phrases.CHEST_TAKE, "Ты взял из сундука вещи, назови их: "),
            Map.entry(Phrases.CHEST_EMPTY, "В сундуке нет ничего нужного."),
            Map.entry(Phrases.GOT_WEAPON, "У тебя теперь есть оружие."),
            Map.entry(Phrases.GIFT, "Игрок подарил тебе оружие."),
            Map.entry(Phrases.FOLLOW, "Игрок попросил идти за ним, ты согласился."),
            Map.entry(Phrases.STAY, "Игрок отпустил тебя заниматься своими делами."),
            Map.entry(Phrases.IDLE, "Тебе скучно, скажи что-нибудь."),
            Map.entry(Phrases.NIGHT, "Наступила ночь."),
            Map.entry(Phrases.OK, "Игрок попросил о помощи, ты нехотя согласился."),
            Map.entry(Phrases.LAZY, "Игрок попросил о помощи, откажись и скажи попросить ещё раз."),
            Map.entry(Phrases.REFUSE_ANGRY, "Ты злой и отказываешь игроку в просьбе."),
            Map.entry(Phrases.SHOW_BLOCK, "Игрок просит сломать блок: потребуй кликнуть по нужному блоку правой кнопкой мыши."),
            Map.entry(Phrases.CANT_BREAK, "Этот блок нельзя или ты не хочешь ломать."),
            Map.entry(Phrases.CANT_REACH, "Ты не достаёшь до блока."),
            Map.entry(Phrases.NOTHING_TO_MINE, "Рядом нечего добывать."),
            Map.entry(Phrases.GIVE, "Ты отдаёшь игроку свои вещи."),
            Map.entry(Phrases.NOTHING_TO_GIVE, "Игрок просит вещи, а у тебя ничего нет."),
            Map.entry(Phrases.AWAY, "Игрок попросил тебя отойти."),
            Map.entry(Phrases.GUARD, "Ты согласился защищать игрока."));

    /** Мелочи, которые можно пропустить, если запросы идут слишком часто. */
    private static final Set<String[]> MINOR = Set.of(Phrases.IDLE, Phrases.HURT, Phrases.MINE_START,
            Phrases.MINE_DONE, Phrases.CHEST_GO, Phrases.CHEST_EMPTY, Phrases.NIGHT, Phrases.ATE);

    public static String describe(String[] lines) {
        return TEXT.getOrDefault(lines, "Скажи что-нибудь.");
    }

    public static boolean isMinor(String[] lines) {
        return MINOR.contains(lines);
    }
}
