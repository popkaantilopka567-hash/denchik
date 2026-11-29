package com.denchik.client;

import com.denchik.DenchikEntity;
import com.denchik.DenchikMod;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;

public class DenchikRenderer extends HumanoidMobRenderer<DenchikEntity, AvatarRenderState, PlayerModel> {
    private static final Identifier SKIN = DenchikMod.id("textures/entity/denchik.png");

    public DenchikRenderer(EntityRendererProvider.Context context) {
        // true = тонкие руки (тип модели Alex)
        super(context, new PlayerModel(context.bakeLayer(ModelLayers.PLAYER_SLIM), true), 0.5f);
    }

    @Override
    public AvatarRenderState createRenderState() {
        return new AvatarRenderState();
    }

    @Override
    public Identifier getTextureLocation(AvatarRenderState state) {
        return SKIN;
    }
}
