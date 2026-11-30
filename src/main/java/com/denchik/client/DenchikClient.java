package com.denchik.client;

import com.denchik.DenchikEntity;
import com.denchik.DenchikMod;
import com.denchik.SubtitlePayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.EntityRenderers;

public class DenchikClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        EntityRenderers.register(DenchikMod.DENCHIK, DenchikRenderer::new);
        Settings.load();
        // текстуры и звук можно готовить только после запуска игры
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> Settings.apply());

        ClientPlayNetworking.registerGlobalReceiver(SubtitlePayload.TYPE, (payload, context) ->
                context.client().execute(() -> Subtitles.add(payload.name(), payload.text())));
        ClientTickEvents.END_CLIENT_TICK.register(Subtitles::tick);
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, DenchikMod.id("subtitles"),
                (graphics, delta) -> Subtitles.draw(graphics));

        DenchikEntity.menuOpener = name -> Minecraft.getInstance().gui.setScreen(new RequestScreen(name));
    }
}
