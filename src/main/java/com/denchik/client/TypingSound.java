package com.denchik.client;

import java.util.concurrent.ThreadLocalRandom;

import com.denchik.DenchikMod;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

/** Голос Дэнчика: повторяется, пока печатается текст. */
public class TypingSound extends AbstractTickableSoundInstance {
    public TypingSound() {
        super(SoundEvent.createVariableRangeEvent(DenchikMod.id("voice")), SoundSource.VOICE,
                SoundInstance.createUnseededRandom());
        this.looping = true;
        this.delay = 0;
        this.relative = true;
        this.attenuation = SoundInstance.Attenuation.NONE;
        this.volume = 0.35f;
        // у каждого сообщения своя скорость и тон: от x0.8 до x1.2
        this.pitch = ThreadLocalRandom.current().nextFloat(0.8f, 1.2f);
    }

    @Override
    public void tick() {
    }
}
