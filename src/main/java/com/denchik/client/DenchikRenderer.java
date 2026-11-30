package com.denchik.client;

import com.denchik.DenchikEntity;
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
    private final HumanoidModel<HumanoidRenderState> slim;
    private final HumanoidModel<HumanoidRenderState> wide;

    public DenchikRenderer(EntityRendererProvider.Context context) {
        // сетка игрока с тонкими руками (тип Alex)
        super(context, new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_SLIM)), 0.5f);
        this.slim = this.model;
        // обычные руки: для чужих скинов типа Steve
        this.wide = new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER));
    }

    @Override
    public HumanoidRenderState createRenderState() {
        return new HumanoidRenderState();
    }

    @Override
    public void extractRenderState(DenchikEntity entity, HumanoidRenderState state, float partialTicks) {
        super.extractRenderState(entity, state, partialTicks);
        // скин у всех Дэнчиков один, поэтому модель можно менять прямо здесь
        this.model = Skins.slim() ? slim : wide;
        // без сознания: лежит на боку, как в конце анимации смерти
        if (entity.isDowned()) state.deathTime = 20.0f;
    }

    @Override
    public Identifier getTextureLocation(HumanoidRenderState state) {
        return Skins.texture();
    }
}
