package ru.cy03.test;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.google.ai.edge.litertlm.Backend;
import com.google.ai.edge.litertlm.Content;
import com.google.ai.edge.litertlm.Contents;
import com.google.ai.edge.litertlm.Conversation;
import com.google.ai.edge.litertlm.ConversationConfig;
import com.google.ai.edge.litertlm.Engine;
import com.google.ai.edge.litertlm.EngineConfig;
import com.google.ai.edge.litertlm.Message;
import com.google.ai.edge.litertlm.MessageCallback;
import com.google.ai.edge.litertlm.SamplerConfig;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Local Gemma. All public methods are called on the main thread; results come back there. */
final class Brain {
    interface Listener {
        void loaded(boolean ok, String info);
        void chunk(String text);
        void finished(String error);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Listener listener;
    private Engine engine;
    private Conversation conversation;
    boolean ready, loading, busy;

    Brain(Listener listener) { this.listener = listener; }

    void load(Context context, File model, boolean gpu) {
        if (loading || busy) return;
        loading = true;
        ready = false;
        String cache = context.getCacheDir().getAbsolutePath();
        worker.execute(() -> {
            String info;
            boolean ok = false;
            long start = System.currentTimeMillis();
            try {
                release();
                Backend backend = gpu ? new Backend.GPU() : new Backend.CPU();
                EngineConfig config = new EngineConfig(model.getAbsolutePath(), backend,
                        gpu ? new Backend.GPU() : new Backend.CPU(), new Backend.CPU(),
                        2048, 1, cache);
                engine = new Engine(config);
                engine.initialize();
                ok = true;
                info = "Модель загружена за " + (System.currentTimeMillis() - start) / 1000 + " с"
                        + (gpu ? " (GPU)" : " (CPU)");
            } catch (Throwable e) {
                engine = null;
                info = "Модель не загрузилась: " + e;
            }
            boolean result = ok;
            String message = info;
            main.post(() -> {
                loading = false;
                ready = result;
                listener.loaded(result, message);
            });
        });
    }

    /** Any of text, jpeg, wav may be null. Every question starts a fresh conversation. */
    void ask(String text, byte[] jpeg, byte[] wav) {
        if (!ready || busy) return;
        busy = true;
        worker.execute(() -> {
            try {
                if (conversation != null) conversation.close();
                conversation = engine.createConversation(new ConversationConfig(Contents.Companion.of(
                        "Ты голосовой помощник в умных очках. Отвечай по-русски, коротко, "
                        + "1-3 предложения, без списков и значков. Аудиозапись — это вопрос "
                        + "пользователя: ответь на него. Фото с камеры маленькое и нечёткое: "
                        + "не придумывай предметы, а если не уверен, так и скажи."),
                        Collections.emptyList(), Collections.emptyList(),
                        new SamplerConfig(40, 0.95, 0.2, 0)));
                List<Content> parts = new ArrayList<>();
                if (jpeg != null) parts.add(new Content.ImageBytes(jpeg));
                if (wav != null) parts.add(new Content.AudioBytes(wav));
                if (text != null) parts.add(new Content.Text(text));
                conversation.sendMessageAsync(Contents.Companion.of(parts), new MessageCallback() {
                    @Override
                    public void onMessage(Message message) {
                        String piece = message.toString();
                        main.post(() -> listener.chunk(piece));
                    }

                    @Override
                    public void onDone() {
                        done(null);
                    }

                    @Override
                    public void onError(Throwable error) {
                        done(String.valueOf(error));
                    }
                });
            } catch (Throwable e) {
                done(String.valueOf(e));
            }
        });
    }

    private void done(String error) {
        main.post(() -> {
            busy = false;
            listener.finished(error);
        });
    }

    void cancel() {
        if (busy && conversation != null) {
            try {
                conversation.cancelProcess();
            } catch (Throwable ignored) {
            }
        }
    }

    private void release() {
        try {
            if (conversation != null) conversation.close();
            if (engine != null) engine.close();
        } catch (Throwable ignored) {
        }
        conversation = null;
        engine = null;
    }

    void close() {
        cancel();
        worker.execute(this::release);
        worker.shutdown();
    }
}
