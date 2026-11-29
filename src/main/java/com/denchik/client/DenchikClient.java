package com.denchik.client;

import com.denchik.DenchikEntity;
import com.denchik.DenchikMod;
import com.denchik.SubtitlePayload;
import net.fabricmc.api.ClientModInitializer;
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

        ClientPlayNetworking.registerGlobalReceiver(SubtitlePayload.TYPE, (payload, context) ->
                context.client().execute(() -> Subtitles.add(payload.text())));
        ClientTickEvents.END_CLIENT_TICK.register(Subtitles::tick);
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, DenchikMod.id("subtitles"),
                (graphics, delta) -> Subtitles.draw(graphics));

        DenchikEntity.menuOpener = () -> Minecraft.getInstance().gui.setScreen(new RequestScreen());
    }
}
