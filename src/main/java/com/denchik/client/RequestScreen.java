package com.denchik.client;

import com.denchik.Request;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Меню просьб: открывается ПКМ по Дэнчику пустой рукой. */
public class RequestScreen extends Screen {
    private static final int BUTTON_WIDTH = 110;

    public RequestScreen() {
        super(Component.literal("Чё надо?"));
    }

    private int top() {
        return this.height / 2 - 60;
    }

    @Override
    protected void init() {
        Request[] requests = Request.values();
        for (int i = 0; i < requests.length; i++) {
            Request request = requests[i];
            int x = this.width / 2 - BUTTON_WIDTH - 3 + (i % 2) * (BUTTON_WIDTH + 6);
            int y = top() + 24 + (i / 2) * 24;
            addRenderableWidget(Button.builder(Component.literal(request.label), button -> {
                this.minecraft.gui.setScreen(null);
                if (this.minecraft.player != null) {
                    this.minecraft.player.connection.sendCommand("denchik ask " + request.command());
                }
            }).bounds(x, y, BUTTON_WIDTH, 20).build());
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        int left = this.width / 2 - BUTTON_WIDTH - 13;
        int right = this.width / 2 + BUTTON_WIDTH + 13;
        graphics.fill(left, top(), right, top() + 124, 0xB0101010);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        String title = "Дэнчик: чё надо?";
        graphics.text(this.font, title, (this.width - this.font.width(title)) / 2, top() + 8, 0xFFFFD54A, true);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
