package com.denchik;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class DenchikMod implements ModInitializer {
    public static final String ID = "denchik";
    public static EntityType<DenchikEntity> DENCHIK;
    public static final Logger LOGGER = LoggerFactory.getLogger(ID);
    public static final Memory MEMORY = new Memory();
    public static final Personas PERSONAS = new Personas();
    public static final AiClient AI = new AiClient(
            FabricLoader.getInstance().getConfigDir().resolve("denchik.json"), MEMORY);

    private int personaRevision;
    /** Чья память сейчас открыта: id персоны. */
    private String memoryOwner = "";

    /** Игроки, к которым Дэнчик скоро придёт (мир должен успеть прогрузиться). */
    private final Map<UUID, Integer> arriving = new HashMap<>();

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
        PayloadTypeRegistry.clientboundPlay().register(SubtitlePayload.TYPE, SubtitlePayload.CODEC);

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                arriving.put(handler.getPlayer().getUUID(), 60));
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) ->
                arriving.put(newPlayer.getUUID(), 60));

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (UUID playerId : List.copyOf(arriving.keySet())) {
                int left = arriving.get(playerId) - 1;
                if (left > 0) {
                    arriving.put(playerId, left);
                    continue;
                }
                arriving.remove(playerId);
                ServerPlayer player = server.getPlayerList().getPlayer(playerId);
                if (player != null && player.isAlive()) Companion.bring(player);
            }
        });

        String personaError = PERSONAS.load(personaFile());
        if (personaError != null) LOGGER.warn(personaError);
        String configError = AI.setPersona(PERSONAS.systemPrompt());
        if (configError != null) LOGGER.warn(configError);

        // сообщения в чате уходят нейросети, если Дэнчик рядом
        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
            String text = message.signedContent();
            String lower = text.toLowerCase(Locale.ROOT);
            boolean named = PERSONAS.active() != null
                    ? lower.contains(PERSONAS.name().toLowerCase(Locale.ROOT))
                    : lower.contains("дэнчик") || lower.contains("денчик") || lower.contains("данил");
            ServerLevel level = (ServerLevel) sender.level();
            // когда на сервере несколько игроков, отвечает только на обращение по имени
            if (!named && level.getServer().getPlayerList().getPlayers().size() > 1) return;
            DenchikEntity denchik = nearest(sender);
            if (denchik != null) denchik.chat(sender, text);
        });

        // ПКМ по блоку после просьбы «Сломай блок»
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide() || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
            for (DenchikEntity denchik : level.getEntitiesOfClass(DenchikEntity.class,
                    player.getBoundingBox().inflate(32.0), DenchikEntity::isAlive)) {
                if (denchik.showBlock(player, hit.getBlockPos())) return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });

        // события мира: смерти, сломанные блоки и прочее
        // Дэнчик не умирает, а падает без сознания
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) ->
                !(entity instanceof DenchikEntity denchik && denchik.fallDown(source)));
        ServerLivingEntityEvents.AFTER_DEATH.register(WorldWatcher::onDeath);
        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
            if (player instanceof ServerPlayer serverPlayer) WorldWatcher.onBlockBroken(serverPlayer, state);
        });
        ServerTickEvents.END_SERVER_TICK.register(WorldWatcher::tick);
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            AI.forget();
            WorldWatcher.reset();
            arriving.clear();
        });
        // память лежит в папке мира
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            personaRevision = PERSONAS.revision();
            AI.setPersona(PERSONAS.systemPrompt());
            openMemory(server);
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % 600 == 0) MEMORY.save();
            if (server.getTickCount() % 20 == 0 && personaRevision != PERSONAS.revision()) changePersona(server);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            AI.forget();
            MEMORY.save();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> MEMORY.close());

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            LiteralArgumentBuilder<CommandSourceStack> ask = Commands.literal("ask");
            for (Request request : Request.values()) {
                ask.then(Commands.literal(request.command())
                        .executes(ctx -> ask(ctx.getSource(), request)));
            }
            dispatcher.register(Commands.literal("denchik")
                    .then(Commands.literal("spawn").executes(ctx -> {
                        Companion.bring(ctx.getSource().getPlayerOrException());
                        return 1;
                    }))
                    .then(Commands.literal("reload").executes(ctx -> {
                        String broken = PERSONAS.load(personaFile());
                        String error = AI.setPersona(PERSONAS.systemPrompt());
                        if (broken != null) error = broken;
                        String result = error != null ? "Ошибка: " + error
                                : AI.enabled() ? "ИИ включён, модель " + AI.model()
                                : "ИИ выключен: впишите api_key в config/denchik.json";
                        ctx.getSource().sendSuccess(() -> Component.literal("[Дэнчик] " + result), false);
                        return 1;
                    }))
                    .then(ask));
        });
    }

    private static Path personaFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("denchik-personas.json");
    }

    /** У каждой персоны в мире своя память: отношения, факты, разговоры и цели. */
    private void openMemory(MinecraftServer server) {
        memoryOwner = PERSONAS.activeId();
        String name = memoryOwner.isEmpty() ? "denchik-memory.json" : "denchik-memory-" + memoryOwner + ".json";
        // отношение из старых версий мода принадлежит только самому Дэнчику
        String error = MEMORY.open(server.getWorldPath(LevelResource.ROOT).resolve(name),
                memoryOwner.isEmpty() ? Progress.friendship(server) : 0);
        if (error != null) LOGGER.warn("Память персонажа не прочитана: {}", error);
    }

    /** Персону сменили или отредактировали прямо во время игры. */
    private void changePersona(MinecraftServer server) {
        personaRevision = PERSONAS.revision();
        String error = AI.setPersona(PERSONAS.systemPrompt());
        if (error != null) LOGGER.warn(error);
        if (memoryOwner.equals(PERSONAS.activeId())) return;
        AI.forget();
        MEMORY.save();
        openMemory(server);
        WorldWatcher.reset();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            DenchikEntity denchik = nearest(player);
            if (denchik != null) {
                denchik.updateName();
                denchik.say(Phrases.SPAWN);
            }
        }
    }

    private static int ask(CommandSourceStack source, Request request) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        DenchikEntity nearest = nearest(player);
        if (nearest == null) return 0;
        nearest.request(player, request);
        return 1;
    }

    /**
     * Реакция, адресованная одному игроку.
     *
     * @param fallback готовая фраза, если нейросеть недоступна; null означает промолчать
     */
    static void tell(ServerPlayer player, String fallback, String content, AiClient.Priority priority,
            DenchikEntity.Scope scope) {
        MinecraftServer server = ((ServerLevel) player.level()).getServer();
        DenchikEntity denchik = nearest(player);
        if (denchik != null && denchik.isDowned()) return;
        String context = denchik != null ? denchik.contextFor(player) : WorldWatcher.journal(player);
        UUID playerId = player.getUUID();
        String who = player.getStringUUID();
        CompletableFuture<Reply> answer = AI.ask(who, content, context, priority);
        if (answer == null) {
            if (fallback != null) send(player, who, fallback);
            return;
        }
        answer.whenComplete((reply, error) -> server.execute(() -> {
            ServerPlayer target = server.getPlayerList().getPlayer(playerId);
            if (target == null) return;
            if (error != null) {
                if (fallback != null && !AiClient.isSilent(error)) send(target, who, fallback);
                return;
            }
            if (!reply.text().isEmpty()) ServerPlayNetworking.send(target, new SubtitlePayload(PERSONAS.name(), reply.text()));
            if (denchik != null) denchik.apply(reply, target, scope);
        }));
    }

    private static void send(ServerPlayer player, String who, String text) {
        MEMORY.addSaid(who, text);
        ServerPlayNetworking.send(player, new SubtitlePayload(PERSONAS.name(), text));
    }

    static DenchikEntity nearest(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        DenchikEntity nearest = null;
        for (DenchikEntity denchik : level.getEntitiesOfClass(DenchikEntity.class,
                player.getBoundingBox().inflate(32.0), DenchikEntity::isAlive)) {
            if (nearest == null || denchik.distanceToSqr(player) < nearest.distanceToSqr(player)) nearest = denchik;
        }
        return nearest;
    }
}
