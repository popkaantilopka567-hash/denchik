package com.denchik;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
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
    private enum Task { IDLE, MINE, CHEST }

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

    /** Сказать случайную фразу игрокам в радиусе 48 блоков. */
    public void say(String[] lines) {
        sayText(pick(lines));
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
        Component message = Component.literal("§e<Дэнчик> §f" + text);
        for (ServerPlayer player : server.players()) {
            if (player.distanceToSqr(this) < 48 * 48) {
                player.sendSystemMessage(message);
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

        if (tickCount % 5 != 0) {
            if (task == Task.MINE) mine(level);
            return;
        }

        if (handleAnger(level)) return;
        if (handleMonsters(level)) return;
        handleFood();

        if (leader != null) {
            Player player = level.getPlayerByUUID(leader);
            if (player != null && distanceToSqr(player) > 12) {
                cancelTask(level);
                getNavigation().moveTo(player, 1.2);
                return;
            }
        }

        switch (task) {
            case IDLE -> idle(level);
            case MINE -> mine(level);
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
            if (enemy.getLastHurtByMob() == this) say(Phrases.WIN, 100);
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
        } else if (isWeapon(getMainHandItem()) && getHealth() > 6.0f) {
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

        // примерно раз в несколько секунд Дэнчик придумывает себе занятие
        if (getRandom().nextInt(20) != 0) return;
        ignored.values().removeIf(until -> until < tickCount);

        int roll = getRandom().nextInt(10);
        if (roll < 3 && (!hasFood() || !isWeapon(getMainHandItem()))) {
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
            say(Phrases.IDLE, 20 * 30);
        }
    }

    private void startTask(Task next) {
        task = next;
        taskTime = 0;
        mineProgress = 0;
    }

    private void cancelTask(ServerLevel level) {
        if (task == Task.MINE && targetPos != null) {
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
        if (distanceToSqr(x, y - 1.0, z) < 9.0) {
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
        if (targetPos == null || !isMineable(level, targetPos) || ++taskTime > 300) {
            giveUp(level);
            return;
        }
        if (!reach(level)) return;

        mineProgress++;
        if (mineProgress % 8 == 0) wave();
        level.destroyBlockProgress(getId(), targetPos, Math.min(9, mineProgress / 6));

        if (mineProgress >= 60) {
            BlockState state = level.getBlockState(targetPos);
            List<ItemStack> drops = new ArrayList<>(Block.getDrops(state, level, targetPos, null));
            level.destroyBlock(targetPos, false, this);
            for (ItemStack drop : drops) {
                ItemStack rest = store(drop);
                if (!rest.isEmpty()) spawnAtLocation(level, rest);
            }
            say(Phrases.MINE_DONE, 100);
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
            if (isWeapon(stack) && !isWeapon(getMainHandItem())) {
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
            sayText(pick(Phrases.CHEST_TAKE) + String.join(", ", taken));
        }
        giveUp(level); // не проверять этот сундук снова пару минут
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

    private void equipWeaponFromBackpack() {
        if (isWeapon(getMainHandItem())) return;
        for (int i = 0; i < backpack.size(); i++) {
            if (isWeapon(backpack.get(i))) {
                ItemStack weapon = backpack.get(i);
                backpack.set(i, ItemStack.EMPTY);
                equip(weapon);
                return;
            }
        }
    }

    // ---------- Взаимодействие с игроком ----------

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (level().isClientSide()) return InteractionResult.SUCCESS;

        ItemStack held = player.getItemInHand(hand);
        if (isFood(held)) {
            ItemStack food = held.copyWithCount(1);
            if (!player.hasInfiniteMaterials()) held.shrink(1);
            if (angryTime > 0) {
                calmDown();
                say(Phrases.FORGIVE);
            }
            eat(food);
        } else if (angryTime > 0) {
            say(Phrases.ANGRY, 40);
        } else if (isWeapon(held)) {
            ItemStack weapon = held.copyWithCount(1);
            if (!player.hasInfiniteMaterials()) held.shrink(1);
            say(Phrases.GIFT);
            equip(weapon);
        } else if (player.isShiftKeyDown()) {
            long items = backpack.stream().filter(s -> !s.isEmpty()).count();
            StringBuilder list = new StringBuilder();
            for (ItemStack stack : backpack) {
                if (!stack.isEmpty()) {
                    list.append(' ').append(stack.getHoverName().getString()).append(" x").append(stack.getCount()).append(';');
                }
            }
            sayText("Здоровье " + (int) getHealth() + "/" + (int) getMaxHealth() + ". В рюкзаке: "
                    + (items == 0 ? "пусто." : list.toString()));
        } else if (player.getUUID().equals(leader)) {
            leader = null;
            say(Phrases.STAY);
        } else {
            leader = player.getUUID();
            say(Phrases.FOLLOW);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
        boolean hurt = super.hurtServer(level, source, amount);
        if (!hurt || !isAlive()) return hurt;

        cancelTask(level);
        if (source.getEntity() instanceof Player player) {
            hits++;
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
            say(Phrases.DEATH);
            if (task == Task.MINE && targetPos != null) server.destroyBlockProgress(getId(), targetPos, -1);
            for (int i = 0; i < backpack.size(); i++) {
                if (!backpack.get(i).isEmpty()) spawnAtLocation(server, backpack.get(i));
                backpack.set(i, ItemStack.EMPTY);
            }
            if (!getMainHandItem().isEmpty()) {
                spawnAtLocation(server, getMainHandItem().copy());
                setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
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
        if (leader != null) output.putString("Leader", leader.toString());
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        super.readAdditionalSaveData(input);
        backpack.clear();
        ContainerHelper.loadAllItems(input, backpack);
        hunger = input.getIntOr("Hunger", 20 * 60 * 3);
        String saved = input.getStringOr("Leader", "");
        leader = saved.isEmpty() ? null : UUID.fromString(saved);
    }
}
