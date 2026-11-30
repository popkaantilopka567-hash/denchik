package com.denchik.client;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;

import com.denchik.DenchikMod;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

/** Голос Дэнчика: повторяется, пока печатается текст. */
public class TypingSound extends AbstractTickableSoundInstance {
    /** Свой голос на момент создания звука; null означает родной. */
    private final VoiceData custom;

    public TypingSound() {
        this(CustomVoice.data());
    }

    private TypingSound(VoiceData custom) {
        // voice_custom объявлен потоковым: только такие звуки игра берёт из getAudioStream
        super(SoundEvent.createVariableRangeEvent(DenchikMod.id(custom == null ? "voice" : "voice_custom")),
                SoundSource.VOICE, SoundInstance.createUnseededRandom());
        this.custom = custom;
        this.looping = true;
        this.delay = 0;
        this.relative = true;
        this.attenuation = SoundInstance.Attenuation.NONE;
        this.volume = Settings.get().volume / 100.0f;
        // у каждого сообщения своя скорость и тон: от x0.8 до x1.2
        this.pitch = ThreadLocalRandom.current().nextFloat(0.8f, 1.2f);
    }

    /** Метод из Fabric API: откуда брать звук для потокового воспроизведения. */
    @Override
    public CompletableFuture<AudioStream> getAudioStream(SoundBufferLibrary loader, Identifier id,
            boolean repeatInstantly) {
        if (custom == null) return super.getAudioStream(loader, id, repeatInstantly);
        return CompletableFuture.completedFuture(CustomVoice.stream(custom, repeatInstantly));
    }

    @Override
    public void tick() {
    }
}
