package com.denchik;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Predicate;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

public class DenchikEntity extends PathfinderMob {
    private enum Task { IDLE, MINE, CHEST, BREAK, GIVE, AWAY, COME, EXPLORE }

    /** Откуда пришёл ответ нейросети: от этого зависит, какие действия ей разрешены. */
    enum Scope { CHAT, INITIATIVE, EVENT }

    private static final int SEARCH_RADIUS = 8;

    private final NonNullList<ItemStack> backpack = NonNullList.withSize(27, ItemStack.EMPTY);
    private final Map<String[], Integer> cooldowns = new HashMap<>();
    private final Map<BlockPos, Integer> ignored = new HashMap<>();

    private final Body body = new Body(this);

    private Task task = Task.IDLE;
    private UUID taskPlayer;
    private Vec3 exploreTarget;
    private boolean following;
    private int goalFails;
    private String failure = "";
    private int aiRelationAt;
    private int aiAttackAt;
    private int downedAt;
    private BlockPos targetPos;
    private int taskTime;
    private int mineProgress;
    private int hunger = 20 * 60 * 3;
    private int eatCooldown;
    private int angryTime;
    private int hits;
    private int hitMemory;
    private UUID offender;
    private UUID leader;
    private Monster enemy;
    private boolean wasNight;
    private boolean guard;
    private boolean refused;
    private UUID breakAsker;
    private int breakAskedUntil;
    private int giftXpAt;
    private int quietUntil;
    /** Пауза после любой реплики, во время которой он не болтает сам. */
    private static final int QUIET_TICKS = 20 * 45;
    private int friendAt;
    private int showAt;
    private int crouches;
    private int crouchWindow;
    private int crouchReplyAt;
    private boolean wasCrouching;
    private int stare;
    private int stareReplyAt;

    /** Клиент подставляет сюда открытие меню просьб. */
    public static Consumer<String> menuOpener = name -> {};

