package com.denchik.client;

import com.denchik.AiClient;
import com.denchik.DenchikMod;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Экран настроек нейросети (Mod Menu, затем Дэнчик). */
public final class ConfigScreen {
    private ConfigScreen() {}

    public static Screen create(Screen parent) {
        AiClient ai = DenchikMod.AI;
        ai.load();
        String[] values = {ai.apiKey(), ai.url(), ai.model()};

        ConfigBuilder builder = ConfigBuilder.create()
                .setParentScreen(parent)
                .setTitle(Component.literal("Дэнчик: настройки"));
        ConfigEntryBuilder entries = builder.entryBuilder();
        ConfigCategory category = builder.getOrCreateCategory(Component.literal("Нейросеть"));

        category.addEntry(entries.startTextDescription(Component.literal(
                "Ключ хранится в config/denchik.json. Не показывайте его на стримах и скриншотах.")).build());
        category.addEntry(entries.startStrField(Component.literal("API-ключ"), values[0])
                .setDefaultValue("")
                .setTooltip(Component.literal("Ключ Groq: console.groq.com/keys. Пусто: готовые реплики"))
                .setSaveConsumer(value -> values[0] = value)
                .build());
        category.addEntry(entries.startStrField(Component.literal("Модель"), values[2])
                .setDefaultValue(AiClient.defaultModel())
                .setSaveConsumer(value -> values[2] = value)
                .build());
        category.addEntry(entries.startStrField(Component.literal("Адрес API"), values[1])
                .setDefaultValue(AiClient.defaultUrl())
                .setTooltip(Component.literal("Любой сервис с API формата OpenAI"))
                .setSaveConsumer(value -> values[1] = value)
                .build());

        builder.setSavingRunnable(() -> {
            String error = ai.save(values[0], values[1], values[2]);
            if (error != null) DenchikMod.LOGGER.warn(error);
        });
        return builder.build();
    }
}
