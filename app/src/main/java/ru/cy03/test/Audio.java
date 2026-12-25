package ru.cy03.test;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Ogg/Opus from the glasses -> louder 16 kHz mono WAV for Gemma and for playback. */
final class Audio {
    static byte[] toWav(File ogg) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        int rate = 48000;
        try {
            extractor.setDataSource(ogg.getAbsolutePath());
            MediaFormat format = extractor.getTrackFormat(0);
            extractor.selectTrack(0);
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            codec.configure(format, null, null, 0);
            codec.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            long deadline = System.currentTimeMillis() + 15000;
            while (System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    int in = codec.dequeueInputBuffer(10000);
                    if (in >= 0) {
                        int n = extractor.readSampleData(codec.getInputBuffer(in), 0);
                        if (n < 0) {
                            codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(in, 0, n, extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                int out = codec.dequeueOutputBuffer(info, 10000);
                if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = codec.getOutputFormat().getInteger(MediaFormat.KEY_SAMPLE_RATE);
                } else if (out >= 0) {
                    byte[] chunk = new byte[info.size];
                    ByteBuffer b = codec.getOutputBuffer(out);
                    b.position(info.offset);
                    b.get(chunk);
                    pcm.write(chunk);
                    codec.releaseOutputBuffer(out, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
        } finally {
            if (codec != null) codec.release();
            extractor.release();
        }

        ByteBuffer in = ByteBuffer.wrap(pcm.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
        int step = Math.max(1, rate / 16000);
        short[] samples = new short[in.remaining() / 2 / step];
        for (int i = 0; i < samples.length; i++) {
            int sum = 0;
            for (int j = 0; j < step; j++) sum += in.getShort();
            samples[i] = (short) (sum / step);
        }
        // A single click (the glasses' own beep, a knock) must not keep the speech quiet,
        // so the level is taken without the loudest half percent.
        int[] levels = new int[samples.length];
        for (int i = 0; i < samples.length; i++) levels[i] = Math.abs((int) samples[i]);
        java.util.Arrays.sort(levels);
        int peak = levels.length == 0 ? 1 : Math.max(1, levels[(int) ((levels.length - 1) * 0.995)]);
        // Raise the quiet microphone, but do not amplify pure noise without limit.
        float gain = Math.min(20f, 29000f / peak);

        int size = samples.length * 2;
        ByteBuffer wav = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes("US-ASCII")).putInt(36 + size).put("WAVEfmt ".getBytes("US-ASCII"))
           .putInt(16).putShort((short) 1).putShort((short) 1).putInt(16000).putInt(32000)
           .putShort((short) 2).putShort((short) 16).put("data".getBytes("US-ASCII")).putInt(size);
        for (short s : samples) wav.putShort((short) Math.max(-32768, Math.min(32767, Math.round(s * gain))));
        return wav.array();
    }
}