    public DenchikEntity(EntityType<? extends DenchikEntity> type, Level level) {
        super(type, level);
        setCustomName(Component.literal(Personas.DEFAULT_NAME));
        setCustomNameVisible(true);
        setPersistenceRequired();
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.3)
                .add(Attributes.ATTACK_DAMAGE, 2.0)
                .add(Attributes.FOLLOW_RANGE, 32.0);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
    }

    @Override
    public boolean removeWhenFarAway(double distance) {
        return false;
    }

    // ---------- Речь ----------

    /** Отреагировать на событие: фразу придумывает нейросеть, без неё берётся готовая. */
    public void say(String[] lines) {
        sayEvent(lines, "");
    }

    /** Прямой ответ игроку: звучит всегда. */
    private void reply(String[] lines) {
        sayEvent(lines, "", true);
    }

    private void sayEvent(String[] lines, String detail) {
        sayEvent(lines, detail, false);
    }

    private void sayEvent(String[] lines, String detail, boolean direct) {
        if (!(level() instanceof ServerLevel level)) return;
        // без сознания он молчит, кроме последних слов
        if (isDowned() && lines != Phrases.DEATH && lines != Phrases.KILLED_BY_PLAYER) return;
        if (!direct && Events.isAmbient(lines) && tickCount < quietUntil) return;
        quietUntil = tickCount + QUIET_TICKS;
        boolean minor = !direct && (Events.isMinor(lines) || Events.isAmbient(lines));
        ServerPlayer near = level.getNearestPlayer(this, 48.0) instanceof ServerPlayer found ? found : null;
        String who = near == null ? Memory.WORLD : near.getStringUUID();
        String fallback = DenchikMod.MEMORY.fresh(who, lines, detail)
                .replace(Personas.DEFAULT_NAME, DenchikMod.PERSONAS.name());
        CompletableFuture<Reply> answer = DenchikMod.AI.ask(who, "[Событие] " + Events.describe(lines) + detail,
                near != null ? contextFor(near) : stateForAi(null),
                minor ? AiClient.Priority.AMBIENT : AiClient.Priority.EVENT);
        if (answer == null) {
            speak(who, fallback);
            return;
        }
        MinecraftServer server = level.getServer();
        answer.whenComplete((reply, error) -> server.execute(() -> {
            if (error == null) {
                respond(reply, near, Scope.EVENT);
            } else if (!minor && !AiClient.isSilent(error)) {
                speak(who, fallback);
            }
        }));
    }

    private void speak(String who, String text) {
        DenchikMod.MEMORY.addSaid(who, text);
        sayText(text);
    }

    private void respond(Reply reply, ServerPlayer player, Scope scope) {
        if (!reply.text().isEmpty()) sayText(reply.text());
        apply(reply, player, scope);
    }

    /** Ответить игроку, который написал в чат. */
    public void chat(ServerPlayer player, String message) {
        if (!(level() instanceof ServerLevel level) || !DenchikMod.AI.enabled() || isDowned()) return;
        quietUntil = tickCount + QUIET_TICKS;
        DenchikMod.MEMORY.meet(player.getStringUUID(), player.getName().getString());
        CompletableFuture<Reply> answer = DenchikMod.AI.ask(player.getStringUUID(),
                "[Чат] " + player.getName().getString() + " говорит: " + message, contextFor(player),
                AiClient.Priority.CHAT);
        if (answer == null) return;
        if (isFree()) body.look(player, 100);
        MinecraftServer server = level.getServer();
        answer.whenComplete((reply, error) -> server.execute(() -> {
            if (error == null) {
                respond(reply, player, Scope.CHAT);
            } else if (!(error instanceof AiClient.Skipped)) {
                Throwable cause = error.getCause() == null ? error : error.getCause();
                DenchikMod.LOGGER.warn("Ошибка нейросети: {}", cause.toString());
                String reason = cause.getMessage() != null ? cause.getMessage() : "нет связи с сервисом";
                player.sendSystemMessage(Component.literal("[" + DenchikMod.PERSONAS.name() + " ИИ] " + reason));
            }
        }));
    }

    /** Обстановка для нейросети: мир, игрок, Дэнчик, память и недавние события. */
    public String contextFor(ServerPlayer player) {
        DenchikMod.MEMORY.meet(player.getStringUUID(), player.getName().getString());
        return WorldInfo.describe(player) + " " + stateForAi(player) + " "
                + DenchikMod.MEMORY.describe(player.getStringUUID()) + " " + WorldWatcher.journal(player);
    }

    private String stateForAi(ServerPlayer player) {
        String doing = switch (task) {
            case MINE, BREAK -> "добываешь блок";
            case CHEST -> "лезешь в сундук";
            case GIVE -> "несёшь игроку вещи";
            case AWAY -> "отходишь";
            case COME -> "идёшь к игроку";
            case EXPLORE -> "ходишь на разведку";
            default -> angryTime > 0 ? "злишься и дерёшься"
                    : leader == null ? "занимаешься своими делами"
                    : player != null && !player.getUUID().equals(leader) ? "ходишь за другим игроком"
                    : guard ? "охраняешь игрока" : "идёшь за игроком";
        };
        String result = "(Ты: " + status() + " В руке: " + itemName(getMainHandItem())
                + ". Сейчас ты " + doing + ". Настроение: " + DenchikMod.MEMORY.mood().title + ". " + plans();
        if (!failure.isEmpty()) result += " Недавно не вышло: " + failure + ".";
        return result + ")";
    }

    private static String itemName(ItemStack stack) {
        return stack.isEmpty() ? "ничего" : stack.getHoverName().getString();
    }

    /** То же, но не чаще, чем раз в cooldown тиков. */
    private void say(String[] lines, int cooldown) {
        if (cooldowns.getOrDefault(lines, 0) > tickCount) return;
        cooldowns.put(lines, tickCount + cooldown);
        say(lines);
    }

    private void sayText(String text) {
        if (!(level() instanceof ServerLevel server)) return;
        SubtitlePayload message = new SubtitlePayload(DenchikMod.PERSONAS.name(), text);
        for (ServerPlayer player : server.players()) {
            if (player.distanceToSqr(this) < 48 * 48) {
                ServerPlayNetworking.send(player, message);
            }
        }
    }

    // ---------- Мозг ----------

    @Override
    protected void customServerAiStep(ServerLevel level) {
        super.customServerAiStep(level);
        if (tickCount % 20 == 0) updateName();
        if (isDowned()) {
            stayDown(level);
            return;
        }

        if (eatCooldown > 0) eatCooldown--;
        if (hunger > 0) hunger--;
        if (hitMemory > 0 && --hitMemory == 0) hits = 0;

        body.tick(level);
        notice(level);

        if (tickCount % 5 != 0) {
            if (task == Task.MINE || task == Task.BREAK) mine(level);
            return;
        }

        // после появления нового Дэнчика старый исчезает и оставляет вещи
        if (tickCount % 20 == 0) {
            UUID current = Companion.current(level.getServer());
            if (current != null && !current.equals(getUUID())) {
                dropEverything(level);
                discard();
                return;
            }
        }

        if (tickCount % 20 == 0) applyStats(level);

        if (handleAnger(level)) return;
        if (handleMonsters(level)) return;
        handleFood();
        if (task == Task.IDLE && tickCount % 100 == 0) craft(level);

        if (tickCount % 100 == 0) checkGoal(level);
        if (follow(level)) return;

        switch (task) {
            case IDLE -> idle(level);
            case MINE, BREAK -> mine(level);
            case GIVE -> give(level);
            case AWAY -> goAway(level);
            case CHEST -> lootChest(level);
            case COME -> come(level);
            case EXPLORE -> explore(level);
        }
    }

    /** Держится рядом с тем, за кем идёт: догоняет издалека и спокойно стоит вблизи. */
    private boolean follow(ServerLevel level) {
        Player player = leaderPlayer(level);
        if (player == null || task == Task.COME || task == Task.AWAY || task == Task.GIVE) return false;
        double distance = distanceToSqr(player);
        if (task != Task.IDLE) {
            if (distance < 400) return false;
            cancelTask(level);
        }
        if (distance > 20) following = true;
        if (following && distance < 7) {
            following = false;
            body.stop();
            body.look(player, 30);
        }
        if (following) body.go(player, distance > 49 || player.isSprinting());
        return following;
    }

    Player leaderPlayer(ServerLevel level) {
        return leader == null ? null : level.getPlayerByUUID(leader);
    }

    /** Ничем срочным не занят: можно дурачиться. */
    boolean isFree() {
        return task == Task.IDLE && angryTime <= 0 && enemy == null;
    }

    int friendship(Player player) {
        return DenchikMod.MEMORY.friendship(player.getStringUUID());
    }

    private void come(ServerLevel level) {
        taskTime += 5;
        Player player = taskPlayer == null ? null : level.getPlayerByUUID(taskPlayer);
        if (player == null || taskTime > 300) {
            cancelTask(level);
            return;
        }
        if (distanceToSqr(player) > 7.0) {
            body.go(player, distanceToSqr(player) > 49.0);
            return;
        }
        body.stop();
        body.look(player, 40);
        cancelTask(level);
    }

    private void explore(ServerLevel level) {
        taskTime += 5;
        if (exploreTarget == null || taskTime > 300) {
            cancelTask(level);
            return;
        }
        body.go(exploreTarget, taskTime > 20 && distanceToSqr(exploreTarget) > 100.0);
        if (distanceToSqr(exploreTarget) < 5.0 || taskTime > 40 && getNavigation().isDone()) {
            if (goal() == Goal.EXPLORE) countGoal();
            body.stop();
            cancelTask(level);
        }
    }

    private boolean handleAnger(ServerLevel level) {
        if (angryTime <= 0) return false;
        angryTime -= 5;
        Player player = offender == null ? null : level.getPlayerByUUID(offender);
        boolean gone = player == null || !player.isAlive() || player.hasInfiniteMaterials()
                || distanceToSqr(player) > 24 * 24;
        if (angryTime <= 0 || gone) {
            calmDown();
            say(Phrases.CALM);
            return false;
        }
        fight(level, player);
        return true;
    }

    private void calmDown() {
        angryTime = 0;
        hits = 0;
        offender = null;
        body.stop();
    }

    private boolean handleMonsters(ServerLevel level) {
        if (enemy != null && !enemy.isAlive()) {
            if (enemy.getLastHurtByMob() == this) {
                say(Phrases.WIN, 100);
                DenchikMod.MEMORY.feel(Mood.PLEASED, 90);
                gainXp(level, 8);
            }
            enemy = null;
        }

        List<Monster> monsters = level.getEntitiesOfClass(Monster.class, getBoundingBox().inflate(10.0, 4.0, 10.0),
                m -> m.isAlive() && isThreat(m) && hasLineOfSight(m));
        Monster nearest = null;
        for (Monster m : monsters) {
            // монстры тоже замечают Дэнчика
            if (m.getTarget() == null && !isCreeper(m)) m.setTarget(this);
            if (nearest == null || distanceToSqr(m) < distanceToSqr(nearest)) nearest = m;
        }
        if (nearest == null) {
            enemy = null;
            return false;
        }

        cancelTask(level);
        equipWeaponFromBackpack();

        if (isCreeper(nearest)) {
            say(Phrases.CREEPER, 200);
            DenchikMod.MEMORY.feel(Mood.SCARED, 30);
            flee(nearest);
        } else if ((guard || isWeapon(getMainHandItem())) && getHealth() > 6.0f) {
            if (enemy == null) say(Phrases.ATTACK, 200);
            enemy = nearest;
            fight(level, nearest);
        } else {
            say(Phrases.SCARED, 200);
            DenchikMod.MEMORY.feel(Mood.SCARED, 30);
            flee(nearest);
        }
        return true;
    }

    private static String typeName(Monster monster) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(monster.getType()).getPath();
    }

    private static boolean isCreeper(Monster monster) {
        return typeName(monster).equals("creeper");
    }

    /** Нейтральных мобов Дэнчик не трогает, пока они сами не нападут. */
    private boolean isThreat(Monster monster) {
        String name = typeName(monster);
        boolean neutral = name.equals("enderman") || name.equals("zombified_piglin") || name.equals("piglin");
        return !neutral || monster.getTarget() == this;
    }

    private void flee(LivingEntity threat) {
        if (!getNavigation().isDone() && distanceToSqr(threat) > 16) return;
        Vec3 away = DefaultRandomPos.getPosAway(this, 16, 7, threat.position());
        if (away != null) body.go(away, true);
    }

    private void fight(ServerLevel level, LivingEntity target) {
        body.look(target, 10);
        if (distanceToSqr(target) > 6.0) {
            body.go(target, distanceToSqr(target) > 16.0);
        } else if (tickCount % 15 == 0) {
            wave();
            doHurtTarget(level, target);
        } else if (tickCount % 15 == 10 && getRandom().nextInt(3) == 0) {
            body.jump(); // «крит», как у игроков
        }
    }

    void wave() {
        swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
    }

    // ---------- Еда ----------

    private static boolean isFood(ItemStack stack) {
        return !stack.isEmpty() && stack.get(DataComponents.FOOD) != null
                && !stack.is(Items.ROTTEN_FLESH) && !stack.is(Items.SPIDER_EYE)
                && !stack.is(Items.POISONOUS_POTATO) && !stack.is(Items.PUFFERFISH);
    }

    private boolean hasFood() {
        return backpack.stream().anyMatch(DenchikEntity::isFood);
    }

    private void handleFood() {
        boolean wounded = getHealth() < getMaxHealth() - 3;
        if (eatCooldown > 0 || (!wounded && hunger > 0)) return;
        for (ItemStack stack : backpack) {
            if (isFood(stack)) {
                eat(stack);
                stack.shrink(1);
                return;
            }
        }
        say(Phrases.HUNGRY, 20 * 180);
    }

    private void eat(ItemStack food) {
        FoodProperties properties = food.get(DataComponents.FOOD);
        if (properties == null) return;
        wave();
        heal(properties.nutrition());
        hunger = 20 * 60 * 5;
        eatCooldown = 100;
        say(Phrases.ATE);
    }

    // ---------- Спокойная жизнь ----------

    private void idle(ServerLevel level) {
        boolean night = level.isDarkOutside();
        if (night && !wasNight) say(Phrases.NIGHT);
        wasNight = night;

        // очень редко (в среднем раз в 10 минут) нападает просто так
        if (leader == null && getRandom().nextInt(2400) == 0) {
            Player victim = level.getNearestPlayer(this, 8.0);
            if (victim != null && !victim.hasInfiniteMaterials() && victim.isAlive()) {
                angryTime = 20 * 5;
                offender = victim.getUUID();
                say(Phrases.RANDOM_ATTACK);
                return;
            }
        }

        // примерно раз в несколько секунд Дэнчик берётся за дело
        if (getRandom().nextInt(20) != 0) return;
        ignored.values().removeIf(until -> until < tickCount);

        int roll = getRandom().nextInt(10);
        if (leader != null) {
            if (roll == 9) boredLine();
            return;
        }
        if (roll < 6) {
            pursue(level);
        } else if (roll < 8) {
            if (getNavigation().isDone()) {
                Vec3 pos = DefaultRandomPos.getPos(this, 10, 5);
                if (pos != null) body.go(pos, false);
            }
        } else if (roll == 9) {
            boredLine();
        }
    }

    private void boredLine() {
        if (DenchikMod.MEMORY.mood() == Mood.CALM) DenchikMod.MEMORY.feel(Mood.BORED, 120);
        say(Phrases.IDLE, 20 * 360);
    }

    // ---------- Цели и планы ----------

    /** Текущая цель; если её нет, придумывает новую и следующую за ней. */
    private Goal goal() {
        Memory.Self me = DenchikMod.MEMORY.self();
        Goal current = Goal.parse(me.goal);
        if (current == null) {
            current = Goal.parse(me.nextGoal);
            if (current == null) current = chooseGoal(null);
            me.goal = current.name();
            me.nextGoal = chooseGoal(current).name();
            me.goalCount = 0;
            DenchikMod.MEMORY.changed();
        }
        return current;
    }

    private Goal chooseGoal(Goal except) {
        List<Goal> options = new ArrayList<>();
        for (Goal goal : Goal.values()) {
            boolean counted = goal == Goal.LOOT || goal == Goal.EXPLORE;
            if (goal != except && (counted || goalProgress(goal) < goal.need)) options.add(goal);
        }
        return options.get(getRandom().nextInt(options.size()));
    }

    private int goalProgress(Goal goal) {
        if (!(level() instanceof ServerLevel level)) return 0;
        return switch (goal) {
            case WOOD -> count(s -> s.is(ItemTags.LOGS));
            case COAL -> count(s -> itemId(s).equals("coal"));
            case IRON -> count(s -> itemId(s).equals("raw_iron") || itemId(s).equals("iron_ingot"));
            case SWORD -> weaponTier(getMainHandItem()) >= 3 ? 1 : 0;
            case PICKAXE -> Progress.pickaxe(level.getServer()) >= 3 ? 1 : 0;
            case LOOT, EXPLORE -> goal.name().equals(DenchikMod.MEMORY.self().goal)
                    ? DenchikMod.MEMORY.self().goalCount : 0;
            case FOOD -> count(DenchikEntity::isFood);
        };
    }

    private void countGoal() {
        DenchikMod.MEMORY.self().goalCount++;
        DenchikMod.MEMORY.changed();
    }

    private void dropGoal() {
        DenchikMod.MEMORY.self().goal = "";
        DenchikMod.MEMORY.changed();
        goalFails = 0;
    }

    private void checkGoal(ServerLevel level) {
        Goal current = goal();
        if (goalProgress(current) < current.need) return;
        DenchikMod.MEMORY.self().goalsDone++;
        dropGoal();
        DenchikMod.MEMORY.feel(Mood.PLEASED, 180);
        sayEvent(Phrases.GOAL_DONE, current.title);
        gainXp(level, 10);
    }

    private String plans() {
        Goal current = goal();
        Goal next = Goal.parse(DenchikMod.MEMORY.self().nextGoal);
        return "Твоя цель: " + current.title + " (" + goalProgress(current) + " из " + current.need
                + "), план: " + current.plan + "." + (next == null ? "" : " Потом хочешь " + next.title + ".");
    }

    /** Делает шаг к своей цели. */
    private void pursue(ServerLevel level) {
        if (!hasFood() && getRandom().nextInt(4) == 0 && startChest(level)) return;
        Goal current = goal();
        boolean started = switch (current) {
            case WOOD -> startMine(level, s -> s.is(BlockTags.LOGS));
            case COAL -> startMine(level, DenchikEntity::isCoalOre);
            case IRON -> startMine(level, s -> s.is(BlockTags.IRON_ORES));
            case SWORD, PICKAXE -> startChest(level) || startMine(level, s -> true);
            case LOOT, FOOD -> startChest(level);
            case EXPLORE -> startExplore(level);
        };
        if (started) {
            goalFails = 0;
        } else if (++goalFails >= 8) {
            dropGoal(); // здесь этого не найти, пора заняться другим
        } else {
            startExplore(level);
        }
    }

    private boolean startChest(ServerLevel level) {
        BlockPos found = findBlock(level, true, s -> true);
        if (found == null) return false;
        cancelTask(level);
        targetPos = found;
        startTask(Task.CHEST);
        say(Phrases.CHEST_GO, 200);
        return true;
    }

    private boolean startMine(ServerLevel level, Predicate<BlockState> wanted) {
        BlockPos found = findBlock(level, false, wanted);
        if (found == null) return false;
        cancelTask(level);
        targetPos = found;
        startTask(Task.MINE);
        say(Phrases.MINE_START, 400);
        return true;
    }

    private boolean startExplore(ServerLevel level) {
        Vec3 pos = DefaultRandomPos.getPos(this, 20, 7);
        if (pos == null) return false;
        cancelTask(level);
        exploreTarget = pos;
        startTask(Task.EXPLORE);
        return true;
    }

    private static boolean isCoalOre(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().endsWith("coal_ore");
    }

    /** Имя над головой берётся из выбранной персоны. */
    void updateName() {
        String name = DenchikMod.PERSONAS.name();
        if (getCustomName() == null || !getCustomName().getString().equals(name)) {
            setCustomName(Component.literal(name));
        }
    }

    // ---------- Без сознания ----------

    /** Лежит без сознания. Поза передаётся клиенту самой игрой. */
    public boolean isDowned() {
        return getPose() == Pose.DYING;
    }

    /**
     * Вместо смерти падает без сознания. Возвращает false, если смерть настоящая
     * (команда /kill или падение в пустоту).
     */
    boolean fallDown(DamageSource source) {
        if (!(level() instanceof ServerLevel level) || source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return false;
        }
        setHealth(1.0f);
        if (isDowned()) return true;
        cancelTask(level);
        calmDown();
        enemy = null;
        following = false;
        quietUntil = 0;
        say(source.getEntity() instanceof Player ? Phrases.KILLED_BY_PLAYER : Phrases.DEATH);
        setRemainingFireTicks(0);
        setSprinting(false);
        downedAt = tickCount;
        DenchikMod.MEMORY.feel(Mood.TIRED, 120);
        setPose(Pose.DYING);
        return true;
    }

    private void stayDown(ServerLevel level) {
        body.stop();
        setRemainingFireTicks(0);
        if (tickCount % 10 != 0) return;
        // лежачего монстры не трогают
        for (Mob mob : level.getEntitiesOfClass(Mob.class, getBoundingBox().inflate(24.0),
                m -> m.getTarget() == this)) {
            mob.setTarget(null);
        }
    }

    private void wakeUp(ServerPlayer player) {
        setPose(Pose.STANDING);
        setHealth(getMaxHealth() / 2.0f);
        hits = 0;
        body.look(player, 60);
        body.jump();
        DenchikMod.MEMORY.feel(Mood.ANNOYED, 90);
        reply(Phrases.REVIVED);
    }

    /** Лежачий Дэнчик занимает низкую и широкую область, чтобы по нему было легко попасть. */
    @Override
    public EntityDimensions getDefaultDimensions(Pose pose) {
        return pose == Pose.DYING ? EntityDimensions.fixed(1.4f, 0.6f) : super.getDefaultDimensions(pose);
    }

    // ---------- Решения нейросети ----------

    private static final Set<String> GESTURES = Set.of("wave", "jump", "crouch", "look");
    private static final Set<String> OWN_DEEDS = Set.of("come", "wood", "ore", "chest", "explore");

    /** Выполняет то, что нейросеть решила вместе с репликой. */
    void apply(Reply reply, ServerPlayer player, Scope scope) {
        if (!(level() instanceof ServerLevel level)) return;
        if (reply.mood() != null) DenchikMod.MEMORY.feel(reply.mood(), 180);
        if (player != null) {
            String who = player.getStringUUID();
            if (!reply.fact().isEmpty() && scope == Scope.CHAT) DenchikMod.MEMORY.addFact(who, reply.fact());
            if (reply.relation() != 0 && scope == Scope.CHAT && tickCount >= aiRelationAt) {
                aiRelationAt = tickCount + 20 * 60;
                DenchikMod.MEMORY.addFriendship(who, reply.relation());
            }
        }
        if (!isAlive() || isRemoved() || isDowned()) return;
        boolean here = player != null && player.isAlive() && player.level() == level
                && distanceToSqr(player) < 32 * 32;
        for (String action : reply.actions()) {
            boolean allowed = scope == Scope.CHAT || GESTURES.contains(action)
                    || scope == Scope.INITIATIVE && OWN_DEEDS.contains(action);
            if (allowed) act(level, here ? player : null, action);
        }
    }

    private void act(ServerLevel level, ServerPlayer player, String action) {
        // во время драки не отвлекается
        if (angryTime > 0 || enemy != null) return;
        failure = "";
        switch (action) {
            case "wave" -> {
                if (player != null) body.look(player, 30);
                wave();
            }
            case "jump" -> body.jump();
            case "crouch" -> body.crouch(2);
            case "look" -> {
                if (player != null) body.look(player, 80);
            }
            case "wood" -> {
                if (!startMine(level, s -> s.is(BlockTags.LOGS))) failure = "рядом нет деревьев";
            }
            case "ore" -> {
                if (!startMine(level, s -> !s.is(BlockTags.LOGS))) failure = "рядом не видно открытой руды";
            }
            case "chest" -> {
                if (!startChest(level)) failure = "рядом нет сундуков";
            }
            case "explore" -> startExplore(level);
            case "stay" -> {
                cancelTask(level);
                leader = null;
                guard = false;
                body.stop();
            }
            default -> {
                if (player != null) actWith(level, player, action);
            }
        }
    }

    private void actWith(ServerLevel level, ServerPlayer player, String action) {
        switch (action) {
            case "follow", "guard" -> {
                cancelTask(level);
                leader = player.getUUID();
                guard = action.equals("guard");
                if (guard) equipWeaponFromBackpack();
            }
            case "away" -> {
                cancelTask(level);
                leader = null;
                guard = false;
                taskPlayer = player.getUUID();
                startTask(Task.AWAY);
            }
            case "come" -> {
                cancelTask(level);
                taskPlayer = player.getUUID();
                startTask(Task.COME);
            }
            case "drop" -> {
                if (friendship(player) < 10) {
                    failure = "вещи отдаёшь только тем, с кем подружился";
                } else if (backpack.stream().allMatch(ItemStack::isEmpty) && getMainHandItem().isEmpty()) {
                    failure = "отдавать нечего";
                } else {
                    cancelTask(level);
                    taskPlayer = player.getUUID();
                    startTask(Task.GIVE);
                }
            }
            case "food" -> {
                if (friendship(player) < 10) failure = "едой делишься только с друзьями";
                else if (distanceToSqr(player) > 36.0 || handFood(level, player) == null) failure = "угостить не вышло";
            }
            case "attack" -> {
                if (friendship(player) < -10 && !player.hasInfiniteMaterials() && distanceToSqr(player) < 256.0
                        && tickCount >= aiAttackAt) {
                    aiAttackAt = tickCount + 20 * 300;
                    cancelTask(level);
                    angryTime = 20 * 5;
                    offender = player.getUUID();
                }
            }
            default -> { }
        }
    }

    private void startTask(Task next) {
        task = next;
        taskTime = 0;
        mineProgress = 0;
    }

    private void cancelTask(ServerLevel level) {
        if ((task == Task.MINE || task == Task.BREAK) && targetPos != null) {
            level.destroyBlockProgress(getId(), targetPos, -1);
        }
        task = Task.IDLE;
        targetPos = null;
        exploreTarget = null;
    }

    private void giveUp(ServerLevel level) {
        if (targetPos != null) ignored.put(targetPos, tickCount + 20 * 120);
        cancelTask(level);
    }

    private BlockPos findBlock(ServerLevel level, boolean chest, Predicate<BlockState> wanted) {
        BlockPos origin = blockPosition();
        BlockPos best = null;
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-SEARCH_RADIUS, -2, -SEARCH_RADIUS),
                origin.offset(SEARCH_RADIUS, 3, SEARCH_RADIUS))) {
            boolean fits = chest ? isStorage(level.getBlockEntity(pos))
                    : isMineable(level, pos) && wanted.test(level.getBlockState(pos));
            if (!fits || ignored.containsKey(pos)) continue;
            if (best == null || pos.distSqr(origin) < best.distSqr(origin)) best = pos.immutable();
        }
        return best;
    }

    private static boolean isStorage(BlockEntity entity) {
        return entity instanceof ChestBlockEntity || entity instanceof BarrelBlockEntity;
    }

    /** Только брёвна настоящих деревьев и открытые уголь/железо, чтобы не ломать постройки. */
    private boolean isMineable(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (isCoalOre(state) || state.is(BlockTags.IRON_ORES)) {
            return level.isEmptyBlock(pos.above()) || level.isEmptyBlock(pos.north()) || level.isEmptyBlock(pos.south())
                    || level.isEmptyBlock(pos.east()) || level.isEmptyBlock(pos.west());
        }
        if (!state.is(BlockTags.LOGS)) return false;
        for (int up = 1; up <= 8; up++) {
            BlockPos p = pos.above(up);
            if (level.getBlockState(p).is(BlockTags.LEAVES) || level.getBlockState(p.north()).is(BlockTags.LEAVES)
                    || level.getBlockState(p.east()).is(BlockTags.LEAVES)) {
                return true;
            }
        }
        return false;
    }

    private boolean reach(ServerLevel level) {
        double x = targetPos.getX() + 0.5;
        double y = targetPos.getY() + 0.5;
        double z = targetPos.getZ() + 0.5;
        double distance = distanceToSqr(x, y - 1.0, z);
        if (distance < 36.0) body.look(new Vec3(x, y, z), 10);
        if (distance < (task == Task.BREAK ? 20.0 : 9.0)) {
            body.stop();
            return true;
        }
        body.go(new Vec3(x, targetPos.getY(), z), distance > 100.0);
        return false;
    }

    /** Вызывается каждый тик, пока Дэнчик копает. */
    private void mine(ServerLevel level) {
        boolean asked = task == Task.BREAK;
        boolean valid = targetPos != null
                && (asked ? !level.isEmptyBlock(targetPos) : isMineable(level, targetPos));
        if (!valid || ++taskTime > 300) {
            if (valid) say(Phrases.CANT_REACH, 100);
            giveUp(level);
            return;
        }
        if (!reach(level)) return;

        mineProgress++;
        if (mineProgress % 6 == 1) wave();
        level.destroyBlockProgress(getId(), targetPos, Math.min(9, mineProgress * 10 / (60 - Progress.pickaxe(level.getServer()) * 11)));

        if (mineProgress >= 60 - Progress.pickaxe(level.getServer()) * 11) {
            BlockState state = level.getBlockState(targetPos);
            List<ItemStack> drops = new ArrayList<>(Block.getDrops(state, level, targetPos, null));
            level.destroyBlock(targetPos, false, this);
            for (ItemStack drop : drops) {
                ItemStack rest = store(drop);
                if (!rest.isEmpty()) spawnAtLocation(level, rest);
            }
            say(Phrases.MINE_DONE, 100);
            gainXp(level, 3);
            cancelTask(level);
        }
    }

    private void lootChest(ServerLevel level) {
        taskTime += 5;
        BlockEntity entity = targetPos == null ? null : level.getBlockEntity(targetPos);
        if (!isStorage(entity) || taskTime > 300) {
            giveUp(level);
            return;
        }
        if (!reach(level)) return;

        Container container = (Container) entity;
        BlockState state = level.getBlockState(targetPos);
        wave();

        List<String> taken = new ArrayList<>();
        int foodStacks = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (stack.isEmpty()) continue;
            if (isWeapon(stack) && weaponTier(stack) > weaponTier(getMainHandItem())) {
                ItemStack weapon = container.removeItem(slot, 1);
                taken.add(weapon.getHoverName().getString());
                equip(weapon);
            } else if (isFood(stack) && foodStacks < 1 && !hasFood()) {
                ItemStack food = container.removeItem(slot, Math.min(4, stack.getCount()));
                taken.add(food.getHoverName().getString() + " x" + food.getCount());
                ItemStack rest = store(food);
                if (!rest.isEmpty()) spawnAtLocation(level, rest);
                foodStacks++;
            }
        }
        container.setChanged();
        // анимация крышки: открыть и закрыть
        level.blockEvent(targetPos, state.getBlock(), 1, 1);
        level.blockEvent(targetPos, state.getBlock(), 1, 0);

        if (taken.isEmpty()) {
            say(Phrases.CHEST_EMPTY);
        } else {
            sayEvent(Phrases.CHEST_TAKE, String.join(", ", taken));
            gainXp(level, 2);
        }
        if (goal() == Goal.LOOT) countGoal();
        giveUp(level); // не проверять этот сундук снова пару минут
    }

    // ---------- Внимание к игроку ----------

    private void notice(ServerLevel level) {
        Player player = level.getNearestPlayer(this, 6.0);
        if (player == null || angryTime > 0) {
            crouches = 0;
            stare = 0;
            return;
        }
        // три приседания за несколько секунд
        boolean down = player.isShiftKeyDown();
        if (down && !wasCrouching) {
            if (tickCount > crouchWindow) crouches = 0;
            if (crouches++ == 0) crouchWindow = tickCount + 80;
            if (crouches >= 3 && tickCount >= crouchReplyAt) {
                crouches = 0;
                crouchReplyAt = tickCount + 20 * 30;
                body.look(player, 60);
                body.crouch(3);
                say(Phrases.CROUCH);
            }
        }
        wasCrouching = down;

        // долгий взгляд в упор
        if (tickCount % 20 != 0) return;
        Vec3 toMe = getEyePosition().subtract(player.getEyePosition()).normalize();
        boolean looking = player.getViewVector(1.0f).dot(toMe) > 0.985 && player.hasLineOfSight(this);
        stare = looking ? stare + 1 : 0;
        if (stare >= 6 && tickCount >= stareReplyAt) {
            stare = 0;
            stareReplyAt = tickCount + 20 * 150;
            say(Phrases.STARE);
        }
    }

    /** Меняет отношение к игроку. Хорошие поступки засчитываются не чаще раза в 10 секунд. */
    private void befriend(Player player, int amount) {
        if (amount > 0) {
            if (tickCount < friendAt) return;
            friendAt = tickCount + 200;
        }
        DenchikMod.MEMORY.addFriendship(player.getStringUUID(), amount);
    }

    private void highFive(ServerLevel level, ServerPlayer player) {
        if (distanceToSqr(player) > 16.0) {
            say(Phrases.TOO_FAR);
        } else if (friendship(player) < -5) {
            say(Phrases.NO_HIGHFIVE);
        } else {
            body.look(player, 40);
            wave();
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.HAPPY_VILLAGER,
                    getX(), getY() + 1.5, getZ(), 8, 0.4, 0.3, 0.4, 0.0);
            befriend(player, 1);
            say(Phrases.HIGHFIVE);
        }
    }

    /** Отдаёт игроку одну еду и возвращает её название, или null, если еды нет. */
    private String handFood(ServerLevel level, ServerPlayer player) {
        for (ItemStack stack : backpack) {
            if (!isFood(stack)) continue;
            ItemStack gift = stack.copyWithCount(1);
            String name = itemName(gift);
            stack.shrink(1);
            body.look(player, 30);
            wave();
            if (!player.getInventory().add(gift)) spawnAtLocation(level, gift);
            return name;
        }
        return null;
    }

    private void shareFood(ServerLevel level, ServerPlayer player) {
        if (!hasFood()) {
            say(Phrases.NO_FOOD);
        } else if (friendship(player) < 10) {
            say(Phrases.GREEDY);
        } else {
            sayEvent(Phrases.SHARE, handFood(level, player));
        }
    }

    /** Камень, ножницы, бумага. choice: 0, 1, 2; каждый вариант бьёт следующий. */
    private void play(int choice) {
        String[] names = {"камень", "ножницы", "бумага"};
        int mine = getRandom().nextInt(3);
        String[] result = mine == choice ? Phrases.RPS_DRAW
                : (mine + 1) % 3 == choice ? Phrases.RPS_WIN : Phrases.RPS_LOSE;
        wave();
        sayEvent(result, " Игрок показал " + names[choice] + ", ты показал " + names[mine] + ".");
    }

    // ---------- Просьбы ----------

    public void request(ServerPlayer player, Request request) {
        if (!(level() instanceof ServerLevel level)) return;
        if (isDowned()) return;
        DenchikMod.MEMORY.meet(player.getStringUUID(), player.getName().getString());
        body.look(player, 40);
        if (angryTime > 0) {
            say(Phrases.REFUSE_ANGRY);
            return;
        }
        // иногда вредничает, но со второго раза соглашается
        boolean chore = request == Request.BREAK || request == Request.MINE
                || request == Request.DROP || request == Request.GUARD;
        // чем лучше отношения, тем реже вредничает
        int friendship = friendship(player);
        if (chore && !refused && friendship < 30 && getRandom().nextInt(friendship < 0 ? 3 : 8) == 0) {
            refused = true;
            say(Phrases.LAZY);
            return;
        }
        refused = false;

        switch (request) {
            case BREAK -> {
                breakAsker = player.getUUID();
                breakAskedUntil = tickCount + 20 * 15;
                say(Phrases.SHOW_BLOCK);
            }
            case MINE -> {
                cancelTask(level);
                ignored.clear();
                targetPos = findBlock(level, false, s -> true);
                if (targetPos == null) {
                    say(Phrases.NOTHING_TO_MINE);
                    return;
                }
                startTask(Task.MINE);
                reply(Phrases.MINE_START);
            }
            case DROP -> {
                if (backpack.stream().allMatch(ItemStack::isEmpty) && getMainHandItem().isEmpty()) {
                    say(Phrases.NOTHING_TO_GIVE);
                    return;
                }
                cancelTask(level);
                taskPlayer = player.getUUID();
                startTask(Task.GIVE);
                say(Phrases.OK);
            }
            case AWAY -> {
                cancelTask(level);
                leader = null;
                guard = false;
                taskPlayer = player.getUUID();
                body.stop();
                startTask(Task.AWAY);
                say(Phrases.AWAY);
            }
            case GUARD -> {
                cancelTask(level);
                leader = player.getUUID();
                guard = true;
                equipWeaponFromBackpack();
                say(Phrases.GUARD);
            }
            case FOLLOW -> {
                cancelTask(level);
                leader = player.getUUID();
                guard = false;
                say(Phrases.FOLLOW);
            }
            case STAY -> {
                cancelTask(level);
                leader = null;
                guard = false;
                body.stop();
                say(Phrases.STAY);
            }
            case INFO -> sayText(status());
            case HELLO -> {
                wave();
                befriend(player, 1);
                say(Phrases.HELLO);
            }
            case HIGHFIVE -> highFive(level, player);
            case FOOD -> shareFood(level, player);
            case RATE -> say(Phrases.RATE);
            case ADVICE -> say(Phrases.ADVICE);
            case ROCK -> play(0);
            case SCISSORS -> play(1);
            case PAPER -> play(2);
        }
    }

    /** Игрок показал блок после просьбы «Сломай блок». Возвращает true, если клик был для Дэнчика. */
    public boolean showBlock(Player player, BlockPos pos) {
        if (!(level() instanceof ServerLevel level) || !player.getUUID().equals(breakAsker)
                || isDowned()
                || tickCount > breakAskedUntil) {
            return false;
        }
        breakAsker = null;
        BlockState state = level.getBlockState(pos);
        if (state.getDestroySpeed(level, pos) < 0 || level.getBlockEntity(pos) != null || !player.mayBuild()) {
            say(Phrases.CANT_BREAK);
        } else if (distanceToSqr(Vec3.atCenterOf(pos)) > 24 * 24) {
            say(Phrases.CANT_REACH);
        } else {
            cancelTask(level);
            targetPos = pos.immutable();
            startTask(Task.BREAK);
            say(Phrases.OK);
        }
        return true;
    }

    private String status() {
        StringBuilder list = new StringBuilder();
        for (ItemStack stack : backpack) {
            if (!stack.isEmpty()) {
                list.append(' ').append(stack.getHoverName().getString()).append(" x").append(stack.getCount()).append(';');
            }
        }
        return progressText() + " Хп " + (int) getHealth() + "/" + (int) getMaxHealth() + ". В рюкзаке: "
                + (list.isEmpty() ? "пусто, как у тебя в голове." : list.toString());
    }

    private void give(ServerLevel level) {
        taskTime += 5;
        Player player = taskPlayer == null ? null : level.getPlayerByUUID(taskPlayer);
        if (player == null || taskTime > 300) {
            cancelTask(level);
            return;
        }
        if (distanceToSqr(player) > 6.0) {
            body.go(player, distanceToSqr(player) > 49.0);
            return;
        }
        body.stop();
        body.look(player, 30);
        wave();
        // сначала рюкзак; оружие отдаёт, только если больше ничего нет
        boolean any = false;
        for (int i = 0; i < backpack.size(); i++) {
            if (!backpack.get(i).isEmpty()) {
                spawnAtLocation(level, backpack.get(i));
                backpack.set(i, ItemStack.EMPTY);
                any = true;
            }
        }
        if (!any && !getMainHandItem().isEmpty()) {
            spawnAtLocation(level, getMainHandItem().copy());
            setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        }
        say(Phrases.GIVE);
        cancelTask(level);
        // отходит, чтобы не подобрать всё обратно и не мешать
        startTask(Task.AWAY);
        taskTime = 60;
    }

    private void goAway(ServerLevel level) {
        taskTime += 5;
        Player player = taskPlayer == null ? null : level.getPlayerByUUID(taskPlayer);
        if (player == null || taskTime > 100) {
            cancelTask(level);
            return;
        }
        flee(player);
    }

    /** Сбрасывает текущие дела, например перед телепортом к игроку. */
    public void reset() {
        if (level() instanceof ServerLevel level) cancelTask(level);
        calmDown();
        following = false;
        enemy = null;
    }

    /** Забирает вещи у старого Дэнчика из другого измерения. */
    public void takeOver(DenchikEntity old) {
        for (int i = 0; i < backpack.size(); i++) {
            backpack.set(i, old.backpack.get(i).copy());
            old.backpack.set(i, ItemStack.EMPTY);
        }
        setItemSlot(EquipmentSlot.MAINHAND, old.getMainHandItem().copy());
        old.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        hunger = old.hunger;
        if (old.isDowned()) {
            setPose(Pose.DYING);
            setHealth(1.0f);
        }
    }

    private void dropEverything(ServerLevel level) {
        for (int i = 0; i < backpack.size(); i++) {
            if (!backpack.get(i).isEmpty()) spawnAtLocation(level, backpack.get(i));
            backpack.set(i, ItemStack.EMPTY);
        }
        if (!getMainHandItem().isEmpty()) {
            spawnAtLocation(level, getMainHandItem().copy());
            setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        }
    }

    // ---------- Вещи ----------

    private static boolean isWeapon(ItemStack stack) {
        return !stack.isEmpty() && (stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES)
                || stack.is(Items.TRIDENT) || stack.is(Items.MACE));
    }

    /** Кладёт предмет в рюкзак и возвращает то, что не влезло. */
    private ItemStack store(ItemStack stack) {
        for (int i = 0; i < backpack.size() && !stack.isEmpty(); i++) {
            ItemStack slot = backpack.get(i);
            if (!slot.isEmpty() && ItemStack.isSameItemSameComponents(slot, stack)) {
                int moved = Math.min(stack.getCount(), slot.getMaxStackSize() - slot.getCount());
                slot.grow(moved);
                stack.shrink(moved);
            }
        }
        for (int i = 0; i < backpack.size() && !stack.isEmpty(); i++) {
            if (backpack.get(i).isEmpty()) {
                backpack.set(i, stack.copy());
                stack.setCount(0);
            }
        }
        return stack;
    }

    private void equip(ItemStack weapon) {
        ItemStack old = getMainHandItem().copy();
        setItemSlot(EquipmentSlot.MAINHAND, weapon);
        if (!old.isEmpty() && level() instanceof ServerLevel server) {
            ItemStack rest = store(old);
            if (!rest.isEmpty()) spawnAtLocation(server, rest);
        }
        say(Phrases.GOT_WEAPON, 100);
    }

    /** Берёт из рюкзака лучшее оружие, если оно лучше того, что в руке. */
    private void equipWeaponFromBackpack() {
        int best = -1;
        int bestTier = weaponTier(getMainHandItem());
        for (int i = 0; i < backpack.size(); i++) {
            if (weaponTier(backpack.get(i)) > bestTier) {
                best = i;
                bestTier = weaponTier(backpack.get(i));
            }
        }
        if (best >= 0) {
            ItemStack weapon = backpack.get(best);
            backpack.set(best, ItemStack.EMPTY);
            equip(weapon);
        }
    }

    // ---------- Развитие ----------

    private static final String[] TIERS = {"нет", "деревянный", "каменный", "железный", "алмазный", "незеритовый"};

    private static String itemId(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
    }

    private static int weaponTier(ItemStack stack) {
        if (!isWeapon(stack)) return 0;
        String id = itemId(stack);
        if (id.startsWith("wooden_") || id.startsWith("golden_")) return 1;
        if (id.startsWith("stone_") || id.startsWith("copper_")) return 2;
        if (id.startsWith("diamond_")) return 4;
        if (id.startsWith("netherite_")) return 5;
        return 3;
    }

    private static boolean isMaterial(ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (stack.is(ItemTags.LOGS)) return true;
        return switch (itemId(stack)) {
            case "cobblestone", "cobbled_deepslate", "coal", "charcoal", "raw_iron", "iron_ingot", "diamond" -> true;
            default -> false;
        };
    }

    private int count(Predicate<ItemStack> match) {
        return backpack.stream().filter(s -> !s.isEmpty() && match.test(s)).mapToInt(ItemStack::getCount).sum();
    }

    private void use(Predicate<ItemStack> match, int amount) {
        for (ItemStack stack : backpack) {
            if (amount <= 0) return;
            if (!stack.isEmpty() && match.test(stack)) {
                int taken = Math.min(amount, stack.getCount());
                stack.shrink(taken);
                amount -= taken;
            }
        }
    }

    /** Пробует потратить материалы на инструмент нужного уровня: head единиц плюс одно бревно. */
    private boolean pay(int tier, int head) {
        Predicate<ItemStack> logs = s -> s.is(ItemTags.LOGS);
        Predicate<ItemStack> fuel = s -> itemId(s).equals("coal") || itemId(s).equals("charcoal");
        Predicate<ItemStack> main = switch (tier) {
            case 1 -> logs;
            case 2 -> s -> itemId(s).equals("cobblestone") || itemId(s).equals("cobbled_deepslate");
            case 3 -> s -> itemId(s).equals("iron_ingot");
            default -> s -> itemId(s).equals("diamond");
        };
        int needLogs = tier == 1 ? head + 1 : 1;
        if (count(logs) < needLogs) return false;
        if (count(main) < head) {
            // сырое железо «переплавляет», если есть уголь
            Predicate<ItemStack> raw = s -> itemId(s).equals("raw_iron");
            if (tier != 3 || count(raw) < head || count(fuel) < 1) return false;
            use(raw, head);
            use(fuel, 1);
            use(logs, 1);
            return true;
        }
        if (tier == 1) {
            use(logs, needLogs);
        } else {
            use(main, head);
            use(logs, 1);
        }
        return true;
    }

    /** Крафтит за раз одну вещь: сначала меч, потом кирку. */
    private void craft(ServerLevel level) {
        for (int tier = 4; tier > weaponTier(getMainHandItem()); tier--) {
            if (!pay(tier, 2)) continue;
            ItemStack sword = new ItemStack(switch (tier) {
                case 1 -> Items.WOODEN_SWORD;
                case 2 -> Items.STONE_SWORD;
                case 3 -> Items.IRON_SWORD;
                default -> Items.DIAMOND_SWORD;
            });
            ItemStack old = getMainHandItem().copy();
            setItemSlot(EquipmentSlot.MAINHAND, sword);
            if (!old.isEmpty()) {
                ItemStack rest = store(old);
                if (!rest.isEmpty()) spawnAtLocation(level, rest);
            }
            wave();
            sayEvent(Phrases.CRAFT, TIERS[tier] + " меч");
            gainXp(level, 6);
            return;
        }
        for (int tier = 4; tier > Progress.pickaxe(level.getServer()); tier--) {
            if (!pay(tier, 3)) continue;
            Progress.setPickaxe(level.getServer(), tier);
            wave();
            sayEvent(Phrases.CRAFT, TIERS[tier] + " кирка");
            gainXp(level, 6);
            return;
        }
    }

    private void gainXp(ServerLevel level, int amount) {
        int before = Progress.level(level.getServer());
        Progress.addXp(level.getServer(), amount);
        int after = Progress.level(level.getServer());
        if (after > before) {
            applyStats(level);
            heal(4.0f);
            DenchikMod.MEMORY.feel(Mood.PLEASED, 120);
            sayEvent(Phrases.LEVEL_UP, " Уровень " + after + ".");
        }
    }

    /** Каждый уровень даёт здоровье и силу удара. */
    private void applyStats(ServerLevel level) {
        int bonus = Progress.level(level.getServer()) - 1;
        getAttribute(Attributes.MAX_HEALTH).setBaseValue(20.0 + 2.0 * bonus);
        getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(2.0 + 0.4 * bonus);
    }

    private String progressText() {
        if (!(level() instanceof ServerLevel level)) return "";
        int next = Progress.xpForNext(level.getServer());
        return "Уровень " + Progress.level(level.getServer())
                + (next > 0 ? " (до следующего " + next + " опыта)" : " (максимум)")
                + ", кирка: " + TIERS[Progress.pickaxe(level.getServer())] + ".";
    }

    // ---------- Взаимодействие с игроком ----------

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (isDowned()) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        if (level().isClientSide()) {
            if (held.isEmpty()) menuOpener.accept(getName().getString());
            return InteractionResult.SUCCESS;
        }

        if (isFood(held)) {
            ItemStack food = held.copyWithCount(1);
            if (!player.hasInfiniteMaterials()) held.shrink(1);
            if (angryTime > 0) {
                calmDown();
                say(Phrases.FORGIVE);
            }
            befriend(player, 3);
            DenchikMod.MEMORY.countGift(player.getStringUUID());
            DenchikMod.MEMORY.feel(Mood.PLEASED, 180);
            quietUntil = 0;
            eat(food);
        } else if (angryTime > 0) {
            say(Phrases.ANGRY, 40);
        } else if (isMaterial(held) && level() instanceof ServerLevel level) {
            ItemStack gift = held.copy();
            String name = itemName(gift) + " x" + gift.getCount();
            ItemStack rest = store(gift);
            if (!player.hasInfiniteMaterials()) held.setCount(rest.getCount());
            sayEvent(Phrases.MATERIAL, name);
            befriend(player, 2);
            DenchikMod.MEMORY.countGift(player.getStringUUID());
            DenchikMod.MEMORY.feel(Mood.GRATEFUL, 180);
            if (tickCount >= giftXpAt) {
                giftXpAt = tickCount + 200;
                gainXp(level, 2);
            }
        } else if (isWeapon(held)) {
            ItemStack weapon = held.copyWithCount(1);
            if (!player.hasInfiniteMaterials()) held.shrink(1);
            sayEvent(Phrases.GIFT, " Это " + itemName(weapon) + ".");
            befriend(player, 4);
            DenchikMod.MEMORY.countGift(player.getStringUUID());
            DenchikMod.MEMORY.feel(Mood.GRATEFUL, 240);
            if (weaponTier(weapon) >= weaponTier(getMainHandItem())) {
                equip(weapon);
            } else {
                ItemStack rest = store(weapon);
                if (!rest.isEmpty() && level() instanceof ServerLevel server) spawnAtLocation(server, rest);
            }
        } else if (!held.isEmpty() && tickCount >= showAt) {
            showAt = tickCount + 60;
            sayEvent(Phrases.SHOW_ITEM, itemName(held));
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
        if (isDowned() && !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            // будит только удар игрока, и не в первые две секунды, чтобы не поднять добивающим ударом
            if (source.getEntity() instanceof ServerPlayer player && tickCount - downedAt >= 40) wakeUp(player);
            return false;
        }
        boolean hurt = super.hurtServer(level, source, amount);
        if (!hurt || !isAlive() || isDowned()) return hurt;

        cancelTask(level);
        if (getHealth() <= 6.0f) say(Phrases.LOW_HP, 200);
        if (source.getEntity() instanceof Player player) {
            hits++;
            befriend(player, -4);
            DenchikMod.MEMORY.countHit(player.getStringUUID());
            DenchikMod.MEMORY.feel(hits == 1 ? Mood.ANNOYED : Mood.ANGRY, 180);
            hitMemory = 20 * 15;
            if (hits == 1) {
                say(Phrases.WARNING);
            } else if (angryTime <= 0 && !player.hasInfiniteMaterials()) {
                // сообщение + действие: прыжок и погоня за обидчиком
                angryTime = 20 * 15;
                offender = player.getUUID();
                body.jump();
                level.broadcastEntityEvent(this, (byte) 13); // частицы злости
                say(Phrases.ANGRY);
            }
        } else {
            say(Phrases.HURT, 100);
        }
        return true;
    }

    @Override
    public void handleEntityEvent(byte id) {
        if (id == 13) {
            for (int i = 0; i < 8; i++) {
                level().addParticle(net.minecraft.core.particles.ParticleTypes.ANGRY_VILLAGER,
                        getRandomX(1.0), getRandomY() + 0.5, getRandomZ(1.0), 0.0, 0.0, 0.0);
            }
        } else {
            super.handleEntityEvent(id);
        }
    }

    @Override
    public void die(DamageSource source) {
        if (level() instanceof ServerLevel server && !isRemoved()) {
            say(source.getEntity() instanceof Player ? Phrases.KILLED_BY_PLAYER : Phrases.DEATH);
            cancelTask(server);
            dropEverything(server);
            if (getUUID().equals(Companion.current(server.getServer()))) {
                Companion.remember(server.getServer(), null);
            }
        }
        super.die(source);
    }

    // ---------- Сохранение ----------

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        super.addAdditionalSaveData(output);
        ContainerHelper.saveAllItems(output, backpack);
        output.putInt("Hunger", hunger);
        output.putBoolean("Guard", guard);
        output.putBoolean("Downed", isDowned());
        if (leader != null) output.putString("Leader", leader.toString());
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        super.readAdditionalSaveData(input);
        backpack.clear();
        ContainerHelper.loadAllItems(input, backpack);
        hunger = input.getIntOr("Hunger", 20 * 60 * 3);
        guard = input.getBooleanOr("Guard", false);
        if (input.getBooleanOr("Downed", false)) setPose(Pose.DYING);
        String saved = input.getStringOr("Leader", "");
        leader = saved.isEmpty() ? null : UUID.fromString(saved);
    }
}
