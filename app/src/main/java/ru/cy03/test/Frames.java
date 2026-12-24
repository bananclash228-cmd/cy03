package ru.cy03.test;

import java.util.Arrays;

/** Protocol framing: commands AB55 / AC55, photo chunks 5258 ... 5852. */
final class Frames {
    interface Handler { void frame(int cmd, byte[] payload); }

    static byte[] command(int cmd, int... payload) {
        int len = payload.length + 2;
        byte[] f = new byte[4 + len];
        f[0] = (byte) 0xAB;
        f[1] = 0x55;
        f[2] = (byte) (len >> 8);
        f[3] = (byte) len;
        f[4] = (byte) cmd;
        int crc = cmd;
        for (int i = 0; i < payload.length; i++) {
            f[5 + i] = (byte) payload[i];
            crc += payload[i];
        }
        f[f.length - 1] = (byte) crc;
        return f;
    }

    /** Accumulates notification bytes: one frame may arrive in several pieces. */
    static final class Reader {
        private final int first, second, footer;
        private byte[] buf = new byte[0];

        Reader(int first, int second, int footer) {
            this.first = first;
            this.second = second;
            this.footer = footer;
        }

        void clear() { buf = new byte[0]; }

        void add(byte[] data, Handler h) {
            byte[] all = Arrays.copyOf(buf, buf.length + data.length);
            System.arraycopy(data, 0, all, buf.length, data.length);
            int i = 0;
            while (i + 4 <= all.length) {
                if ((all[i] & 0xFF) != first || (all[i + 1] & 0xFF) != second) { i++; continue; }
                int len = ((all[i + 2] & 0xFF) << 8) | (all[i + 3] & 0xFF);
                if (len < 2 || len > 4096) { i += 2; continue; }
                int total = 4 + len + footer;
                if (i + total > all.length) break;
                h.frame(all[i + 4] & 0xFF, Arrays.copyOfRange(all, i + 5, i + 4 + len - 1));
                i += total;
            }
            buf = Arrays.copyOfRange(all, i, all.length);
        }
    }
}
