package com.denchik.client;

import com.denchik.DenchikEntity;
import com.denchik.DenchikMod;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.resources.Identifier;

/**
 * Важно: здесь нельзя использовать AvatarRenderState и PlayerModel. Такие объекты игра
 * отдаёт стандартному рендеру игрока, и вместо нашего скина рисуется Стив.
 */
public class DenchikRenderer
        extends HumanoidMobRenderer<DenchikEntity, HumanoidRenderState, HumanoidModel<HumanoidRenderState>> {
    private static final Identifier SKIN = DenchikMod.id("textures/entity/denchik.png");

    public DenchikRenderer(EntityRendererProvider.Context context) {
        // сетка игрока с тонкими руками (тип Alex)
        super(context, new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_SLIM)), 0.5f);
    }

    @Override
    public HumanoidRenderState createRenderState() {
        return new HumanoidRenderState();
    }

    @Override
    public Identifier getTextureLocation(HumanoidRenderState state) {
        return SKIN;
    }
}
