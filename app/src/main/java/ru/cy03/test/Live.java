package ru.cy03.test;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The camera picture of the glasses: RTSP over their own Wi-Fi, H.264 decoded onto a surface. */
final class Live {
    interface Listener {
        void state(String text);
        void size(int width, int height);
        void note(String text);
    }

    private static final String[] HOSTS = {"192.168.169.1", "192.168.49.207"};
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ConnectivityManager manager;
    private final Surface surface;
    private final Listener listener;
    private ConnectivityManager.NetworkCallback callback;
    private volatile boolean stopped;
    private volatile Socket socket;
    private boolean started;

    // Used by the reading thread only.
    private MediaCodec codec;
    private byte[] sps, pps, fragment;
    private final ByteArrayOutputStream unit = new ByteArrayOutputStream();
    private long unitTime = -1;
    private boolean keyUnit, sawKey, showing;
    /** Frames are shown this long after arrival, so that uneven delivery over Wi-Fi is smoothed out. */
    private static final long DELAY_NS = 200_000_000L;
    private long clockOffset = Long.MIN_VALUE;
    private long statsSince, lastArrival, longestGap, bytes;
    private int frames;
    private int cseq;
    private String session = "";

    Live(Context context, Surface surface, Listener listener) {
        this.manager = context.getSystemService(ConnectivityManager.class);
        this.surface = surface;
        this.listener = listener;
    }

    /** Requires Android 10+. */
    void join(String ssid) {
        if (stopped || callback != null) return;
        NetworkRequest request = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(new WifiNetworkSpecifier.Builder()
                        .setSsid(ssid).setWpa2Passphrase("12345678").build())
                .build();
        callback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                main.post(() -> {
                    if (stopped || started) return;
                    started = true;
                    state("Запускаю видео…");
                    new Thread(() -> run(network)).start();
                });
            }

