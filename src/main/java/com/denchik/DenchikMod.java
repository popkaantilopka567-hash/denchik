package com.denchik;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.phys.Vec3;

public class DenchikMod implements ModInitializer {
    public static final String ID = "denchik";
    public static EntityType<DenchikEntity> DENCHIK;

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(ID, path);
    }

    @Override
    public void onInitialize() {
        ResourceKey<EntityType<?>> key = ResourceKey.create(Registries.ENTITY_TYPE, id("denchik"));
        DENCHIK = Registry.register(BuiltInRegistries.ENTITY_TYPE, key,
                EntityType.Builder.<DenchikEntity>of(DenchikEntity::new, MobCategory.MISC)
                        .sized(0.6f, 1.8f)
                        .eyeHeight(1.62f)
                        .clientTrackingRange(10)
                        .build(key));
        FabricDefaultAttributeRegistry.register(DENCHIK, DenchikEntity.createAttributes());

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(Commands.literal("denchik")
                        .then(Commands.literal("spawn").executes(ctx -> spawn(ctx.getSource())))));
    }

    private static int spawn(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        Vec3 pos = source.getPosition();
        DenchikEntity denchik = DENCHIK.create(level, EntitySpawnReason.COMMAND);
        if (denchik == null) {
            return 0;
        }
        denchik.snapTo(pos.x, pos.y, pos.z, 0.0f, 0.0f);
        level.addFreshEntity(denchik);
        denchik.say(Phrases.SPAWN);
        return 1;
    }
}
