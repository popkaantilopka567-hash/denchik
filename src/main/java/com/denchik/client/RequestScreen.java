package com.denchik.client;

import com.denchik.Request;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Меню просьб в стиле Ore UI: открывается ПКМ по Дэнчику пустой рукой. */
public class RequestScreen extends Screen {
    private static final int COLUMNS = 4;
    private static final int BUTTON_WIDTH = 70;
    private static final int BUTTON_HEIGHT = 18;
    private static final int GAP = 3;
    private static final int PADDING = 6;
    private static final int WIDTH = COLUMNS * BUTTON_WIDTH + (COLUMNS - 1) * GAP + PADDING * 2;
    private static final int HEADER = 22;
    private static final int TAG = 15;

    /** Разделы меню: название, цвет метки, первая и последняя просьба. */
    private record Section(String title, int color, Request first, Request last) {
        int rows() {
            return (last.ordinal() - first.ordinal() + COLUMNS) / COLUMNS;
        }

        int height() {
            return TAG + rows() * (BUTTON_HEIGHT + GAP) + 3;
        }
    }

    private static final Section[] SECTIONS = {
            new Section("Дела", 0xFF6CC349, Request.BREAK, Request.INFO),
            new Section("Общение", 0xFF8CB3FF, Request.HELLO, Request.ADVICE),
            new Section("Камень, ножницы, бумага", 0xFFFFE866, Request.ROCK, Request.PAPER),
    };

    public RequestScreen(String name) {
        super(Component.literal(name));
    }

    private static int panelHeight() {
        int height = HEADER;
        for (Section section : SECTIONS) height += section.height();
        return height;
    }

    private int left() {
        return (this.width - WIDTH) / 2;
    }

    private int top() {
        return (this.height - panelHeight()) / 2;
    }

    @Override
    protected void init() {
        addRenderableWidget(new OreButton(left() + WIDTH - 20, top() + 3, 16, 16, "X",
                OreButton.Style.HEADER, () -> this.minecraft.gui.setScreen(null)));

        Request[] requests = Request.values();
        int y = top() + HEADER;
        for (Section section : SECTIONS) {
            for (int i = section.first().ordinal(); i <= section.last().ordinal(); i++) {
                Request request = requests[i];
                int index = i - section.first().ordinal();
                int x = left() + PADDING + (index % COLUMNS) * (BUTTON_WIDTH + GAP);
                int buttonY = y + TAG + (index / COLUMNS) * (BUTTON_HEIGHT + GAP);
                OreButton.Style style = request == Request.FOLLOW || request == Request.GUARD
                        ? OreButton.Style.GREEN : OreButton.Style.LIGHT;
                addRenderableWidget(new OreButton(x, buttonY, BUTTON_WIDTH, BUTTON_HEIGHT, request.label, style,
                        () -> choose(request)));
            }
            y += section.height();
        }
    }

    private void choose(Request request) {
        this.minecraft.gui.setScreen(null);
        if (this.minecraft.player != null) {
            this.minecraft.player.connection.sendCommand("denchik ask " + request.command());
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        int x = left();
        int y = top();
        int right = x + WIDTH;

        graphics.fill(x - 2, y - 2, right + 2, y + panelHeight() + 2, OreButton.OUTLINE);
        // шапка
        graphics.fill(x, y, right, y + HEADER - 2, 0xFF6D6D6E);
        graphics.fill(x + 1, y + 1, right - 1, y + HEADER - 2, 0xFF48494A);
        graphics.fill(x, y + HEADER - 2, right, y + HEADER, OreButton.OUTLINE);
        // разделы чередуются по тону
        int sectionY = y + HEADER;
        for (int i = 0; i < SECTIONS.length; i++) {
            int bottom = sectionY + SECTIONS[i].height();
            graphics.fill(x, sectionY, right, bottom, i % 2 == 0 ? 0xFF313233 : 0xFF48494A);
            graphics.fill(x, sectionY, right, sectionY + 1, i % 2 == 0 ? 0xFF454647 : 0xFF5A5B5C);
            graphics.fill(x, bottom - 1, right, bottom, OreButton.OUTLINE);
            // цветная метка раздела
            String title = SECTIONS[i].title();
            graphics.fill(x + PADDING, sectionY + 3, x + PADDING + this.font.width(title) + 6, sectionY + 13,
                    SECTIONS[i].color());
            graphics.text(this.font, title, x + PADDING + 3, sectionY + 4, OreButton.OUTLINE, false);
            sectionY = bottom;
        }

        String title = getTitle().getString();
        graphics.text(this.font, title, (this.width - this.font.width(title)) / 2, y + 6, 0xFFFFFFFF, true);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
