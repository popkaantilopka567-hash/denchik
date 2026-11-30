package com.denchik.client;

import java.util.ArrayList;
import java.util.List;

import com.denchik.DenchikMod;
import com.denchik.Personas;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import me.shedaniel.clothconfig2.impl.builders.SubCategoryBuilder;
import net.minecraft.network.chat.Component;

/** Вкладка «Персоны»: выбрать, изменить, удалить или придумать нового персонажа. */
final class PersonaPage {
    private final ConfigEntryBuilder entries;
    private final List<Personas.Persona> list = DenchikMod.PERSONAS.list();
    private final List<Personas.Persona> removed = new ArrayList<>();
    private final Personas.Persona created = new Personas.Persona();
    private String active = DenchikMod.PERSONAS.activeId();
    private boolean selectCreated = true;

    PersonaPage(ConfigBuilder builder, ConfigEntryBuilder entries) {
        this.entries = entries;
        ConfigCategory page = builder.getOrCreateCategory(Component.literal("Персоны"));
        page.addEntry(entries.startTextDescription(Component.literal(
                "Свой персонаж вместо Дэнчика. После изменений нажмите «Сохранить». "
                        + "Характер работает только с API-ключом.")).build());

        List<String> ids = new ArrayList<>();
        ids.add("");
        list.forEach(persona -> ids.add(persona.id));
        page.addEntry(entries.startSelector(Component.literal("Сейчас с вами"), ids.toArray(new String[0]), active)
                .setDefaultValue("")
                .setNameProvider(id -> Component.literal(name(id)))
                .setSaveConsumer(value -> active = value)
                .build());

        SubCategoryBuilder fresh = entries.startSubCategory(Component.literal("+ Новая персона"));
        fields(fresh, created);
        fresh.add(entries.startBooleanToggle(Component.literal("Сразу выбрать"), true)
                .setDefaultValue(true)
                .setSaveConsumer(value -> selectCreated = value)
                .build());
        page.addEntry(fresh.build());

        for (Personas.Persona persona : list) {
            SubCategoryBuilder sub = entries.startSubCategory(Component.literal(persona.name));
            fields(sub, persona);
            sub.add(entries.startBooleanToggle(Component.literal("Удалить персону"), false)
                    .setDefaultValue(false)
                    .setSaveConsumer(value -> {
                        if (value) removed.add(persona);
                    })
                    .build());
            page.addEntry(sub.build());
        }
    }

    private String name(String id) {
        for (Personas.Persona persona : list) {
            if (persona.id.equals(id)) return persona.name;
        }
        return Personas.DEFAULT_NAME;
    }

    private void fields(SubCategoryBuilder sub, Personas.Persona persona) {
        sub.add(entries.startStrField(Component.literal("Имя"), persona.name)
                .setDefaultValue("")
                .setSaveConsumer(value -> {
                    // пустое имя не стирает персону: для этого есть переключатель удаления
                    if (!value.isBlank()) persona.name = value;
                })
                .build());
        sub.add(entries.startStrList(Component.literal("Характер (по мысли на строку)"), persona.character)
                .setDefaultValue(new ArrayList<>())
                .setTooltip(Component.literal("Кто он, как говорит, что любит, как относится к игроку"))
                .setSaveConsumer(value -> persona.character = new ArrayList<>(value))
                .build());
        sub.add(entries.startStrField(Component.literal("Скин по нику"), persona.skinNick)
                .setDefaultValue("")
                .setTooltip(Component.literal("Пусто: скин из вкладки «Вид и звук»"))
                .setSaveConsumer(value -> persona.skinNick = value)
                .build());
        sub.add(entries.startStrField(Component.literal("Файл голоса"), persona.voiceFile)
                .setDefaultValue("")
                .setTooltip(Component.literal(".ogg или .wav из config/denchik. Пусто: голос из вкладки «Вид и звук»"))
                .setSaveConsumer(value -> persona.voiceFile = value)
                .build());
    }

    /** Вызывается после того, как все поля отдали значения. */
    void save() {
        List<Personas.Persona> result = new ArrayList<>(list);
        result.removeAll(removed);
        String chosen = active;
        if (!created.name.isBlank()) {
            created.id = Personas.newId();
            result.add(created);
            if (selectCreated) chosen = created.id;
        }
        String error = DenchikMod.PERSONAS.save(result, chosen);
        if (error != null) DenchikMod.LOGGER.warn(error);
    }
}
