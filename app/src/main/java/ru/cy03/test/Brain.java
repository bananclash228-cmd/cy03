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

    interface Heard {
        void text(String text);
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

    /** Writes down what was said. The result is empty if that failed. */
    void transcribe(byte[] wav, Heard heard) {
        if (!ready || busy) {
            heard.text("");
            return;
        }
        busy = true;
        List<Content> parts = new ArrayList<>();
        parts.add(new Content.AudioBytes(wav));
        parts.add(new Content.Text("Это запрос по-русски голосовому помощнику в очках, микрофон тихий. "
                + "Часто говорят: «поставь таймер», «будильник», «запиши в заметки», «сколько осталось». "
                + "Запиши дословно только то, что действительно сказано, без пояснений."));
        StringBuilder result = new StringBuilder();
        run(null, parts, 0.0, result::append, error -> {
            busy = false;
            heard.text(error == null ? result.toString() : "");
        });
    }

    /** jpeg may be null. Every question starts a fresh conversation; memory is in the instruction. */
    void ask(String text, byte[] jpeg, String instruction) {
        if (!ready || busy) {
            listener.finished("модель занята");
            return;
        }
        busy = true;
        List<Content> parts = new ArrayList<>();
        if (jpeg != null) parts.add(new Content.ImageBytes(jpeg));
        parts.add(new Content.Text(text));
        run(instruction, parts, 0.2, listener::chunk, error -> {
            busy = false;
            listener.finished(error);
        });
    }

    private interface End {
        void end(String error);
    }

    private void run(String instruction, List<Content> parts, double temperature, Heard piece, End end) {
        worker.execute(() -> {
            try {
                if (conversation != null) conversation.close();
                conversation = engine.createConversation(new ConversationConfig(
                        instruction == null ? null : Contents.Companion.of(instruction),
                        Collections.emptyList(), Collections.emptyList(),
                        new SamplerConfig(40, 0.95, temperature, 0)));
                conversation.sendMessageAsync(Contents.Companion.of(parts), new MessageCallback() {
                    @Override
                    public void onMessage(Message message) {
                        String value = message.toString();
                        main.post(() -> piece.text(value));
                    }

                    @Override
                    public void onDone() {
                        main.post(() -> end.end(null));
                    }

                    @Override
                    public void onError(Throwable error) {
                        main.post(() -> end.end(String.valueOf(error)));
                    }
                });
            } catch (Throwable e) {
                main.post(() -> end.end(String.valueOf(e)));
            }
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
