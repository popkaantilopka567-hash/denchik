package com.denchik;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** Собирает актуальную информацию о мире для нейросети. */
public final class WorldInfo {
    private WorldInfo() {}

    public static String describe(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        BlockPos pos = player.blockPosition();
        StringBuilder info = new StringBuilder("(Мир: ");

        if (level.dimension() == Level.NETHER) {
            info.append("незер");
        } else if (level.dimension() == Level.END) {
            info.append("энд");
        } else {
            long clock = level.getOverworldClockTime();
            long time = Math.floorMod(clock, 24000L);
            long hour = (time / 1000 + 6) % 24;
            long minute = time % 1000 * 60 / 1000;
            info.append("верхний мир, день ").append(clock / 24000 + 1)
                    .append(String.format(", время %02d:%02d", hour, minute))
                    .append(level.isDarkOutside() ? ", темно" : ", светло")
                    .append(level.isThundering() ? ", гроза" : level.isRaining() ? ", осадки" : ", ясно")
                    .append(level.canSeeSky(pos.above()) ? ", под открытым небом" : ", под крышей или под землёй");
        }
        info.append(", биом ").append(level.getBiome(pos).getRegisteredName().replace("minecraft:", ""))
                .append(", координаты игрока ").append(pos.getX()).append(' ').append(pos.getY()).append(' ').append(pos.getZ())
                .append(". ");

        info.append("Рядом существа: ").append(creatures(level, player)).append(". ");
        info.append("Рядом блоки: ").append(blocks(level, pos)).append(". ");

        info.append("Игрок ").append(player.getName().getString())
                .append(": здоровье ").append((int) player.getHealth()).append('/').append((int) player.getMaxHealth())
                .append(", еда ").append(player.getFoodData().getFoodLevel()).append("/20")
                .append(", уровень опыта ").append(player.experienceLevel)
                .append(", в руке ").append(name(player.getMainHandItem()))
                .append(", броня: ").append(armor(player))
                .append(", в инвентаре: ").append(inventory(player))
                .append(".)");
        return info.toString();
    }

    private static String name(ItemStack stack) {
        return stack.isEmpty() ? "ничего" : stack.getHoverName().getString();
    }

    private static String armor(ServerPlayer player) {
        List<String> parts = new ArrayList<>();
        for (EquipmentSlot slot : new EquipmentSlot[] {
                EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack stack = player.getItemBySlot(slot);
            if (!stack.isEmpty()) parts.add(name(stack));
        }
        return parts.isEmpty() ? "нет" : String.join(", ", parts);
    }

    private static String inventory(ServerPlayer player) {
        Map<String, Integer> items = new LinkedHashMap<>();
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (!stack.isEmpty()) items.merge(name(stack), stack.getCount(), Integer::sum);
        }
        return summary(items, 10);
    }

    private static String creatures(ServerLevel level, ServerPlayer player) {
        Map<String, Integer> found = new LinkedHashMap<>();
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class,
                player.getBoundingBox().inflate(16.0, 8.0, 16.0),
                e -> e != player && e.isAlive() && !(e instanceof DenchikEntity))) {
            found.merge(entity.getName().getString(), 1, Integer::sum);
        }
        return summary(found, 6);
    }

    /** Только то, что видно: у блока есть соседний воздух. */
    private static String blocks(ServerLevel level, BlockPos origin) {
        Set<String> found = new LinkedHashSet<>();
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-6, -3, -6), origin.offset(6, 4, 6))) {
            String id = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath();
            boolean interesting = id.endsWith("_ore") || id.equals("lava") || id.equals("water")
                    || id.equals("chest") || id.equals("crafting_table") || id.equals("furnace")
                    || id.endsWith("_bed") || id.endsWith("_log") || id.equals("spawner")
                    || id.equals("nether_portal") || id.equals("ancient_debris");
            if (!interesting) continue;
            if (level.isEmptyBlock(pos.above()) || level.isEmptyBlock(pos.north()) || level.isEmptyBlock(pos.south())
                    || level.isEmptyBlock(pos.east()) || level.isEmptyBlock(pos.west())) {
                found.add(level.getBlockState(pos).getBlock().getName().getString());
            }
        }
        return found.isEmpty() ? "ничего примечательного" : String.join(", ", found);
    }

    private static String summary(Map<String, Integer> counts, int limit) {
        if (counts.isEmpty()) return "ничего";
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (parts.size() == limit) {
                parts.add("и другое");
                break;
            }
            parts.add(entry.getKey() + " x" + entry.getValue());
        }
        return String.join(", ", parts);
    }
}
