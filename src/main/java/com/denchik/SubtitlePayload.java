package com.denchik;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Реплика, которую сервер отправляет клиенту для показа в субтитрах. */
public record SubtitlePayload(String name, String text) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<SubtitlePayload> TYPE =
            new CustomPacketPayload.Type<>(DenchikMod.id("subtitle"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SubtitlePayload> CODEC =
            StreamCodec.composite(ByteBufCodecs.STRING_UTF8, SubtitlePayload::name,
                    ByteBufCodecs.STRING_UTF8, SubtitlePayload::text, SubtitlePayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
