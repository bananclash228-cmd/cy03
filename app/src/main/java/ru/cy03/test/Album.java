package ru.cy03.test;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Network;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Files copied from the glasses, kept in the app's private folder. */
final class Album {
    static final int PHOTO = 1, VIDEO = 2, AUDIO = 3;

    final File dir;
    private final Context context;
    /** Already copied once, so a file deleted here is not downloaded again. */
    private final SharedPreferences seen;

    Album(Context context) {
        this.context = context;
        dir = new File(context.getExternalFilesDir(null), "album");
        dir.mkdirs();
        seen = context.getSharedPreferences("album", Context.MODE_PRIVATE);
    }

    static int type(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png")) return PHOTO;
        if (n.endsWith(".mp4") || n.endsWith(".mov") || n.endsWith(".avi")) return VIDEO;
        if (n.endsWith(".aac") || n.endsWith(".wav") || n.endsWith(".mp3") || n.endsWith(".m4a")
                || n.endsWith(".opus") || n.endsWith(".ogg")) return AUDIO;
        return 0;
    }

    /** Newest first: file names are timestamps. */
    File[] files(int filter) {
        File[] all = dir.listFiles(f -> type(f.getName()) != 0 && (filter == 0 || type(f.getName()) == filter));
        if (all == null) return new File[0];
        Arrays.sort(all, (a, b) -> b.getName().compareTo(a.getName()));
        return all;
    }

    /** Never copy this file (the photo taken for the AI), even if it stays on the glasses. */
    synchronized void skip(String path, String size) {
        Set<String> done = new HashSet<>(seen.getStringSet("done", Collections.emptySet()));
        done.add(path + ":" + size);
        seen.edit().putStringSet("done", done).commit();
    }

    /** Runs on a background thread. Returns how many new files were saved. Nothing is deleted. */
    int sync(Network network, String host, BooleanSupplier cancelled) throws Exception {
        String list;
        try (Response r = new Response(network, host, "/app/getfilelist")) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            copy(r.in, out, cancelled);
            list = out.toString("UTF-8");
        }
        JSONArray folders = new JSONObject(list).getJSONArray("info");
        Set<String> done = new HashSet<>(seen.getStringSet("done", Collections.emptySet()));
        int saved = 0;
        IOException failed = null;
        for (int i = 0; i < folders.length(); i++) {
            JSONArray files = folders.getJSONObject(i).optJSONArray("files");
            for (int j = 0; files != null && j < files.length(); j++) {
                JSONObject file = files.getJSONObject(j);
                String path = file.optString("name");
                String name = path.substring(path.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._-]", "_");
                String id = path + ":" + file.optString("size");
                if (type(name) == 0 || name.startsWith(".") || done.contains(id)) continue;
                File part = new File(dir, name + ".part");
                try (Response r = new Response(network, host, "/" + Uri.encode(path, "/"));
                     OutputStream out = new FileOutputStream(part)) {
                    copy(r.in, out, cancelled);
                    if (r.length >= 0 && part.length() != r.length) throw new IOException("файл неполный");
                    if (!part.renameTo(new File(dir, name))) throw new IOException("не удалось сохранить");
                    done.add(id);
                    seen.edit().putStringSet("done", new HashSet<>(done)).commit();
                    saved++;
                } catch (IOException e) {
                    part.delete();
                    failed = e;
                    if (cancelled.getAsBoolean()) throw e;
                }
            }
        }
        if (failed != null) throw failed;
        return saved;
    }

    private static final class Response implements AutoCloseable {
        private final HttpURLConnection c;
        final InputStream in;
        final long length;

        Response(Network network, String host, String path) throws IOException {
            c = (HttpURLConnection) network.openConnection(new URL("http://" + host + path));
            c.setConnectTimeout(4000);
            c.setReadTimeout(20000);
            if (c.getResponseCode() != 200) throw new IOException("ответ очков " + c.getResponseCode());
            in = c.getInputStream();
            length = c.getContentLengthLong();
        }

        @Override
        public void close() {
            c.disconnect();
        }
    }

    private static void copy(InputStream in, OutputStream out, BooleanSupplier cancelled) throws IOException {
        byte[] buffer = new byte[65536];
        int n;
        while ((n = in.read(buffer)) > 0) {
            if (cancelled.getAsBoolean()) throw new IOException("отменено");
            out.write(buffer, 0, n);
        }
    }

    /** Copies a file to the phone's gallery or music folder (Android 10+). */
    void export(File file) throws IOException {
        int type = type(file.getName());
        String ext = file.getName().substring(file.getName().lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        if (mime == null) mime = type == PHOTO ? "image/jpeg" : type == VIDEO ? "video/mp4" : "audio/aac";
        Uri collection = type == PHOTO ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                : type == VIDEO ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String folder = type == PHOTO ? Environment.DIRECTORY_PICTURES
                : type == VIDEO ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_MUSIC;
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, file.getName());
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, folder + "/Мои очки");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        ContentResolver resolver = context.getContentResolver();
        Uri uri = resolver.insert(collection, values);
        if (uri == null) throw new IOException("телефон не принял файл");
        try (InputStream in = new FileInputStream(file); OutputStream out = resolver.openOutputStream(uri)) {
            copy(in, out, () -> false);
        } catch (IOException e) {
            resolver.delete(uri, null, null);
            throw e;
        }
        values.clear();
        values.put(MediaStore.MediaColumns.IS_PENDING, 0);
        resolver.update(uri, values, null, null);
    }
}
