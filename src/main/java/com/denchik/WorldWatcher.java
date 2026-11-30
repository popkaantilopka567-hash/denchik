package com.denchik;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/** Следит за тем, что происходит с игроком, и сообщает об этом Дэнчику. */
public final class WorldWatcher {
    private WorldWatcher() {}

    private record Entry(long time, String text) {}

    private static final class Watched {
        boolean started;
        boolean lava;
        boolean fire;
        boolean drowning;
        boolean lowHp;
        boolean sleeping;
        boolean storm;
        boolean rain;
        boolean dark;
        boolean hungry;
        float health;
        String dimension = "";
        long talkAt;
        long lastReaction;
        final Set<String> treasures = new HashSet<>();
        final Map<String[], Long> cooldowns = new HashMap<>();
        final Deque<Entry> journal = new ArrayDeque<>();
    }

    private static final Map<UUID, Watched> PLAYERS = new HashMap<>();

    private static final Map<String, String> TREASURES = Map.of(
            "diamond", "алмазы",
            "ancient_debris", "древние обломки",
            "netherite_ingot", "незеритовый слиток",
            "totem_of_undying", "тотем бессмертия",
            "elytra", "элитры",
            "dragon_egg", "яйцо дракона",
            "enchanted_golden_apple", "зачарованное золотое яблоко");

    public static void reset() {
        PLAYERS.clear();
    }

    private static Watched watched(ServerPlayer player) {
        return PLAYERS.computeIfAbsent(player.getUUID(), id -> new Watched());
    }

    /** Последние события игрока для нейросети. */
    public static String journal(ServerPlayer player) {
        long now = System.currentTimeMillis();
        List<String> parts = new ArrayList<>();
        for (Entry entry : watched(player).journal) {
            long minutes = (now - entry.time()) / 60_000;
            parts.add(entry.text() + (minutes == 0 ? " (только что)" : " (" + minutes + " мин назад)"));
        }
        return parts.isEmpty() ? "" : "(Недавние события: " + String.join("; ", parts) + ".)";
    }

    private static void note(Watched state, String text) {
        state.journal.addLast(new Entry(System.currentTimeMillis(), text));
        while (state.journal.size() > 5) state.journal.removeFirst();
    }

    /**
     * Записывает событие и, если не слишком часто, даёт Дэнчику отреагировать.
     *
     * @param urgent срочные события не ждут паузы после прошлой реакции
     */
    private static void report(ServerPlayer player, String[] lines, String text, long cooldownSeconds, boolean urgent) {
        Watched state = watched(player);
        note(state, text);
        long now = System.currentTimeMillis();
        if (state.cooldowns.getOrDefault(lines, 0L) > now) return;
        if (!urgent && now - state.lastReaction < 60_000) return;
        state.cooldowns.put(lines, now + cooldownSeconds * 1000);
        state.lastReaction = now;
        DenchikMod.tell(player, pick(player, lines), "[Событие] " + text + ".",
                urgent ? AiClient.Priority.EVENT : AiClient.Priority.AMBIENT, DenchikEntity.Scope.EVENT);
    }

    private static String pick(ServerPlayer player, String[] lines) {
        return DenchikMod.MEMORY.fresh(player.getStringUUID(), lines, "");
    }

    private static boolean hasDenchik(ServerPlayer player) {
        return Companion.current(((ServerLevel) player.level()).getServer()) != null;
    }

