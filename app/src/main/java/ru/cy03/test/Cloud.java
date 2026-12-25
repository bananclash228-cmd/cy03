package ru.cy03.test;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URL;

/** Gemini API. Public methods are called on the main thread; results come back there. */
final class Cloud {
    /** Tried in order: the fast one first, the bigger one takes over when it is overloaded. */
    private static final String[] MODELS = {
            "gemini-3.5-flash-lite", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-3.8-flash"};

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Brain.Listener listener;
    private volatile int generation;
    private volatile HttpURLConnection connection;
    String key = "";
    boolean busy;

    Cloud(Brain.Listener listener) { this.listener = listener; }

    void transcribe(byte[] wav, Brain.Heard heard) {
        StringBuilder result = new StringBuilder();
        try {
            JSONArray parts = new JSONArray()
                    .put(file("audio/wav", wav))
                    .put(new JSONObject().put("text", "Это запрос по-русски голосовому помощнику в очках, микрофон тихий. "
                + "Часто говорят: «поставь таймер», «будильник», «запиши в заметки», «сколько осталось». "
                + "Запиши дословно только то, что действительно сказано, без пояснений."));
            request(null, parts, result::append, error -> {
                if (error != null) listener.finished(error);
                else heard.text(result.toString());
            });
        } catch (JSONException e) {
            listener.finished(e.toString());
        }
    }

    void ask(String text, byte[] jpeg, String instruction) {
        try {
            JSONArray parts = new JSONArray();
            if (jpeg != null) parts.put(file("image/jpeg", jpeg));
            parts.put(new JSONObject().put("text", text));
            request(instruction, parts, listener::chunk, listener::finished);
        } catch (JSONException e) {
            listener.finished(e.toString());
        }
    }

    private static JSONObject file(String type, byte[] data) throws JSONException {
        return new JSONObject().put("inline_data", new JSONObject()
                .put("mime_type", type).put("data", Base64.encodeToString(data, Base64.NO_WRAP)));
    }

    private interface End {
        void end(String error);
    }

    private void request(String instruction, JSONArray parts, Brain.Heard piece, End end)
            throws JSONException {
        JSONObject body = new JSONObject()
                .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)))
                .put("generationConfig", new JSONObject());
        if (instruction != null) {
            body.put("system_instruction", new JSONObject()
                    .put("parts", new JSONArray().put(new JSONObject().put("text", instruction))));
        }
        busy = true;
        int mine = ++generation;
        String apiKey = key;
        String fast, big;
        fast = withThinking(body, "minimal");
        big = withThinking(body, "low");
        new Thread(() -> {
            String error = send(fast, big, apiKey, mine, piece);
            main.post(() -> {
                if (mine != generation) return;
                busy = false;
                end.end(error);
            });
        }).start();
    }

    private static String withThinking(JSONObject body, String level) throws JSONException {
        body.getJSONObject("generationConfig")
                .put("thinkingConfig", new JSONObject().put("thinkingLevel", level));
        return body.toString();
    }

    private String send(String fast, String big, String apiKey, int mine, Brain.Heard piece) {
        boolean received = false;
        String failure = "нет ответа";
        for (int attempt = 0; attempt < MODELS.length && mine == generation; attempt++) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL("https://generativelanguage.googleapis.com/v1beta/models/"
                        + MODELS[attempt] + ":streamGenerateContent?alt=sse").openConnection(route(attempt));
                connection = c;
                c.setInstanceFollowRedirects(false); // never forward the key elsewhere
                c.setConnectTimeout(8000);
                c.setReadTimeout(60000);
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("x-goog-api-key", apiKey);
                c.setDoOutput(true);
                try (OutputStream out = c.getOutputStream()) {
                    out.write((MODELS[attempt].endsWith("lite") ? fast : big).getBytes("UTF-8"));
                }
                int code = c.getResponseCode();
                if (code != 200) {
                    failure = describe(code, read(c.getErrorStream()));
                    // Overload and limits pass or differ per model; other errors will not.
                    boolean region = failure.contains("недоступен в этой стране");
                    if (!region && code != 429 && code != 500 && code != 503) return failure;
                    pause();
                    continue;
                }
                try (BufferedReader in = new BufferedReader(
                        new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                    String line;
                    while (mine == generation && (line = in.readLine()) != null) {
                        if (!line.startsWith("data:")) continue;
                        String text = textOf(line.substring(5));
                        if (text.isEmpty()) continue;
                        received = true;
                        main.post(() -> {
                            if (mine == generation) piece.text(text);
                        });
                    }
                }
                return received ? null : "Gemini вернул пустой ответ";
            } catch (IOException e) {
                failure = "Нет связи с Gemini: " + e.getClass().getSimpleName();
                if (received) return failure;
                pause(); // the phone may still be leaving the glasses' Wi-Fi
            } catch (JSONException e) {
                return "Непонятный ответ Gemini";
            } finally {
                if (c != null) c.disconnect();
            }
        }
        return failure;
    }

    /** The SOCKS port a VPN app such as Happ opens on the phone itself. */
    private static final int VPN_PORT = 10808;

    /**
     * Goes through that port when it is open, so Gemini stays behind the VPN even though this app
     * is excluded from it (the glasses' Wi-Fi needs the exclusion). Every second retry goes direct,
     * in case the port wants a password. The request is TLS end to end either way.
     */
    private Proxy route(int attempt) {
        if (attempt % 2 == 1) return Proxy.NO_PROXY;
        InetSocketAddress local = new InetSocketAddress("127.0.0.1", VPN_PORT);
        try (Socket probe = new Socket()) {
            probe.connect(local, 300);
        } catch (IOException closed) {
            return Proxy.NO_PROXY;
        }
        return new Proxy(Proxy.Type.SOCKS, local);
    }

    private static void pause() {
        try {
            Thread.sleep(2000);
        } catch (InterruptedException ignored) {
        }
    }

    private static String textOf(String json) throws JSONException {
        JSONArray candidates = new JSONObject(json).optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) return "";
        JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
        JSONArray parts = content == null ? null : content.optJSONArray("parts");
        StringBuilder text = new StringBuilder();
        for (int i = 0; parts != null && i < parts.length(); i++) {
            JSONObject part = parts.getJSONObject(i);
            if (!part.optBoolean("thought")) text.append(part.optString("text"));
        }
        return text.toString();
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int n;
        while ((n = in.read(buffer)) > 0 && out.size() < 20000) out.write(buffer, 0, n);
        in.close();
        return out.toString("UTF-8");
    }

    private static String describe(int code, String body) {
        String message = body;
        try {
            message = new JSONObject(body).getJSONObject("error").getString("message");
        } catch (JSONException ignored) {
        }
        if (message.contains("location is not supported")) return "Gemini недоступен в этой стране, проверьте, что Happ включён";
        if (message.contains("API key")) return "Неверный ключ Gemini";
        if (code == 503) return "Серверы Gemini перегружены, повторите чуть позже";
        if (code == 429) return "Лимит запросов Gemini исчерпан, попробуйте позже";
        return "Ошибка Gemini " + code + ": " + (message.length() > 200 ? message.substring(0, 200) : message);
    }

    void cancel() {
        generation++;
        busy = false;
        HttpURLConnection c = connection;
        if (c != null) new Thread(c::disconnect).start();
    }
}
