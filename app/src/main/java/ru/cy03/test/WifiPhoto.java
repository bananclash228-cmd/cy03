package ru.cy03.test;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Joins the glasses' own Wi-Fi and downloads the newest photo or copies new files to the album. */
final class WifiPhoto {
    interface Listener {
        void note(String text);
        void done(byte[] jpeg);
    }

    private static final String[] HOSTS = {"192.168.169.1", "192.168.49.207"};
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ConnectivityManager manager;
    private final Listener listener;
    private ConnectivityManager.NetworkCallback callback;
    private volatile boolean finished;
    private boolean downloading;
    /** When set, all new files are copied into the album instead of fetching the newest photo. */
    Album album;
    int saved;
    /** Set only when the newest photo is the one just taken for the AI: it is then removed from the glasses. */
    volatile boolean deleteTaken;
    volatile boolean deleted;
    private int attempts;

    WifiPhoto(Context context, Listener listener) {
        this.manager = context.getSystemService(ConnectivityManager.class);
        this.listener = listener;
    }

    /** Requires Android 10+. */
    void join(String ssid) {
        if (finished) return;
        attempts++;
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
                    if (finished || downloading) return;
                    downloading = true;
                    listener.note("Wi-Fi очков подключён");
                    new Thread(() -> download(network)).start();
                });
            }

            @Override
            public void onUnavailable() {
                main.post(() -> {
                    if (finished || downloading) return;
                    listener.note("Wi-Fi очков не найден, попытка " + attempts);
                    release();
                    if (attempts < 2) main.postDelayed(() -> join(ssid), 3000);
                    else finish(null);
                });
            }
        };
        manager.requestNetwork(request, callback, 30000);
    }

    private void download(Network network) {
        byte[] photo = null;
        String error = "на очках нет фото";
        for (int attempt = 0; attempt < 4 && photo == null && !finished; attempt++) {
            for (String host : HOSTS) {
                try {
                    if (album != null) {
                        saved = album.sync(network, host, () -> finished);
                        photo = new byte[0];
                        break;
                    }
                    String list = new String(get(network, host, "/app/getfilelist"), "UTF-8");
                    String name = newest(list);
                    if (name != null) photo = get(network, host, "/" + name);
                    if (photo != null && deleteTaken && !finished) deleted = delete(network, host, name);
                    if (photo != null) break;
                } catch (Exception e) {
                    error = e.toString();
                }
            }
            if (photo == null) {
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException e) {
                    break;
                }
            }
        }
        byte[] result = photo;
        String reason = error;
        main.post(() -> {
            if (result == null) listener.note("Не удалось скачать: " + reason);
            finish(result);
        });
    }

    /** Removes that one file (the same request the stock app uses) and checks the list again. */
    private static boolean delete(Network network, String host, String name) {
        try {
            get(network, host, "/app/deletefile?file=" + Uri.encode(name, "/"));
            return !new String(get(network, host, "/app/getfilelist"), "UTF-8").replace("\\/", "/")
                    .contains("\"" + name + "\"");
        } catch (Exception e) {
            return false;
        }
    }

    /** Photo names are timestamps (EVENT/20260719184934739.jpg): the largest is the newest. */
    private static String newest(String json) throws Exception {
        JSONArray folders = new JSONObject(json).getJSONArray("info");
        String best = null;
        for (int i = 0; i < folders.length(); i++) {
            JSONArray files = folders.getJSONObject(i).optJSONArray("files");
            for (int j = 0; files != null && j < files.length(); j++) {
                String name = files.getJSONObject(j).optString("name");
                if (!name.toLowerCase().endsWith(".jpg")) continue;
                if (best == null || base(name).compareTo(base(best)) > 0) best = name;
            }
        }
        return best;
    }

    private static String base(String name) {
        return name.substring(name.lastIndexOf('/') + 1);
    }

    private static byte[] get(Network network, String host, String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection) network.openConnection(new URL("http://" + host + path));
        c.setConnectTimeout(4000);
        c.setReadTimeout(20000);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[32768];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                if (out.size() > 20_000_000) throw new IOException("файл слишком большой");
            }
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    private void release() {
        if (callback != null) {
            try {
                manager.unregisterNetworkCallback(callback);
            } catch (IllegalArgumentException ignored) {
            }
            callback = null;
        }
    }

    private void finish(byte[] jpeg) {
        if (finished) return;
        finished = true;
        release();
        listener.done(jpeg);
    }

    void cancel() {
        finished = true;
        release();
    }
}