    /** Вызывается каждый тик сервера, проверка раз в секунду. */
    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 20 != 0) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isAlive() && hasDenchik(player)) check(player);
        }
    }

    private static void check(ServerPlayer player) {
        Watched state = watched(player);
        ServerLevel level = (ServerLevel) player.level();
        long now = System.currentTimeMillis();
        boolean first = !state.started;
        state.started = true;
        boolean survival = !player.hasInfiniteMaterials();

        boolean lava = survival && player.isInLava();
        if (lava && !state.lava) report(player, Phrases.SAW_LAVA, "Игрок прямо сейчас в лаве", 30, true);
        boolean fire = survival && !lava && player.isOnFire();
        if (fire && !state.fire && !state.lava) report(player, Phrases.SAW_FIRE, "Игрок загорелся", 60, false);
        boolean drowning = survival && player.isUnderWater() && player.getAirSupply() < 90;
        if (drowning && !state.drowning) report(player, Phrases.SAW_DROWN, "Игрок тонет, у него кончается воздух", 60, true);
        boolean lowHp = survival && player.getHealth() <= 6.0f;
        if (lowHp && !state.lowHp) report(player, Phrases.SAW_LOW_HP, "У игрока осталось мало здоровья", 60, true);
        state.lava = lava;
        state.fire = fire;
        state.drowning = drowning;
        state.lowHp = lowHp;

        String dimension = level.dimension() == Level.NETHER ? "nether"
                : level.dimension() == Level.END ? "end" : "overworld";
        if (!first && !dimension.equals(state.dimension)) {
            switch (dimension) {
                case "nether" -> report(player, Phrases.SAW_NETHER, "Вы с игроком попали в незер", 60, true);
                case "end" -> report(player, Phrases.SAW_END, "Вы с игроком попали в энд", 60, true);
                default -> report(player, Phrases.SAW_HOME, "Вы с игроком вернулись в верхний мир", 60, false);
            }
        }
        state.dimension = dimension;

        boolean sleeping = player.isSleeping();
        if (sleeping && !state.sleeping) report(player, Phrases.SAW_SLEEP, "Игрок лёг спать", 120, false);
        state.sleeping = sleeping;

        boolean storm = level.dimension() == Level.OVERWORLD && level.isThundering();
        if (!first && storm && !state.storm) report(player, Phrases.SAW_STORM, "Началась гроза", 300, false);
        state.storm = storm;

        float health = player.getHealth();
        if (!first && survival && !lowHp && state.health - health >= 8.0f) {
            report(player, Phrases.SAW_HIT, "Игрок только что сильно получил по здоровью", 90, false);
        }
        state.health = health;

        boolean hungry = survival && player.getFoodData().getFoodLevel() <= 6;
        if (hungry && !state.hungry) report(player, Phrases.SAW_HUNGRY, "Игрок проголодался", 300, false);
        state.hungry = hungry;

        boolean overworld = level.dimension() == Level.OVERWORLD;
        boolean rain = overworld && level.isRaining() && !storm;
        if (!first && rain && !state.rain) report(player, Phrases.SAW_RAIN, "Пошли осадки", 600, false);
        state.rain = rain;

        boolean dark = overworld && level.isDarkOutside() && !level.isThundering();
        if (!first && overworld && state.dark && !dark && !level.isThundering()) {
            report(player, Phrases.SAW_MORNING, "Наступило утро", 600, false);
        }
        state.dark = dark;

        String biome = level.getBiome(player.blockPosition()).getRegisteredName().replace("minecraft:", "");
        if (DenchikMod.MEMORY.visit(player.getStringUUID(), biome)) {
            report(player, Phrases.SAW_BIOME, "Вы впервые попали в биом " + biome, 600, false);
        }

        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (stack.isEmpty()) continue;
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
            String name = TREASURES.get(id);
            // то, что было в инвентаре при входе, новостью не считается
            if (name != null && state.treasures.add(id) && !first) {
                report(player, Phrases.SAW_TREASURE, "У игрока появились " + name, 20, false);
            }
        }

        // иногда Дэнчик сам начинает разговор
        if (state.talkAt == 0 || now >= state.talkAt) {
            if (state.talkAt != 0) {
                DenchikEntity denchik = DenchikMod.nearest(player);
                if (denchik != null) {
                    DenchikMod.tell(player, null, "[Инициатива] Сам начни разговор: поделись планом или желанием, предложи "
                            + "что-нибудь или задай вопрос. Можно сразу сделать это действием.",
                            AiClient.Priority.AMBIENT, DenchikEntity.Scope.INITIATIVE);
                }
            }
            state.talkAt = now + ThreadLocalRandom.current().nextLong(600_000, 900_000);
        }
    }

    public static void onDeath(LivingEntity entity, DamageSource source) {
        if (entity instanceof ServerPlayer player) {
            if (hasDenchik(player)) playerDied(player, source);
            return;
        }
        if (!(source.getEntity() instanceof ServerPlayer player) || !hasDenchik(player)) return;
        String id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath();
        String name = entity.getName().getString();
        switch (id) {
            case "ender_dragon", "wither", "warden", "elder_guardian" ->
                    report(player, Phrases.SAW_BOSS, "Игрок победил босса: " + name, 10, true);
            case "villager", "iron_golem" ->
                    report(player, Phrases.SAW_KILL, "Игрок убил мирное существо: " + name, 120, false);
            default -> { }
        }
    }

    private static void playerDied(ServerPlayer player, DamageSource source) {
        Entity killer = source.getEntity();
        String[] lines;
        String text;
        if (killer instanceof DenchikEntity) {
            lines = Phrases.EZ;
            text = "Ты победил и убил игрока";
        } else {
            String cause = source.getMsgId();
            if (cause.equals("lava")) {
                lines = Phrases.DIED_LAVA;
                text = "Игрок умер в лаве";
            } else if (cause.equals("fall")) {
                lines = Phrases.DIED_FALL;
                text = "Игрок разбился, упав с высоты";
            } else if (cause.equals("drown")) {
                lines = Phrases.DIED_WATER;
                text = "Игрок утонул";
            } else if (killer != null) {
                lines = Phrases.DIED_MOB;
                text = "Игрока убил " + killer.getName().getString();
            } else {
                lines = Phrases.SOSO;
                text = "Игрок умер, причина: " + switch (cause) {
                    case "inFire", "onFire", "campfire" -> "огонь";
                    case "hotFloor" -> "магмовый блок";
                    case "starve" -> "голод";
                    case "explosion", "explosion.player", "badRespawnPoint" -> "взрыв";
                    case "outOfWorld" -> "падение в пустоту";
                    case "lightningBolt" -> "молния";
                    case "cactus" -> "кактус";
                    case "inWall" -> "задохнулся в стене";
                    case "freeze" -> "замёрз";
                    case "magic" -> "магия";
                    case "wither" -> "иссушение";
                    case "flyIntoWall" -> "влетел в стену";
                    default -> cause;
                };
            }
        }
        Watched state = watched(player);
        note(state, text);
        // после смерти состояния начинаются заново
        state.lava = false;
        state.fire = false;
        state.drowning = false;
        state.lowHp = false;
        state.lastReaction = System.currentTimeMillis();
        DenchikMod.tell(player, pick(player, lines), "[Событие] " + text + ". Отреагируй.",
                AiClient.Priority.EVENT, DenchikEntity.Scope.EVENT);
    }

    public static void onBlockBroken(ServerPlayer player, BlockState block) {
        if (!hasDenchik(player) || player.hasInfiniteMaterials()) return;
        String id = BuiltInRegistries.BLOCK.getKey(block.getBlock()).getPath();
        if (id.endsWith("diamond_ore")) {
            report(player, Phrases.SAW_TREASURE, "Игрок выкопал алмазную руду", 120, false);
        } else if (id.equals("ancient_debris")) {
            report(player, Phrases.SAW_TREASURE, "Игрок выкопал древние обломки", 120, false);
        }
    }
}
