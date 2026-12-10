package com.github.mczjuops.mczjugamecore.utils;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class VoiceAudioSource {
    private static final int SAMPLE_RATE = 48_000;
    private static final int MAX_SAMPLES = 60 * SAMPLE_RATE;
    private static final int MAX_PCM_BYTES = MAX_SAMPLES * Short.BYTES;
    private static final int MAX_WAV_BYTES = MAX_PCM_BYTES + 64 * 1024;
    private static final int HTTP_TIMEOUT_MILLIS = 5_000;
    private static final int RIFF = 0x52494646;
    private static final int WAVE = 0x57415645;

    private VoiceAudioSource() {
    }

    static short[] readUrl(URI uri) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(HTTP_TIMEOUT_MILLIS);
        connection.setReadTimeout(HTTP_TIMEOUT_MILLIS);
        connection.setUseCaches(false);
        try {
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) throw new IOException("音频下载失败，HTTP " + status);
            if (connection.getContentLengthLong() > MAX_WAV_BYTES) throw new IOException("WAV 文件过大");
            return readWav(connection.getInputStream());
        } finally {
            connection.disconnect();
        }
    }

    static short[] readWav(InputStream source) throws IOException {
        byte[] bytes;
        try (source) {
            bytes = source.readNBytes(MAX_WAV_BYTES + 1);
        }
        if (bytes.length > MAX_WAV_BYTES) throw new IOException("WAV 文件过大");

        ByteBuffer header = ByteBuffer.wrap(bytes);
        if (bytes.length < 12 || header.getInt(0) != RIFF || header.getInt(8) != WAVE) {
            throw new IOException("音频必须为 RIFF/WAVE 文件");
        }
        long riffSize = Integer.toUnsignedLong(header.order(ByteOrder.LITTLE_ENDIAN).getInt(4));
        if (riffSize < 4 || riffSize + 8 > bytes.length) throw new IOException("WAV 文件不完整");

        try (var wav = AudioSystem.getAudioInputStream(new ByteArrayInputStream(bytes, 0, (int) riffSize + 8))) {
            AudioFormat format = wav.getFormat();
            if (!AudioFormat.Encoding.PCM_SIGNED.equals(format.getEncoding()) || format.getSampleRate() != SAMPLE_RATE
                    || format.getSampleSizeInBits() != 16 || format.getChannels() != 1
                    || format.getFrameSize() != Short.BYTES || format.isBigEndian()) {
                throw new IOException("WAV 音频必须为 48 kHz、16 位有符号、单声道 PCM");
            }
            long frames = wav.getFrameLength();
            if (frames <= 0 || frames > MAX_SAMPLES) throw new IOException("WAV 音频时长必须大于 0 且不超过 60 秒");

            int expectedBytes = (int) frames * Short.BYTES;
            byte[] pcm = wav.readNBytes(expectedBytes);
            if (pcm.length != expectedBytes) throw new IOException("WAV PCM 数据不完整");
            short[] samples = new short[(int) frames];
            ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
            return samples;
        } catch (UnsupportedAudioFileException e) {
            throw new IOException("无法解码 WAV 音频", e);
        }
    }
}
