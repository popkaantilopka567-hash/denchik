package com.denchik.client;

import com.denchik.DenchikMod;
import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.renderer.entity.EntityRenderers;

public class DenchikClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        EntityRenderers.register(DenchikMod.DENCHIK, DenchikRenderer::new);
    }
}
