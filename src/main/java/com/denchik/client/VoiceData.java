package com.denchik.client;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;

/** Готовый к проигрыванию звук: 16 бит, моно или стерео. Чистая Java. */
public record VoiceData(AudioFormat format, byte[] pcm) {
    /** Не больше минуты стерео 48 кГц. */
    public static final int MAX_BYTES = 48_000 * 4 * 60;

    public static VoiceData wav(Path file) throws IOException {
        try (InputStream raw = new BufferedInputStream(Files.newInputStream(file));
                AudioInputStream source = AudioSystem.getAudioInputStream(raw)) {
            AudioFormat from = source.getFormat();
            int channels = from.getChannels();
            if (channels < 1 || channels > 2) throw new IOException("нужен моно или стерео звук");
            AudioFormat to = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, from.getSampleRate(), 16,
                    channels, channels * 2, from.getSampleRate(), false);
            try (AudioInputStream converted = AudioSystem.getAudioInputStream(to, source)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] block = new byte[8192];
                for (int read; (read = converted.read(block)) >= 0; ) {
                    out.write(block, 0, read);
                    if (out.size() > MAX_BYTES) throw new IOException("звук длиннее минуты");
                }
                return checked(to, out.toByteArray());
            }
        } catch (UnsupportedAudioFileException | IllegalArgumentException e) {
            throw new IOException("такой формат WAV не читается, сохраните как PCM 16 бит");
        }
    }

    static VoiceData checked(AudioFormat format, byte[] pcm) throws IOException {
        if (pcm.length < format.getFrameSize() * 100) throw new IOException("в файле нет звука");
        return new VoiceData(format, pcm);
    }
}
