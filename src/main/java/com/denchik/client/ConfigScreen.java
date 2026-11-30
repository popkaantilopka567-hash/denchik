package com.denchik.client;

import com.denchik.AiClient;
import com.denchik.DenchikMod;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Экран настроек мода (Mod Menu, затем Дэнчик). */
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
        ClientSettings settings = Settings.get();
        PersonaPage personas = new PersonaPage(builder, entries);
        ConfigCategory look = builder.getOrCreateCategory(Component.literal("Вид и звук"));

        look.addEntry(entries.startTextDescription(Component.literal("Сейчас: " + Skins.status())).build());
        look.addEntry(entries.startStrField(Component.literal("Скин по нику"), settings.skinNick)
                .setDefaultValue("")
                .setTooltip(Component.literal("Ник лицензионного аккаунта Minecraft. Пусто: родной скин"))
                .setSaveConsumer(value -> settings.skinNick = value)
                .build());
        look.addEntry(entries.startTextDescription(Component.literal("Сейчас: " + CustomVoice.status()
                + ". Свой файл .ogg или .wav положите в папку config/denchik и впишите его имя.")).build());
        look.addEntry(entries.startStrField(Component.literal("Файл голоса"), settings.voiceFile)
                .setDefaultValue("")
                .setTooltip(Component.literal("Например: voice.ogg. Пусто: родной голос"))
                .setSaveConsumer(value -> settings.voiceFile = value)
                .build());
        look.addEntry(entries.startIntSlider(Component.literal("Громкость голоса"), settings.volume, 0, 100)
                .setDefaultValue(35)
                .setTextGetter(value -> Component.literal(value + "%"))
                .setSaveConsumer(value -> settings.volume = value)
                .build());
        look.addEntry(entries.startIntSlider(Component.literal("Размер субтитров"), settings.subtitleSize, 50, 200)
                .setDefaultValue(100)
                .setTextGetter(value -> Component.literal(value + "%"))
                .setSaveConsumer(value -> settings.subtitleSize = value)
                .build());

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
            personas.save();
            String error = ai.save(values[0], values[1], values[2]);
            if (error != null) DenchikMod.LOGGER.warn(error);
            Settings.saveAndApply();
        });
        return builder.build();
    }
}
