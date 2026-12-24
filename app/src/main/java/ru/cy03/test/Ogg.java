package ru.cy03.test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/** Puts raw Opus packets (16 kHz mono, 20 ms each) into an Ogg file Android can play. */
final class Ogg {
    static void write(OutputStream out, List<byte[]> packets) throws IOException {
        ByteBuffer head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN);
        head.put("OpusHead".getBytes("US-ASCII")).put((byte) 1).put((byte) 1)
            .putShort((short) 312).putInt(16000).putShort((short) 0).put((byte) 0);
        page(out, head.array(), 2, 0, 0);

        ByteBuffer tags = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
        tags.put("OpusTags".getBytes("US-ASCII")).putInt(4).put("cy03".getBytes("US-ASCII")).putInt(0);
        page(out, tags.array(), 0, 0, 1);

        long granule = 0;
        for (int i = 0; i < packets.size(); i++) {
            granule += 960; // 20 ms at 48 kHz
            page(out, packets.get(i), i == packets.size() - 1 ? 4 : 0, granule, i + 2);
        }
    }

    private static void page(OutputStream out, byte[] data, int type, long granule, int seq)
            throws IOException {
        int segments = data.length / 255 + 1;
        ByteBuffer b = ByteBuffer.allocate(27 + segments + data.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put("OggS".getBytes("US-ASCII")).put((byte) 0).put((byte) type)
         .putLong(granule).putInt(0x43593033).putInt(seq).putInt(0).put((byte) segments);
        for (int i = 0; i < segments - 1; i++) b.put((byte) 255);
        b.put((byte) (data.length % 255)).put(data);
        byte[] bytes = b.array();
        b.putInt(22, crc(bytes));
        out.write(bytes);
    }

    private static int crc(byte[] data) {
        int c = 0;
        for (byte x : data) {
            c ^= (x & 0xFF) << 24;
            for (int i = 0; i < 8; i++) c = (c & 0x80000000) != 0 ? (c << 1) ^ 0x04c11db7 : c << 1;
        }
        return c;
    }
}
