package com.denchik.client;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import javax.sound.sampled.AudioFormat;

import com.denchik.DenchikMod;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.JOrbisAudioStream;

/** Свой голос из файла config/denchik: OGG Vorbis или WAV. */
public final class CustomVoice {
    private CustomVoice() {}

    private static VoiceData data;
    private static String status = "родной голос";

    /** null, если играет родной голос. */
    public static VoiceData data() {
        return data;
    }

    public static String status() {
        return status;
    }

    public static void load(String name) {
        data = null;
        status = "родной голос";
        if (name.isEmpty()) return;
        try {
            Path file = Settings.folder().resolve(name);
            if (!Files.isRegularFile(file)) throw new IOException("нет файла " + file);
            if (Files.size(file) > VoiceData.MAX_BYTES) throw new IOException("файл слишком большой");
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".ogg")) {
                data = ogg(file);
            } else if (lower.endsWith(".wav")) {
                data = VoiceData.wav(file);
            } else {
                throw new IOException("нужен файл .ogg или .wav (mp3 не подходит)");
            }
            status = "свой голос: " + name;
        } catch (IOException | RuntimeException e) {
            status = "голос не загружен: " + e.getMessage();
            DenchikMod.LOGGER.warn(status);
            Subtitles.add(status);
        }
    }

    private static VoiceData ogg(Path file) throws IOException {
        try (InputStream input = new BufferedInputStream(Files.newInputStream(file));
                JOrbisAudioStream stream = new JOrbisAudioStream(input)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            while (true) {
                ByteBuffer block = stream.read(16384);
                if (!block.hasRemaining()) break;
                byte[] bytes = new byte[block.remaining()];
                block.get(bytes);
                out.write(bytes);
                if (out.size() > VoiceData.MAX_BYTES) throw new IOException("звук длиннее минуты");
            }
            return VoiceData.checked(stream.getFormat(), out.toByteArray());
        }
    }

    /** Поток для звукового движка игры: проигрывает звук по кругу. */
    static AudioStream stream(VoiceData voice, boolean loop) {
        return new AudioStream() {
            private int position;

            @Override
            public AudioFormat getFormat() {
                return voice.format();
            }

            @Override
            public ByteBuffer read(int size) {
                byte[] pcm = voice.pcm();
                int frame = voice.format().getFrameSize();
                int wanted = Math.max(frame, size - size % frame);
                ByteBuffer buffer = ByteBuffer.allocateDirect(wanted).order(ByteOrder.nativeOrder());
                while (buffer.hasRemaining()) {
                    if (position >= pcm.length) {
                        if (!loop) break;
                        position = 0;
                    }
                    int part = Math.min(buffer.remaining(), pcm.length - position);
                    buffer.put(pcm, position, part);
                    position += part;
                }
                buffer.flip();
                return buffer;
            }

            @Override
            public void close() {
            }
        };
    }
}
