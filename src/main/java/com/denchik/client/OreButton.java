package com.denchik.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Плоская объёмная кнопка в стиле Ore UI. */
public class OreButton extends AbstractWidget {
    /** Цвета: лицевая сторона, при наведении, светлая кромка, нижняя грань, текст. */
    public enum Style {
        LIGHT(0xFFD0D1D4, 0xFFF4F6F9, 0xFFECEDEF, 0xFF58585A, 0xFF1E1E1F),
        GREEN(0xFF3C8527, 0xFF52A535, 0xFF6CB255, 0xFF1D4D13, 0xFFFFFFFF),
        HEADER(0xFF48494A, 0xFF5A5B5C, 0xFF6D6D6E, 0xFF313233, 0xFFFFFFFF);

        final int face;
        final int hover;
        final int edge;
        final int bottom;
        final int text;

        Style(int face, int hover, int edge, int bottom, int text) {
            this.face = face;
            this.hover = hover;
            this.edge = edge;
            this.bottom = bottom;
            this.text = text;
        }
    }

    public static final int OUTLINE = 0xFF1E1E1F;

    private final Style style;
    private final Runnable action;

    public OreButton(int x, int y, int width, int height, String label, Style style, Runnable action) {
        super(x, y, width, height, Component.literal(label));
        this.style = style;
        this.action = action;
    }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        int x = getX();
        int y = getY();
        int right = x + this.width;
        int bottom = y + this.height;
        boolean hovered = isHovered();

        // белая рамка у кнопки под курсором
        if (hovered) graphics.fill(x - 1, y - 1, right + 1, bottom + 1, 0xFFFFFFFF);
        graphics.fill(x, y, right, bottom, OUTLINE);
        graphics.fill(x + 1, y + 1, right - 1, bottom - 1, style.bottom);
        graphics.fill(x + 1, y + 1, right - 1, bottom - 3, style.edge);
        graphics.fill(x + 2, y + 2, right - 2, bottom - 4, hovered ? style.hover : style.face);

        Font font = Minecraft.getInstance().font;
        String label = getMessage().getString();
        graphics.text(font, label, x + (this.width - font.width(label) + 1) / 2, y + (this.height - 10) / 2,
                style.text, style != Style.LIGHT);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (!this.active || !this.visible || !isHovered()) return false;
        playDownSound(Minecraft.getInstance().getSoundManager());
        action.run();
        return true;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
    }
}