            @Override
            public void onUnavailable() {
                state("Wi-Fi очков не найден. Закройте и попробуйте ещё раз");
            }
        };
        manager.requestNetwork(request, callback, 45000);
    }

    void stop() {
        stopped = true;
        closeSocket();
        if (callback != null) {
            try {
                manager.unregisterNetworkCallback(callback);
            } catch (IllegalArgumentException ignored) {
            }
            callback = null;
        }
    }

    private void closeSocket() {
        Socket s = socket;
        if (s == null) return;
        try {
            s.close();
        } catch (IOException ignored) {
        }
    }

    private void state(String text) {
        main.post(() -> {
            if (!stopped) listener.state(text);
        });
    }

    private void note(String text) {
        main.post(() -> listener.note(text));
    }

    private void run(Network network) {
        String error = "";
        int failures = 0;
        while (!stopped && failures < 12) {
            String host = HOSTS[failures % 4 == 3 ? 1 : 0];
            try (Socket s = network.getSocketFactory().createSocket()) {
                socket = s;
                s.connect(new InetSocketAddress(host, 554), 3000);
                s.setSoTimeout(6000);
                play(s, "rtsp://" + host + ":554/h264");
            } catch (Exception e) {
                if (stopped) break;
                if (!e.toString().equals(error)) note("Трансляция: " + e);
                error = e.toString();
            }
            failures = showing ? 0 : failures + 1;
            showing = false;
            release();
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                break;
            }
        }
        release();
        if (!stopped) state("Очки не отдают видео. Отправьте журнал");
    }

    private static final class Reply {
        int status;
        final Map<String, String> headers = new HashMap<>();
        String body = "";
    }

    private static String line(DataInputStream in) throws IOException {
        StringBuilder s = new StringBuilder();
        for (int c = in.readUnsignedByte(); c != '\n'; c = in.readUnsignedByte()) {
            if (c != '\r') s.append((char) c);
            if (s.length() > 4000) throw new IOException("слишком длинная строка");
        }
        return s.toString();
    }

    /** Reads one text message; "first" is what has already been taken from the stream. */
    private static Reply reply(DataInputStream in, String first) throws IOException {
        Reply r = new Reply();
        String head = first + line(in);
        String[] parts = head.split(" ");
        if (head.startsWith("RTSP/") && parts.length > 1) r.status = Integer.parseInt(parts[1]);
        for (String l = line(in); !l.isEmpty(); l = line(in)) {
            int colon = l.indexOf(':');
            if (colon > 0) r.headers.put(l.substring(0, colon).trim().toLowerCase(), l.substring(colon + 1).trim());
        }
        int length = Integer.parseInt(r.headers.getOrDefault("content-length", "0"));
        if (length > 0 && length < 100000) {
            byte[] body = new byte[length];
            in.readFully(body);
            r.body = new String(body, "ISO-8859-1");
        }
        return r;
    }

    private void send(OutputStream out, String method, String url, String extra) throws IOException {
        out.write((method + " " + url + " RTSP/1.0\r\nCSeq: " + ++cseq + "\r\n"
                + (session.isEmpty() ? "" : "Session: " + session + "\r\n") + extra + "\r\n").getBytes("US-ASCII"));
        out.flush();
    }

    private Reply ask(DataInputStream in, OutputStream out, String method, String url, String extra) throws IOException {
        send(out, method, url, extra);
        Reply r = reply(in, "");
        if (r.status != 200) throw new IOException(method + ": ответ " + r.status);
        return r;
    }

    private void play(Socket s, String url) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 1 << 16));
        OutputStream out = s.getOutputStream();
        session = "";
        String sdp = ask(in, out, "DESCRIBE", url, "Accept: application/sdp\r\n").body;
        // Parameter sets may come in the description; otherwise they arrive inside the stream.
        Matcher sets = Pattern.compile("sprop-parameter-sets=([A-Za-z0-9+/=]+),([A-Za-z0-9+/=]+)").matcher(sdp);
        if (sets.find()) {
            try {
                sps = Base64.getDecoder().decode(sets.group(1));
                pps = Base64.getDecoder().decode(sets.group(2));
            } catch (IllegalArgumentException ignored) {
            }
        }
        String track = url;
        int video = sdp.indexOf("m=video");
        if (video >= 0) {
            Matcher control = Pattern.compile("a=control:(\\S+)").matcher(sdp);
            if (control.find(video) && !control.group(1).equals("*")) {
                String c = control.group(1);
                track = c.startsWith("rtsp://") ? c : url + "/" + c;
            }
        }
        Reply setup = ask(in, out, "SETUP", track, "Transport: RTP/AVP/TCP;unicast;interleaved=0-1\r\n");
        session = setup.headers.getOrDefault("session", "").split(";")[0].trim();
        send(out, "PLAY", url, "Range: npt=0.000-\r\n");

        long alive = System.currentTimeMillis();
        while (!stopped) {
            int first = in.readUnsignedByte();
            if (first == '$') {
                int channel = in.readUnsignedByte();
                byte[] packet = new byte[in.readUnsignedShort()];
                in.readFully(packet);
                if (channel == 0) rtp(packet);
            } else {
                Reply r = reply(in, String.valueOf((char) first));
                if (r.status >= 400) throw new IOException("ответ " + r.status);
            }
            if (System.currentTimeMillis() - alive > 20000) {
                alive = System.currentTimeMillis();
                send(out, "OPTIONS", url, "");
            }
        }
    }

    private void rtp(byte[] p) throws IOException {
        if (p.length < 13) return;
        boolean last = (p[1] & 0x80) != 0;
        long time = ByteBuffer.wrap(p, 4, 4).getInt() & 0xFFFFFFFFL;
        int off = 12 + (p[0] & 0x0F) * 4;
        if ((p[0] & 0x10) != 0 && p.length >= off + 4) {
            off += 4 + (((p[off + 2] & 0xFF) << 8) | (p[off + 3] & 0xFF)) * 4;
        }
        if (off >= p.length) return;
        int type = p[off] & 0x1F;
        if (type >= 1 && type <= 23) {
            nal(java.util.Arrays.copyOfRange(p, off, p.length), time);
        } else if (type == 24) { // several small units in one packet
            for (int i = off + 1; i + 2 <= p.length; ) {
                int size = ((p[i] & 0xFF) << 8) | (p[i + 1] & 0xFF);
                i += 2;
                if (size <= 0 || i + size > p.length) break;
                nal(java.util.Arrays.copyOfRange(p, i, i + size), time);
                i += size;
            }
        } else if (type == 28 && off + 2 <= p.length) { // one unit cut into pieces
            int header = p[off + 1] & 0xFF;
            if ((header & 0x80) != 0) {
                byte[] start = {(byte) ((p[off] & 0xE0) | (header & 0x1F))};
                fragment = join(start, p, off + 2);
            } else if (fragment != null) {
                fragment = join(fragment, p, off + 2);
            }
            if ((header & 0x40) != 0 && fragment != null) {
                nal(fragment, time);
                fragment = null;
            }
        }
        if (last) flush();
    }

    private static byte[] join(byte[] head, byte[] packet, int from) throws IOException {
        if (head.length > 2_000_000) throw new IOException("кадр слишком большой");
        byte[] r = java.util.Arrays.copyOf(head, head.length + packet.length - from);
        System.arraycopy(packet, from, r, head.length, packet.length - from);
        return r;
    }

    private void nal(byte[] data, long time) throws IOException {
        int type = data[0] & 0x1F;
        if (type == 7) sps = data;
        else if (type == 8) pps = data;
        else if (type != 9) {
            if (time != unitTime && unit.size() > 0) flush();
            unitTime = time;
            unit.write(new byte[]{0, 0, 0, 1});
            unit.write(data);
            if (type == 5) keyUnit = true;
        }
    }

    /** Hands a whole frame to the decoder and shows whatever it has ready. */
    private void flush() throws IOException {
        byte[] frame = unit.toByteArray();
        boolean key = keyUnit;
        unit.reset();
        keyUnit = false;
        if (frame.length == 0 || sps == null || pps == null) return;
        if (codec == null) {
            MediaFormat format = MediaFormat.createVideoFormat("video/avc", 1600, 1200);
            format.setByteBuffer("csd-0", withStart(sps));
            format.setByteBuffer("csd-1", withStart(pps));
            format.setInteger("low-latency", 1);
            codec = MediaCodec.createDecoderByType("video/avc");
            codec.configure(format, surface, null, 0);
            codec.start();
            sawKey = false;
        }
        if (!sawKey && !key) return; // the picture can only start from a key frame
        sawKey = true;
        measure(frame.length);
        // Wait for room instead of dropping: a lost frame freezes the picture until the next key frame.
        int in = -1;
        for (int i = 0; i < 100 && in < 0 && !stopped; i++) {
            in = codec.dequeueInputBuffer(5000);
            if (in < 0) drain();
        }
        if (in >= 0) {
            ByteBuffer buffer = codec.getInputBuffer(in);
            if (frame.length <= buffer.capacity()) {
                buffer.put(frame);
                codec.queueInputBuffer(in, 0, frame.length, unitTime * 100 / 9, 0); // RTP runs at 90 kHz
            } else {
                codec.queueInputBuffer(in, 0, 0, 0, 0);
            }
        } else {
            sawKey = false;
        }
        drain();
    }

    private void drain() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        for (int out = codec.dequeueOutputBuffer(info, 2000); out != MediaCodec.INFO_TRY_AGAIN_LATER;
             out = codec.dequeueOutputBuffer(info, 0)) {
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat f = codec.getOutputFormat();
                int width = f.containsKey("crop-right") ? f.getInteger("crop-right") - f.getInteger("crop-left") + 1
                        : f.getInteger(MediaFormat.KEY_WIDTH);
                int height = f.containsKey("crop-bottom") ? f.getInteger("crop-bottom") - f.getInteger("crop-top") + 1
                        : f.getInteger(MediaFormat.KEY_HEIGHT);
                note("Трансляция: " + width + "x" + height);
                main.post(() -> {
                    if (!stopped) listener.size(width, height);
                });
            } else if (out >= 0) {
                // Show at the camera's own pace; start the clock again after a long stall or a jump.
                long now = System.nanoTime();
                long at = info.presentationTimeUs * 1000 + clockOffset;
                if (clockOffset == Long.MIN_VALUE || at < now || at > now + 2 * DELAY_NS) {
                    at = now + DELAY_NS;
                    clockOffset = at - info.presentationTimeUs * 1000;
                }
                codec.releaseOutputBuffer(out, at);
                if (!showing) {
                    showing = true;
                    state("");
                }
            }
        }
    }

    /** Writes to the log how evenly the video arrives, every five seconds. */
    private void measure(int size) {
        long now = System.currentTimeMillis();
        if (statsSince == 0) statsSince = lastArrival = now;
        longestGap = Math.max(longestGap, now - lastArrival);
        lastArrival = now;
        frames++;
        bytes += size;
        if (now - statsSince < 5000) return;
        note("Видео: " + frames * 1000 / (now - statsSince) + " кадр/с, " + bytes * 8 / (now - statsSince)
                + " кбит/с, самая долгая пауза " + longestGap + " мс");
        statsSince = now;
        longestGap = bytes = 0;
        frames = 0;
    }

    private static ByteBuffer withStart(byte[] nal) {
        ByteBuffer b = ByteBuffer.allocate(nal.length + 4);
        b.putInt(1).put(nal).flip();
        return b;
    }

    private void release() {
        unit.reset();
        unitTime = -1;
        fragment = null;
        keyUnit = false;
        clockOffset = Long.MIN_VALUE;
        statsSince = 0;
        if (codec == null) return;
        try {
            codec.release();
        } catch (RuntimeException ignored) {
        }
        codec = null;
    }
}
