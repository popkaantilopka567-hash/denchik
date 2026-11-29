package com.denchik;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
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
    private enum Task { IDLE, MINE, CHEST, BREAK, GIVE, AWAY }

    private static final int SEARCH_RADIUS = 8;

    private final NonNullList<ItemStack> backpack = NonNullList.withSize(27, ItemStack.EMPTY);
    private final Map<String[], Integer> cooldowns = new HashMap<>();
    private final Map<BlockPos, Integer> ignored = new HashMap<>();

    private Task task = Task.IDLE;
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
    private int friendAt;
    private int showAt;
    private int crouches;
    private int crouchWindow;
    private int crouchReplyAt;
    private boolean wasCrouching;
    private int stare;
    private int stareReplyAt;

    /** Клиент подставляет сюда открытие меню просьб. */
    public static Runnable menuOpener = () -> {};

    public DenchikEntity(EntityType<? extends DenchikEntity> type, Level level) {
        super(type, level);
        setCustomName(Component.literal("Дэнчик"));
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
        goalSelector.addGoal(5, new LookAtPlayerGoal(this, Player.class, 8.0f));
        goalSelector.addGoal(6, new RandomLookAroundGoal(this));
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

    private void sayEvent(String[] lines, String detail) {
        if (!(level() instanceof ServerLevel level)) return;
        String fallback = pick(lines) + detail;
        if (!DenchikMod.AI.enabled()) {
            sayText(fallback);
            return;
        }
        CompletableFuture<String> answer = DenchikMod.AI.ask("[Событие] " + Events.describe(lines) + detail,
                level.getNearestPlayer(this, 48.0) instanceof ServerPlayer near ? contextFor(near) : stateForAi(),
                Events.isMinor(lines) ? 20000 : 0);
        if (answer == null) {
            if (!Events.isMinor(lines)) sayText(fallback);
            return;
        }
        MinecraftServer server = level.getServer();
        answer.whenComplete((text, error) ->
                server.execute(() -> sayText(error == null ? text : fallback)));
    }

    /** Ответить игроку, который написал в чат. */
    public void chat(ServerPlayer player, String message) {
        if (!(level() instanceof ServerLevel level) || !DenchikMod.AI.enabled()) return;
        CompletableFuture<String> answer = DenchikMod.AI.ask("[Чат] " + player.getName().getString()
                + " говорит: " + message, contextFor(player), 2000);
        if (answer == null) {
            sayText("Не тараторь, дай подумать.");
            return;
        }
        MinecraftServer server = level.getServer();
        answer.whenComplete((text, error) -> server.execute(() -> {
            if (error == null) {
                sayText(text);
            } else {
                Throwable cause = error.getCause() == null ? error : error.getCause();
                DenchikMod.LOGGER.warn("Ошибка нейросети: {}", cause.toString());
                String reason = cause.getMessage() != null ? cause.getMessage() : "нет связи с сервисом";
                player.sendSystemMessage(Component.literal("[Дэнчик ИИ] " + reason));
            }
        }));
    }

    /** Обстановка для нейросети: мир, игрок, Дэнчик и недавние события. */
    public String contextFor(ServerPlayer player) {
        return WorldInfo.describe(player) + " " + stateForAi() + " " + WorldWatcher.journal(player);
    }

    private String stateForAi() {
        String doing = switch (task) {
            case MINE, BREAK -> "добываешь блок";
            case CHEST -> "лезешь в сундук";
            case GIVE -> "несёшь игроку вещи";
            case AWAY -> "отходишь";
            default -> angryTime > 0 ? "злишься и дерёшься" : guard && leader != null ? "охраняешь игрока"
                    : leader != null ? "идёшь за игроком" : "занимаешься своими делами";
        };
        return "(Ты: " + status() + " В руке: " + itemName(getMainHandItem())
                + ". Сейчас ты " + doing + ". Отношение к игроку: " + attitude() + ".)";
    }

    private String attitude() {
        if (!(level() instanceof ServerLevel level)) return "обычное";
        int value = Progress.friendship(level.getServer());
        if (value < -10) return "враждебное";
        if (value < 10) return "настороженное, вы мало знакомы";
        if (value < 30) return "нормальное";
        return "дружеское";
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

    private String pick(String[] lines) {
        return lines[getRandom().nextInt(lines.length)];
    }

    private void sayText(String text) {
        if (!(level() instanceof ServerLevel server)) return;
        SubtitlePayload message = new SubtitlePayload(text);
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

        if (eatCooldown > 0) eatCooldown--;
        if (hunger > 0) hunger--;
        if (hitMemory > 0 && --hitMemory == 0) hits = 0;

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

        if (leader != null) {
            Player player = level.getPlayerByUUID(leader);
            double limit = task == Task.IDLE ? 12 : 400;
            if (player != null && distanceToSqr(player) > limit) {
                cancelTask(level);
                getNavigation().moveTo(player, 1.2);
                return;
            }
        }

        switch (task) {
            case IDLE -> idle(level);
            case MINE, BREAK -> mine(level);
            case GIVE -> give(level);
            case AWAY -> goAway(level);
            case CHEST -> lootChest(level);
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
        getNavigation().stop();
    }

    private boolean handleMonsters(ServerLevel level) {
        if (enemy != null && !enemy.isAlive()) {
            if (enemy.getLastHurtByMob() == this) {
                say(Phrases.WIN, 100);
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
            flee(nearest);
        } else if ((guard || isWeapon(getMainHandItem())) && getHealth() > 6.0f) {
            if (enemy == null) say(Phrases.ATTACK, 200);
            enemy = nearest;
            fight(level, nearest);
        } else {
            say(Phrases.SCARED, 200);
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
        if (away != null) getNavigation().moveTo(away.x, away.y, away.z, 1.4);
    }

    private void fight(ServerLevel level, LivingEntity target) {
        getLookControl().setLookAt(target, 30.0f, 30.0f);
        if (distanceToSqr(target) > 6.0) {
            getNavigation().moveTo(target, 1.25);
        } else if (tickCount % 15 == 0) {
            wave();
            doHurtTarget(level, target);
        }
    }

    private void wave() {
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
        say(Phrases.HUNGRY, 20 * 60);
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

        // примерно раз в несколько секунд Дэнчик придумывает себе занятие
        if (getRandom().nextInt(20) != 0) return;
        ignored.values().removeIf(until -> until < tickCount);

        int roll = getRandom().nextInt(10);
        if (leader != null) {
            if (roll == 9) say(Phrases.IDLE, 20 * 180);
            return;
        }
        if (roll < 3 && (!hasFood() || weaponTier(getMainHandItem()) < 3)) {
            targetPos = findBlock(level, true);
            if (targetPos != null) {
                startTask(Task.CHEST);
                say(Phrases.CHEST_GO, 200);
            }
        } else if (roll < 6) {
            targetPos = findBlock(level, false);
            if (targetPos != null) {
                startTask(Task.MINE);
                say(Phrases.MINE_START, 400);
            }
        } else if (roll < 9) {
            if (leader == null && getNavigation().isDone()) {
                Vec3 pos = DefaultRandomPos.getPos(this, 10, 5);
                if (pos != null) getNavigation().moveTo(pos.x, pos.y, pos.z, 0.9);
            }
        } else {
            say(Phrases.IDLE, 20 * 180);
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
    }

    private void giveUp(ServerLevel level) {
        if (targetPos != null) ignored.put(targetPos, tickCount + 20 * 120);
        cancelTask(level);
    }

    private BlockPos findBlock(ServerLevel level, boolean chest) {
        BlockPos origin = blockPosition();
        BlockPos best = null;
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-SEARCH_RADIUS, -2, -SEARCH_RADIUS),
                origin.offset(SEARCH_RADIUS, 3, SEARCH_RADIUS))) {
            boolean fits = chest ? isStorage(level.getBlockEntity(pos)) : isMineable(level, pos);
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
        if (BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().endsWith("coal_ore") || state.is(BlockTags.IRON_ORES)) {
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
        getLookControl().setLookAt(x, y, z);
        if (distanceToSqr(x, y - 1.0, z) < (task == Task.BREAK ? 20.0 : 9.0)) {
            getNavigation().stop();
            return true;
        }
        if (tickCount % 20 == 0 || getNavigation().isDone()) {
            getNavigation().moveTo(x, targetPos.getY(), z, 1.0);
        }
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
        if (mineProgress % 8 == 0) wave();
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
                getLookControl().setLookAt(player, 30.0f, 30.0f);
                getJumpControl().jump();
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
    private void befriend(int amount) {
        if (!(level() instanceof ServerLevel level)) return;
        if (amount > 0) {
            if (tickCount < friendAt) return;
            friendAt = tickCount + 200;
        }
        Progress.addFriendship(level.getServer(), amount);
    }

    private void highFive(ServerLevel level, ServerPlayer player) {
        if (distanceToSqr(player) > 16.0) {
            say(Phrases.TOO_FAR);
        } else if (Progress.friendship(level.getServer()) < -5) {
            say(Phrases.NO_HIGHFIVE);
        } else {
            getLookControl().setLookAt(player, 30.0f, 30.0f);
            wave();
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.HAPPY_VILLAGER,
                    getX(), getY() + 1.5, getZ(), 8, 0.4, 0.3, 0.4, 0.0);
            befriend(1);
            say(Phrases.HIGHFIVE);
        }
    }

    private void shareFood(ServerLevel level, ServerPlayer player) {
        for (ItemStack stack : backpack) {
            if (!isFood(stack)) continue;
            if (Progress.friendship(level.getServer()) < 10) {
                say(Phrases.GREEDY);
                return;
            }
            ItemStack gift = stack.copyWithCount(1);
            String name = itemName(gift);
            stack.shrink(1);
            wave();
            if (!player.getInventory().add(gift)) spawnAtLocation(level, gift);
            sayEvent(Phrases.SHARE, name);
            return;
        }
        say(Phrases.NO_FOOD);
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
        if (angryTime > 0) {
            say(Phrases.REFUSE_ANGRY);
            return;
        }
        // иногда вредничает, но со второго раза соглашается
        boolean chore = request == Request.BREAK || request == Request.MINE
                || request == Request.DROP || request == Request.GUARD;
        // чем лучше отношения, тем реже вредничает
        int friendship = Progress.friendship(level.getServer());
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
                targetPos = findBlock(level, false);
                if (targetPos == null) {
                    say(Phrases.NOTHING_TO_MINE);
                    return;
                }
                startTask(Task.MINE);
                say(Phrases.MINE_START);
            }
            case DROP -> {
                if (backpack.stream().allMatch(ItemStack::isEmpty) && getMainHandItem().isEmpty()) {
                    say(Phrases.NOTHING_TO_GIVE);
                    return;
                }
                cancelTask(level);
                offender = player.getUUID();
                startTask(Task.GIVE);
                say(Phrases.OK);
            }
            case AWAY -> {
                cancelTask(level);
                leader = null;
                guard = false;
                offender = player.getUUID();
                getNavigation().stop();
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
                getNavigation().stop();
                say(Phrases.STAY);
            }
            case INFO -> sayText(status());
            case HELLO -> {
                getLookControl().setLookAt(player, 30.0f, 30.0f);
                wave();
                befriend(1);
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
        Player player = offender == null ? null : level.getPlayerByUUID(offender);
        if (player == null || taskTime > 300) {
            cancelTask(level);
            return;
        }
        getLookControl().setLookAt(player, 30.0f, 30.0f);
        if (distanceToSqr(player) > 6.0) {
            getNavigation().moveTo(player, 1.2);
            return;
        }
        getNavigation().stop();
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
        Player player = offender == null ? null : level.getPlayerByUUID(offender);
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
        ItemStack held = player.getItemInHand(hand);
        if (level().isClientSide()) {
            if (held.isEmpty()) menuOpener.run();
            return InteractionResult.SUCCESS;
        }

        if (isFood(held)) {
            ItemStack food = held.copyWithCount(1);
            if (!player.hasInfiniteMaterials()) held.shrink(1);
            if (angryTime > 0) {
                calmDown();
                say(Phrases.FORGIVE);
            }
            befriend(3);
            eat(food);
        } else if (angryTime > 0) {
            say(Phrases.ANGRY, 40);
        } else if (isMaterial(held) && level() instanceof ServerLevel level) {
            ItemStack gift = held.copy();
            String name = itemName(gift) + " x" + gift.getCount();
            ItemStack rest = store(gift);
            if (!player.hasInfiniteMaterials()) held.setCount(rest.getCount());
            sayEvent(Phrases.MATERIAL, name);
            befriend(2);
            if (tickCount >= giftXpAt) {
                giftXpAt = tickCount + 200;
                gainXp(level, 2);
            }
        } else if (isWeapon(held)) {
            ItemStack weapon = held.copyWithCount(1);
            if (!player.hasInfiniteMaterials()) held.shrink(1);
            sayEvent(Phrases.GIFT, " Это " + itemName(weapon) + ".");
            befriend(4);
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
        boolean hurt = super.hurtServer(level, source, amount);
        if (!hurt || !isAlive()) return hurt;

        cancelTask(level);
        if (getHealth() <= 6.0f) say(Phrases.LOW_HP, 200);
        if (source.getEntity() instanceof Player player) {
            hits++;
            befriend(-4);
            hitMemory = 20 * 15;
            if (hits == 1) {
                say(Phrases.WARNING);
            } else if (angryTime <= 0 && !player.hasInfiniteMaterials()) {
                // сообщение + действие: прыжок и погоня за обидчиком
                angryTime = 20 * 15;
                offender = player.getUUID();
                getJumpControl().jump();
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
        if (leader != null) output.putString("Leader", leader.toString());
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        super.readAdditionalSaveData(input);
        backpack.clear();
        ContainerHelper.loadAllItems(input, backpack);
        hunger = input.getIntOr("Hunger", 20 * 60 * 3);
        guard = input.getBooleanOr("Guard", false);
        String saved = input.getStringOr("Leader", "");
        leader = saved.isEmpty() ? null : UUID.fromString(saved);
    }
}
