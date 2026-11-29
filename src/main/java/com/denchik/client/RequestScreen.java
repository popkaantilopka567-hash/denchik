package com.denchik.client;

import com.denchik.Request;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Меню просьб: открывается ПКМ по Дэнчику пустой рукой. */
public class RequestScreen extends Screen {
    private static final int COLUMNS = 4;
    private static final int BUTTON_WIDTH = 72;
    private static final int BUTTON_HEIGHT = 16;
    private static final int GAP = 3;
    private static final int GRID_WIDTH = COLUMNS * BUTTON_WIDTH + (COLUMNS - 1) * GAP;

    public RequestScreen() {
        super(Component.literal("Чё надо?"));
    }

    private int panelHeight() {
        int rows = (Request.values().length + COLUMNS - 1) / COLUMNS;
        return 18 + rows * (BUTTON_HEIGHT + GAP) + 2;
    }

    private int top() {
        return (this.height - panelHeight()) / 2;
    }

    @Override
    protected void init() {
        Request[] requests = Request.values();
        for (int i = 0; i < requests.length; i++) {
            Request request = requests[i];
            int x = (this.width - GRID_WIDTH) / 2 + (i % COLUMNS) * (BUTTON_WIDTH + GAP);
            int y = top() + 18 + (i / COLUMNS) * (BUTTON_HEIGHT + GAP);
            addRenderableWidget(Button.builder(Component.literal(request.label), button -> {
                this.minecraft.gui.setScreen(null);
                if (this.minecraft.player != null) {
                    this.minecraft.player.connection.sendCommand("denchik ask " + request.command());
                }
            }).bounds(x, y, BUTTON_WIDTH, BUTTON_HEIGHT).build());
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        int left = (this.width - GRID_WIDTH) / 2 - 5;
        graphics.fill(left, top(), left + GRID_WIDTH + 10, top() + panelHeight(), 0xB0101010);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        String title = "Дэнчик: чё надо?";
        graphics.text(this.font, title, (this.width - this.font.width(title)) / 2, top() + 5, 0xFFFFD54A, true);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
