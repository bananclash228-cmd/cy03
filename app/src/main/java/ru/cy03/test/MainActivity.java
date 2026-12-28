package ru.cy03.test;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.database.Cursor;
import android.net.Uri;
import android.widget.Switch;
import android.net.wifi.WifiManager;
import android.widget.EditText;
import java.io.ByteArrayOutputStream;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.speech.tts.TextToSpeech;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.app.AlertDialog;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@SuppressLint("MissingPermission")
@SuppressWarnings("deprecation")
public class MainActivity extends Activity implements Brain.Listener {
    private static final String MODEL_URL = "https://huggingface.co/litert-community/"
            + "gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm";
    private static final String MODEL_NAME = "gemma-4-E2B-it.litertlm";

    private final Brain brain = new Brain(this);
    private final Cloud cloud = new Cloud(this);
    private boolean useCloud, syncing;
    private Album album;
    private Planner planner;
    private PlannerScreen plannerScreen;
    private AlbumScreen albumScreen;
    private int glassesCount = -1;
    /** Status flag of the glasses: a file transfer session is open, and no photos are taken then. */
    private boolean importing;
    /** File count before the AI photo, to be sure the shot really was stored. */
    private int countBeforeShot = -1;
    private long shotAt;
    private final Runnable autoSync = () -> startSync(false);
    private BluetoothDevice lastDevice;
    private android.os.PowerManager.WakeLock wakeLock;
    private final Runnable retry = () -> connect();
    private final StringBuilder answer = new StringBuilder();
    private final StringBuilder sentence = new StringBuilder();
    private Runnable afterPhoto, afterRecording;
    private byte[] lastJpeg, lastWav;
    private EditText question;
    private boolean attachPhoto, detailedMode, thinking, usingGpu;
    private int questionNumber;
    private String currentQuestion;
    private Bitmap lastBitmap;
    private Memory memory;
    private LinearLayout messages, memoryList;
    private ScrollView chat, settings, memoryScreen, home;
    private TextView mainButton, photoChip, modeChip, modelChip, linkText, batteryText, title, selectButton;
    private String battery = "";
    private long batteryAsked;
    private LinearLayout hint, chatPage, selectionBar;
    private Nav nav;
    private int tab;
    private long ignoreWakeUntil, photoStarted;
    private WifiPhoto wifi;
    private boolean awaitingSsid;
    private Live live;
    private android.app.Dialog liveDialog;
    private boolean awaitingLive;
    private TextView answerView, modelStatus;
    private long askedAt;
    private final Runnable autoStop = () -> stopRecord();
    private boolean firstChunk;
    private static final UUID SERVICE = uuid("aa12");
    private static final UUID WRITE = uuid("aa13");
    private static final UUID NOTIFY = uuid("aa14");
    private static final UUID FILE = uuid("aa15");
    private static final UUID CCCD = uuid("2902");

    private static UUID uuid(String s) {
        return UUID.fromString("0000" + s + "-0000-1000-8000-00805f9b34fb");
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final StringBuilder log = new StringBuilder();
    private final ArrayDeque<byte[]> queue = new ArrayDeque<>();
    private final Frames.Reader commands = new Frames.Reader(0xAC, 0x55, 0);
    private final Frames.Reader files = new Frames.Reader(0x52, 0x58, 2);
    private final List<byte[]> voice = new ArrayList<>();

    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeChar;
    private boolean scanning, ready, writing, recording, photoBusy, servicesRequested;
    private byte[] photo = new byte[0];
    private int photoChunks;

    private TextView status;
    private TextToSpeech tts;
    private boolean ttsReady;

    @Override
    protected void onCreate(Bundle state) {
        setTheme(android.R.style.Theme_DeviceDefault_NoActionBar);
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Theme.accent = getPreferences(MODE_PRIVATE).getInt("color", Theme.COLORS[0]);
        getWindow().setNavigationBarColor(0xFF121616);
        memory = new Memory(getSharedPreferences("memory", MODE_PRIVATE));
        detailedMode = getPreferences(MODE_PRIVATE).getBoolean("detailed", false);
        useCloud = getPreferences(MODE_PRIVATE).getBoolean("cloud", false);
        cloud.key = getPreferences(MODE_PRIVATE).getString("key", "");
        wakeLock = getSystemService(android.os.PowerManager.class)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "cy03:question");
        wakeLock.setReferenceCounted(false);
        album = new Album(this);
        planner = new Planner(this);
        planner.rescheduleAll();
        buildScreen();
        showHistory();

        tts = new TextToSpeech(this, code -> {
            ttsReady = code == TextToSpeech.SUCCESS;
            if (ttsReady) {
                int lang = tts.setLanguage(new Locale("ru", "RU"));
                say("Синтезатор речи, русский язык, код " + lang);
            } else {
                say("Синтезатор речи не запустился");
            }
        });
        say("Телефон: " + Build.MODEL + ", Android " + Build.VERSION.RELEASE);
        main.post(downloadPoll);
        main.post(ticker);
        autoStart();
    }

    /** Connect and load the model without extra taps, when that is safe. */
    private void autoStart() {
        connect(); // asks for the Bluetooth permission on the first start
        ensureModel();
    }

    /** The local model is downloaded and loaded by itself whenever it is the chosen one. */
    private void ensureModel() {
        if (useCloud) {
            showModel();
            return;
        }
        if (brain.ready || brain.loading) {
            showModel();
        } else if (getPreferences(MODE_PRIVATE).getLong("download", -1) != -1) {
            main.removeCallbacks(downloadPoll);
            main.post(downloadPoll);
        } else if (!modelFile().exists()) {
            download();
        } else {
            // GPU, unless the previous load ended the app.
            loadModel(!getPreferences(MODE_PRIVATE).getBoolean("loading", false));
        }
    }

    // ---------- Screen ----------

    private int surface() { return 0x1FFFFFFF; }
    private int ink() { return 0xFFF2F7F6; }
    private int muted() { return 0xFF8FA5A0; }
    private int line() { return 0x55FFFFFF; }
    private int accent() { return Theme.accent; }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable shape(int color, int radius, int border) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        if (border != 0) d.setStroke(dp(1), border);
        return d;
    }

    private TextView text(String value, int size, int color) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private TextView chip(String label, View.OnClickListener action) {
        TextView t = text(label, 14, ink());
        t.setPadding(dp(16), dp(10), dp(16), dp(10));
        t.setBackground(shape(surface(), 24, line()));
        t.setOnClickListener(action);
        return t;
    }

    private LinearLayout column(int padding) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(padding), dp(padding), dp(padding), dp(padding));
        return l;
    }

    private LinearLayout.LayoutParams spaced(int width, int left, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width, -2);
        p.setMargins(dp(left), dp(top), 0, 0);
        return p;
    }

    private TextView button(LinearLayout parent, String label, View.OnClickListener action) {
        TextView t = chip(label, action);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(15), dp(16), dp(15));
        t.setBackground(shape(surface(), 28, line()));
        parent.addView(t, spaced(-1, 0, 10));
        return t;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = column(16);
        c.setBackground(shape(0x14FFFFFF, 28, line()));
        parent.addView(c, spaced(-1, 0, 14));
        return c;
    }

    private Switch toggle(LinearLayout parent, String label, boolean on) {
        Switch t = new Switch(this);
        t.setText(label);
        t.setTextSize(16);
        t.setTextColor(ink());
        t.setChecked(on);
        int[][] states = {{android.R.attr.state_checked}, {}};
        t.setThumbTintList(new android.content.res.ColorStateList(states, new int[]{Theme.accent, 0xFFB0B8B7}));
        t.setTrackTintList(new android.content.res.ColorStateList(states, new int[]{Theme.alpha(0x80), 0x55FFFFFF}));
        t.setPadding(0, dp(8), 0, dp(8));
        parent.addView(t, spaced(-1, 0, 0));
        return t;
    }

    private void buildScreen() {
        LinearLayout root = column(0);
        int top = Theme.mix(0xFF141819, 0.13f);
        getWindow().setStatusBarColor(top);
        GradientDrawable glow = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{top, Theme.mix(0xFF141819, 0.06f), 0xFF121616});
        root.setBackground(glow);

        LinearLayout header = new LinearLayout(this);
        header.setPadding(dp(20), dp(14), dp(16), dp(6));
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = column(0);
        title = text("", 26, ink());
        titles.addView(title);
        status = text("Очки не подключены", 13, muted());
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        selectButton = text("✓", 20, ink());
        selectButton.setGravity(Gravity.CENTER);
        selectButton.setBackground(shape(surface(), 24, line()));
        selectButton.setOnClickListener(v -> albumScreen.select(!albumScreen.selecting()));
        header.addView(selectButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout content = new FrameLayout(this);
        home = buildHome();
        content.addView(home, new FrameLayout.LayoutParams(-1, -1));
        chatPage = buildChat();
        content.addView(chatPage, new FrameLayout.LayoutParams(-1, -1));
        albumScreen = new AlbumScreen(this, album, new AlbumScreen.Actions() {
            @Override
            public void sync() {
                startSync(true);
            }

            @Override
            public void selecting(boolean on) {
                selectionBar.setVisibility(on ? View.VISIBLE : View.GONE);
                nav.setVisibility(on ? View.GONE : View.VISIBLE);
                selectButton.setTextColor(on ? Theme.onAccent() : ink());
                selectButton.setBackground(shape(on ? accent() : surface(), 24, line()));
            }
        });
        content.addView(albumScreen.view, new FrameLayout.LayoutParams(-1, -1));
        plannerScreen = new PlannerScreen(this, planner);
        content.addView(plannerScreen.view, new FrameLayout.LayoutParams(-1, -1));
        settings = buildSettings();
        content.addView(settings, new FrameLayout.LayoutParams(-1, -1));
        memoryScreen = new ScrollView(this);
        memoryList = column(16);
        memoryScreen.addView(memoryList);
        content.addView(memoryScreen, new FrameLayout.LayoutParams(-1, -1));
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));

        nav = new Nav(this, this::tab);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, dp(62));
        np.setMargins(dp(14), dp(4), dp(14), dp(12));
        root.addView(nav, np);

        selectionBar = new LinearLayout(this);
        selectionBar.setBackground(shape(0xFF050707, 31, 0));
        action("↓\nСкачать", ink(), v -> albumScreen.downloadSelected());
        action("✕\nУдалить", 0xFFFF5A52, v -> albumScreen.deleteSelected());
        action("✓\nВыбрать все", ink(), v -> albumScreen.selectAll());
        selectionBar.setVisibility(View.GONE);
        root.addView(selectionBar, np);

        // With the keyboard open the bar would only take room from the chat.
        root.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            android.graphics.Rect visible = new android.graphics.Rect();
            root.getWindowVisibleDisplayFrame(visible);
            boolean keyboard = root.getRootView().getHeight() - visible.bottom > dp(150);
            int wanted = keyboard || albumScreen.selecting() ? View.GONE : View.VISIBLE;
            if (nav.getVisibility() != wanted) nav.setVisibility(wanted);
        });

        showToggles();
        showButton();
        setContentView(root);
        tab(0);
    }

    private void action(String label, int color, View.OnClickListener listener) {
        TextView t = text(label, 13, color);
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(listener);
        selectionBar.addView(t, new LinearLayout.LayoutParams(0, -1, 1));
    }

    private ScrollView buildHome() {
        LinearLayout page = column(20);
        page.addView(new Art(this, false), new LinearLayout.LayoutParams(-1, dp(260)));
        button(page, "Трансляция с камеры", v -> startLive());
        LinearLayout state = column(8);
        state.setOnClickListener(v -> {
            if (!ready) connect();
        });
        page.addView(state, spaced(-1, 0, 12));
        linkText = text("", 18, ink());
        linkText.setGravity(Gravity.CENTER);
        state.addView(linkText, new LinearLayout.LayoutParams(-1, -2));
        batteryText = text("", 40, accent());
        batteryText.setGravity(Gravity.CENTER);
        state.addView(batteryText, spaced(-1, 0, 6));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(page);
        return scroll;
    }

    private void setCloud(boolean on) {
        stopAnswer();
        useCloud = on;
        getPreferences(MODE_PRIVATE).edit().putBoolean("cloud", on).apply();
        showToggles();
        ensureModel();
    }

    /** The screen is built again in the new colour; the connection and the model stay. */
    private void setColor(int color) {
        if (color == Theme.accent) return;
        Theme.accent = color;
        getPreferences(MODE_PRIVATE).edit().putInt("color", color).apply();
        CharSequence state = status.getText();
        buildScreen();
        status.setText(state);
        showHistory();
        tab(4);
    }

    private void switchMode() {
        detailedMode = !detailedMode;
        getPreferences(MODE_PRIVATE).edit().putBoolean("detailed", detailedMode).apply();
        showToggles();
    }

    private LinearLayout buildChat() {
        LinearLayout page = column(0);
        chat = new ScrollView(this);
        messages = column(16);
        hint = column(0);
        hint.setGravity(Gravity.CENTER_HORIZONTAL);
        hint.addView(new Art(this, true), new LinearLayout.LayoutParams(dp(170), dp(170)));
        TextView empty = text("Пока нет разговоров", 18, ink());
        empty.setGravity(Gravity.CENTER);
        hint.addView(empty, spaced(-1, 0, 18));
        TextView how = text("Скажите «Hey Star» или нажмите на микрофон.\n"
                + "«Запомни, что…» — и я это сохраню.", 14, muted());
        how.setGravity(Gravity.CENTER);
        hint.addView(how, spaced(-1, 0, 8));
        messages.addView(hint, spaced(-1, 0, 40));
        chat.addView(messages);
        page.addView(chat, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout chips = new LinearLayout(this);
        chips.setPadding(dp(14), 0, dp(14), 0);
        chips.setBaselineAligned(false);
        modelChip = chip("", v -> setCloud(!useCloud));
        modelChip.setGravity(Gravity.CENTER);
        modelChip.setSingleLine();
        chips.addView(modelChip, new LinearLayout.LayoutParams(0, -2, 1));
        modeChip = chip("", v -> switchMode());
        modeChip.setGravity(Gravity.CENTER);
        modeChip.setSingleLine();
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -2, 1);
        half.leftMargin = dp(8);
        chips.addView(modeChip, half);
        page.addView(chips, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout input = column(8);
        input.setBackground(shape(surface(), 28, line()));
        question = new EditText(this);
        question.setHint("Спросите что-нибудь…");
        question.setHintTextColor(muted());
        question.setTextColor(ink());
        question.setBackground(null);
        question.setMaxLines(4);
        question.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                showButton();
            }
        });
        input.addView(question, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        photoChip = chip("", v -> {
            attachPhoto = !attachPhoto;
            showToggles();
        });
        row.addView(photoChip);
        row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        mainButton = text("", 20, Theme.onAccent());
        mainButton.setGravity(Gravity.CENTER);
        mainButton.setOnClickListener(v -> pressMain());
        row.addView(mainButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        input.addView(row, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(-1, -2);
        ip.setMargins(dp(14), dp(10), dp(14), dp(6));
        page.addView(input, ip);
        return page;
    }

    private ScrollView buildSettings() {
        LinearLayout page = column(16);

        LinearLayout mem = card(page);
        mem.addView(text("Память   ›", 17, ink()));
        mem.setOnClickListener(v -> openMemory());

        LinearLayout ai = card(page);
        ai.addView(text("Настройки Gemini   ›", 17, ink()));
        LinearLayout keys = column(0);
        keys.setVisibility(View.GONE);
        ai.setOnClickListener(v ->
                keys.setVisibility(keys.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        ai.addView(keys);
        EditText keyField = new EditText(this);
        keyField.setHint(cloud.key.isEmpty() ? "Вставьте ключ Gemini API" : "Ключ сохранён");
        keyField.setTextColor(ink());
        keyField.setHintTextColor(muted());
        keyField.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keys.addView(keyField, spaced(-1, 0, 6));
        button(keys, "Сохранить ключ", v -> {
            String value = keyField.getText().toString().trim();
            if (value.isEmpty()) return;
            cloud.key = value;
            getPreferences(MODE_PRIVATE).edit().putString("key", value).apply();
            keyField.setText("");
            keyField.setHint("Ключ сохранён");
            showModel();
        });
        button(keys, "Удалить ключ", v -> {
            cloud.key = "";
            getPreferences(MODE_PRIVATE).edit().remove("key").apply();
            keyField.setHint("Вставьте ключ Gemini API");
            showModel();
        });
        modelStatus = text("", 13, muted()); // download and loading of the local model
        page.addView(modelStatus, spaced(-1, 16, 6));
        showModel();

        LinearLayout look = card(page);
        look.addView(text("Кастомизация", 17, ink()));
        LinearLayout circles = new LinearLayout(this);
        for (int i = 0; i < Theme.COLORS.length; i++) {
            int color = Theme.COLORS[i];
            View circle = new View(this);
            GradientDrawable dot = shape(color, 100, color == Theme.accent ? 0 : line());
            if (color == Theme.accent) dot.setStroke(dp(3), color == 0xFFFFFFFF ? muted() : 0xFFFFFFFF);
            circle.setBackground(dot);
            circle.setContentDescription(Theme.NAMES[i]);
            circle.setOnClickListener(v -> setColor(color));
            FrameLayout slot = new FrameLayout(this);
            slot.addView(circle, new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
            circles.addView(slot, new LinearLayout.LayoutParams(0, dp(44), 1));
        }
        look.addView(circles, spaced(-1, 0, 10));

        LinearLayout other = card(page);
        Switch work = toggle(other, "Работать в фоне",
                getPreferences(MODE_PRIVATE).getBoolean("background", true));
        work.setOnCheckedChangeListener((v, on) -> {
            getPreferences(MODE_PRIVATE).edit().putBoolean("background", on).apply();
            if (on) startWork();
            else stopService(new Intent(this, KeepAlive.class));
        });
        button(other, "Отправить журнал", v -> share());

        ScrollView scroll = new ScrollView(this);
        scroll.addView(page);
        return scroll;
    }

    private void tab(int index) {
        View[] pages = {home, chatPage, albumScreen.view, plannerScreen.view, settings};
        boolean changed = index != tab || pages[index].getVisibility() != View.VISIBLE;
        tab = index;
        if (albumScreen.selecting()) albumScreen.select(false);
        memoryScreen.setVisibility(View.GONE);
        for (int i = 0; i < pages.length; i++) pages[i].setVisibility(i == index ? View.VISIBLE : View.GONE);
        if (changed) {
            pages[index].setAlpha(0);
            pages[index].animate().alpha(1).setDuration(220);
        }
        title.setText(new String[]{"Мои очки", "Чат ИИ", "Альбом", "Заметки", "Настройки"}[index]);
        selectButton.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
        if (index == 2) albumScreen.show();
        if (index == 3) plannerScreen.show();
        nav.select(index);
    }

    private void openMemory() {
        settings.setVisibility(View.GONE);
        memoryScreen.setVisibility(View.VISIBLE);
        title.setText("Память");
        showMemory();
    }

    @Override
    public void onBackPressed() {
        if (albumScreen.selecting()) albumScreen.select(false);
        else if (memoryScreen.getVisibility() == View.VISIBLE) tab(4);
        else if (tab != 0) tab(0);
        else super.onBackPressed();
    }

    private void showMemory() {
        memoryList.removeAllViews();
        memoryList.addView(text("Что я о вас помню", 18, ink()));
        if (memory.facts.isEmpty()) {
            memoryList.addView(text("Пока ничего. Скажите «запомни, что…» или добавьте ниже.", 15, muted()),
                    spaced(-1, 0, 10));
        }
        for (int i = 0; i < memory.facts.size(); i++) {
            int index = i;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(text(memory.facts.get(i), 16, ink()), new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(chip("Удалить", v -> {
                memory.facts.remove(index);
                memory.save();
                showMemory();
            }), spaced(-2, 8, 0));
            memoryList.addView(row, spaced(-1, 0, 12));
        }
        EditText add = new EditText(this);
        add.setHint("Например: меня зовут Саша");
        add.setTextColor(ink());
        add.setHintTextColor(muted());
        memoryList.addView(add, spaced(-1, 0, 16));
        button(memoryList, "Добавить", v -> {
            String fact = add.getText().toString().trim();
            if (fact.isEmpty()) return;
            memory.addFact(fact);
            showMemory();
        });
        button(memoryList, "Очистить разговор", v -> confirm("Очистить разговор?", () -> {
            memory.turns.clear();
            memory.save();
            showHistory();
            tab(1);
        }));
        button(memoryList, "Забыть всё обо мне", v -> confirm("Удалить всё, что я запомнил?", () -> {
            memory.facts.clear();
            memory.save();
            showMemory();
        }));
    }

    private void confirm(String title, Runnable yes) {
        new AlertDialog.Builder(this).setTitle(title)
                .setPositiveButton("Да", (d, w) -> yes.run())
                .setNegativeButton("Отмена", null).show();
    }

    private void showToggles() {
        modeChip.setText(detailedMode ? "Фото: подробное" : "Фото: быстрое");
        modelChip.setText(useCloud ? "Модель: Gemini" : "Модель: локальная");
        photoChip.setText(attachPhoto ? "✓ С фото" : "+ Фото");
        photoChip.setBackground(shape(attachPhoto ? Theme.alpha(0x33) : surface(), 24, attachPhoto ? accent() : line()));
    }

    private boolean working() {
        return recording || photoBusy || thinking || (tts != null && tts.isSpeaking());
    }

    private void showButton() {
        if (mainButton == null) return;
        boolean typed = question.getText().toString().trim().length() > 0;
        mainButton.setText(working() ? "■" : typed ? "↑" : "🎤");
        mainButton.setTextColor(recording ? 0xFFFFFFFF : Theme.onAccent());
        mainButton.setBackground(shape(recording ? 0xFFB3261E : accent(), 24, 0));
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            showButton();
            BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
            linkText.setText(ready ? "Очки подключены"
                    : adapter != null && !adapter.isEnabled() ? "Включите Bluetooth" : "Очки не подключены");
            batteryText.setText(ready && !battery.isEmpty() ? battery + "%" : "—");
            if (ready && !photoBusy && !recording && System.currentTimeMillis() - batteryAsked > 600000) {
                batteryAsked = System.currentTimeMillis();
                send(0x17, 0);
            }
            if (tab == 3) plannerScreen.tick();
            main.postDelayed(this, 300);
        }
    };

    private void pressMain() {
        if (recording) stopRecord();
        else if (working()) stopAnswer();
        else if (question.getText().toString().trim().length() > 0) textQuestion();
        else voiceQuestion(attachPhoto);
    }

    /** Adds a message to the chat and returns its text view, so that an answer can grow in it. */
    private TextView bubble(String value, boolean mine, Bitmap picture) {
        hint.setVisibility(View.GONE);
        LinearLayout box = column(0);
        if (mine) {
            box.setPadding(dp(14), dp(10), dp(14), dp(10));
            box.setBackground(shape(Theme.alpha(0x26), 22, 0));
        }
        if (picture != null) {
            android.widget.ImageView view = new android.widget.ImageView(this);
            view.setImageBitmap(picture);
            view.setAdjustViewBounds(true);
            box.addView(view, new LinearLayout.LayoutParams(dp(220), -2));
        }
        TextView t = text(value, 17, ink());
        t.setTextIsSelectable(true);
        t.setMaxWidth(dp(mine ? 280 : 360));
        box.addView(t);
        LinearLayout.LayoutParams p = spaced(-2, 0, 14);
        p.gravity = mine ? Gravity.END : Gravity.START;
        messages.addView(box, p);
        scrollDown();
        return t;
    }

    private void scrollDown() {
        chat.post(() -> chat.fullScroll(View.FOCUS_DOWN));
    }

    private void showHistory() {
        messages.removeAllViews();
        messages.addView(hint, spaced(-1, 0, 40));
        hint.setVisibility(View.VISIBLE);
        answerView = null;
        for (Memory.Turn turn : memory.turns) {
            bubble(turn.question, true, null);
            bubble(turn.answer, false, null);
        }
    }

    private void warn(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void say(String s) { // diagnostic log, sent with "Отправить журнал"
        log.append(s).append('\n');
        if (log.length() > 60000) log.delete(0, log.length() - 50000);
    }

    private static String hex(byte[] data) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < Math.min(data.length, 48); i++) s.append(String.format("%02x ", data[i]));
        if (data.length > 48) s.append("… (").append(data.length).append(" байт)");
        return s.toString();
    }

    // ---------- Connection ----------

    private void connect() {
        String[] needed = Build.VERSION.SDK_INT >= 31
                ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        for (String p : needed) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(needed, 1);
                return;
            }
        }
        BluetoothManager manager = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            status.setText("Включите Bluetooth");
            main.removeCallbacks(retry);
            main.postDelayed(retry, 10000);
            return;
        }
        close();
        startWork();
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) return;
        scanning = true;
        status.setText("Ищу очки…");
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        scanner.startScan(null, settings, scan);
        main.postDelayed(scanTimeout, 20000);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code != 1) return;
        for (int r : results) {
            if (r != PackageManager.PERMISSION_GRANTED) {
                status.setText("Нет разрешения на Bluetooth");
                return;
            }
        }
        if (results.length > 0) connect();
    }

    private final Runnable scanTimeout = () -> {
        if (scanning) {
            stopScan();
            status.setText("Ищу очки. Закройте StarGlasses, если он открыт");
            main.postDelayed(retry, 10000);
        }
    };

    private void stopScan() {
        main.removeCallbacks(scanTimeout);
        if (scanning && scanner != null) scanner.stopScan(scan);
        scanning = false;
    }

    private final ScanCallback scan = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult result) {
            main.post(() -> found(result));
        }

        @Override
        public void onScanFailed(int code) {
            main.post(() -> say("Ошибка поиска " + code));
        }
    };

    private void found(ScanResult result) {
        if (!scanning) return;
        BluetoothDevice device = result.getDevice();
        String name = result.getScanRecord() == null ? null : result.getScanRecord().getDeviceName();
        if (name == null) name = device.getName();
        List<ParcelUuid> services = result.getScanRecord() == null
                ? null : result.getScanRecord().getServiceUuids();
        boolean match = services != null && services.contains(new ParcelUuid(SERVICE));
        if (name != null) {
            String n = name.toUpperCase(Locale.ROOT);
            match = match || n.startsWith("CY03") || n.contains("EYEVUE");
        }
        if (!match) return;
        stopScan();
        lastDevice = device;
        say("Найдены: " + name + " " + device.getAddress());
        status.setText("Подключаюсь…");
        gatt = device.connectGatt(this, false, callback, BluetoothDevice.TRANSPORT_LE);
    }

    private void close() {
        stopLive();
        main.removeCallbacks(retry);
        stopScan();
        if (gatt != null) {
            gatt.disconnect();
            gatt.close();
            gatt = null;
        }
        ready = writing = recording = photoBusy = servicesRequested = false;
        main.removeCallbacks(autoStop);
        main.removeCallbacks(photoTimeout);
        afterPhoto = afterRecording = null;
        cancelDetailed();
        main.removeCallbacks(autoSync);
        syncing = false;
        if (!modelBusy()) thinking = false;
        queue.clear();
        commands.clear();
        files.clear();
    }

    /** Waits for the glasses to come back; no scanning needed, so it works with the screen off. */
    private void reconnect() {
        BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
        status.setText("Очки отключены, жду…");
        if (lastDevice != null && adapter != null && adapter.isEnabled()) {
            gatt = lastDevice.connectGatt(this, true, callback, BluetoothDevice.TRANSPORT_LE);
        }
        if (gatt == null) main.postDelayed(retry, 10000);
    }

    // ---------- Background ----------

    private void startWork() {
        if (!getPreferences(MODE_PRIVATE).getBoolean("background", true)) return;
        try {
            startForegroundService(new Intent(this, KeepAlive.class));
        } catch (RuntimeException e) {
            say("Фоновый режим не запустился: " + e);
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED
                && !getPreferences(MODE_PRIVATE).getBoolean("askedNotify", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("askedNotify", true).apply();
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2);
        }
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int code, int newState) {
            main.post(() -> {
                if (g != gatt) return;
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    g.requestMtu(512);
                    main.postDelayed(() -> discover(g), 3000);
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    say("Отключено, код " + code);
                    close();
                    reconnect();
                }
            });
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int code) {
            main.post(() -> {
                say("MTU " + mtu);
                discover(g);
            });
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int code) {
            main.post(() -> {
                if (g != gatt) return;
                for (BluetoothGattService s : g.getServices()) say("Служба " + s.getUuid());
                BluetoothGattService s = g.getService(SERVICE);
                if (s == null) {
                    warn("Нет нужной службы. Отправьте журнал");
                    return;
                }
                writeChar = s.getCharacteristic(WRITE);
                subscribe(g, NOTIFY);
            });
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int code) {
            main.post(() -> {
                if (g != gatt) return;
                UUID id = d.getCharacteristic().getUuid();
                say("Подписка " + id.toString().substring(4, 8) + ", код " + code);
                if (NOTIFY.equals(id)) subscribe(g, FILE);
                else onReady();
            });
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int code) {
            main.post(() -> {
                writing = false;
                main.postDelayed(MainActivity.this::pump, 60);
            });
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT < 33) receive(c.getUuid(), c.getValue().clone());
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            receive(c.getUuid(), value.clone());
        }
    };

    private void discover(BluetoothGatt g) {
        if (g != gatt || servicesRequested) return;
        servicesRequested = true;
        g.discoverServices();
    }

    private void subscribe(BluetoothGatt g, UUID id) {
        BluetoothGattCharacteristic c = g.getService(SERVICE).getCharacteristic(id);
        BluetoothGattDescriptor d = c == null ? null : c.getDescriptor(CCCD);
        if (d == null) {
            say("Нет канала " + id);
            return;
        }
        g.setCharacteristicNotification(c, true);
        d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        g.writeDescriptor(d);
    }

    private void onReady() {
        ready = true;
        status.setText("Подключено");
        battery = "";
        batteryAsked = System.currentTimeMillis();
        main.postDelayed(() -> {
            send(0x17, 0);   // battery
            send(0x55);      // firmware versions
            send(0x95);      // supported features
            send(0x44, 0x30, 0x01); // close a transfer left open earlier; this value keeps the files
            send(0x40);      // number of files on the glasses
        }, 1000);
    }

    private void send(int cmd, int... payload) {
        if (!ready) return;
        queue.add(Frames.command(cmd, payload));
        pump();
    }

    private void pump() {
        if (writing || queue.isEmpty() || gatt == null || writeChar == null) return;
        byte[] data = queue.poll();
        say("→ " + hex(data));
        writeChar.setValue(data);
        writing = gatt.writeCharacteristic(writeChar);
        if (!writing) say("Команда не отправлена");
    }

    // ---------- Incoming data ----------

    private void receive(UUID id, byte[] value) {
        main.post(() -> {
            if (NOTIFY.equals(id)) commands.add(value, this::onCommand);
            else if (FILE.equals(id)) files.add(value, this::onFile);
        });
    }

    private void onCommand(int cmd, byte[] p) {
        if (cmd == 0x46) {
            // The glasses start the microphone stream themselves after the wake word.
            if (!recording && System.currentTimeMillis() > ignoreWakeUntil) wake();
            if (recording) voice.add(p);
            return;
        }
        say(String.format("← %02x: %s", cmd, hex(p)));
        if (cmd == 0x25 && awaitingSsid) onSsid(p);
        if (cmd == 0x25 && awaitingLive) onLiveSsid(p);
        if (cmd == 0x45 && p.length > 9) {
            importing = p[9] == 1;
            // Open although the app is not transferring anything: close it.
            if (importing && wifi == null && live == null && !awaitingSsid && !photoBusy) send(0x44, 0x30, 0x01);
        }
        if (cmd == 0x23 || cmd == 0x34) main.removeCallbacks(autoSync); // recording has started
        if (cmd == 0x42 && p.length >= 2) onCount(((p[0] & 0xFF) << 8) | (p[1] & 0xFF));
        if (cmd == 0x97 && !recording) wake();
        if (cmd == 0x17) {
            StringBuilder digits = new StringBuilder(); // ASCII: "75", "100"
            for (byte b : p) {
                if (b < '0' || b > '9') break;
                digits.append((char) b);
            }
            if (digits.length() > 0) battery = digits.toString();
        }
    }

    private void onFile(int cmd, byte[] p) {
        if (!photoBusy) return;
        if (cmd == 0x97) {
            photo = new byte[0];
            photoChunks = 0;
        } else if (cmd == 0x98 && p.length > 4) {
            int offset = ((p[0] & 0xFF) << 24) | ((p[1] & 0xFF) << 16) | ((p[2] & 0xFF) << 8) | (p[3] & 0xFF);
            int size = p.length - 4;
            if (offset < 0 || offset > 4_000_000) return;
            if (photo.length < offset + size) photo = Arrays.copyOf(photo, offset + size);
            System.arraycopy(p, 4, photo, offset, size);
            photoChunks++;
        } else if (cmd == 0x99) {
            finishPhoto();
        }
    }

    // ---------- Tests ----------

    private final Runnable photoTimeout = () -> {
        say("Фото: время вышло");
        finishPhoto();
    };

    private final Runnable ssidTimeout = () -> {
        say("Очки не прислали имя Wi-Fi сети");
        if (syncing) finishSync(false);
        else finishDetailed(null);
    };

    private void takeDetailedPhoto() {
        if (Build.VERSION.SDK_INT < 29) {
            say("Подробное фото требует Android 10 или новее");
            afterPhoto = null;
            return;
        }
        WifiManager wm = getApplicationContext().getSystemService(WifiManager.class);
        if (!wm.isWifiEnabled()) {
            warn("Включите Wi-Fi на телефоне");
            afterPhoto = null;
            return;
        }
        photoBusy = true;
        photoStarted = System.currentTimeMillis();
        lastBitmap = null;
        if (importing) say("Очки в режиме передачи файлов, закрываю его");
        status.setText("Снимаю фото, это долго…");
        speak("Снимаю фото, подождите.");
        countBeforeShot = glassesCount;
        if (importing) {
            send(0x44, 0x30, 0x01);
            main.postDelayed(shoot, 1500);
        } else {
            shoot.run();
        }
    }

    private final Runnable askCount = () -> send(0x40);

    private final Runnable openWifiLater = () -> this.openWifi.run();

    private final Runnable shoot = () -> {
        shotAt = System.currentTimeMillis();
        send(0x22, 0x30); // stored on the glasses, full resolution
        main.postDelayed(askCount, 1800);
        main.postDelayed(openWifiLater, 2500);
    };

    private final Runnable openWifi = () -> {
        awaitingSsid = true;
        send(0x39, 0x30);
        main.postDelayed(ssidTimeout, 10000);
    };

    private void onSsid(byte[] p) {
        StringBuilder name = new StringBuilder();
        for (byte b : p) {
            if (b >= 0x20 && b < 0x7f) name.append((char) b);
            else if (name.length() >= 4) break;
        }
        String ssid = name.toString().trim();
        if (ssid.length() < 4) return;
        awaitingSsid = false;
        main.removeCallbacks(ssidTimeout);
        say("Сеть очков: " + ssid);
        wifi = new WifiPhoto(this, new WifiPhoto.Listener() {
            @Override
            public void note(String text) {
                say(text);
            }

            @Override
            public void done(byte[] jpeg) {
                if (syncing) finishSync(jpeg != null);
                else finishDetailed(jpeg);
            }
        });
        if (syncing) wifi.album = album;
        // The access point needs a while to appear after the command.
        if (!syncing) {
            wifi.shotAt = shotAt;
            wifi.skip = album;
            main.postDelayed(askCount, 8000); // the full photo may take a while to be stored
        }
        main.postDelayed(joinWifi = () -> {
            wifi.countGrew = !syncing && countBeforeShot >= 0 && glassesCount > countBeforeShot;
            if (!syncing) say("Файлов на очках: было " + countBeforeShot + ", стало " + glassesCount);
            wifi.join(ssid);
        }, 12000);
    }

    private Runnable joinWifi;

    // ---------- Live picture ----------

    private void startLive() {
        if (Build.VERSION.SDK_INT < 29) {
            warn("Нужен Android 10 или новее");
            return;
        }
        if (!ready) {
            warn("Сначала подключите очки");
            return;
        }
        if (live != null || liveDialog != null) return;
        if (photoBusy || thinking || recording || syncing) {
            warn("Дождитесь окончания текущего действия");
            return;
        }
        if (!getApplicationContext().getSystemService(WifiManager.class).isWifiEnabled()) {
            warn("Включите Wi-Fi на телефоне");
            return;
        }
        android.app.Dialog dialog = new android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout box = new FrameLayout(this);
        android.view.SurfaceView picture = new android.view.SurfaceView(this);
        box.addView(picture, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        TextView state = text("Включаю камеру…", 16, ink());
        state.setGravity(Gravity.CENTER);
        box.addView(state, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        TextView close = text("✕  Закрыть", 16, ink());
        close.setPadding(dp(20), dp(12), dp(20), dp(12));
        close.setBackground(shape(0x66000000, 28, line()));
        close.setOnClickListener(v -> dialog.dismiss());
        FrameLayout.LayoutParams bottom = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        bottom.bottomMargin = dp(28);
        box.addView(close, bottom);
        picture.getHolder().addCallback(new android.view.SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(android.view.SurfaceHolder holder) {
                if (liveDialog != dialog || live != null) return;
                live = new Live(MainActivity.this, holder.getSurface(), new Live.Listener() {
                    @Override
                    public void state(String value) {
                        state.setText(value);
                    }

                    @Override
                    public void size(int width, int height) {
                        // Keep the proportions of the camera inside the screen.
                        float scale = Math.min(box.getWidth() / (float) width, box.getHeight() / (float) height);
                        picture.setLayoutParams(new FrameLayout.LayoutParams(
                                (int) (width * scale), (int) (height * scale), Gravity.CENTER));
                    }

                    @Override
                    public void note(String value) {
                        say(value);
                    }
                });
                awaitingLive = true;
                send(0x67, 0x30);
                main.postDelayed(liveTimeout, 10000);
            }

            @Override
            public void surfaceChanged(android.view.SurfaceHolder holder, int format, int width, int height) {}

            @Override
            public void surfaceDestroyed(android.view.SurfaceHolder holder) {
                dialog.dismiss();
            }
        });
        dialog.setOnDismissListener(d -> stopLive());
        dialog.setContentView(box);
        liveDialog = dialog;
        photoBusy = true; // no photos, questions or file sync meanwhile
        dialog.show();
    }

    private final Runnable liveTimeout = () -> {
        if (!awaitingLive) return;
        warn("Очки не включили трансляцию");
        stopLive();
    };

    private void onLiveSsid(byte[] p) {
        StringBuilder name = new StringBuilder();
        for (byte b : p) {
            if (b >= 0x20 && b < 0x7f) name.append((char) b);
            else if (name.length() >= 4) break;
        }
        String ssid = name.toString().trim();
        if (ssid.length() < 4 || live == null) return;
        awaitingLive = false;
        main.removeCallbacks(liveTimeout);
        say("Сеть очков: " + ssid);
        Live current = live;
        main.postDelayed(() -> {
            if (live == current) current.join(ssid);
        }, 4000); // the access point needs a moment to appear
    }

    private void stopLive() {
        if (liveDialog == null) return;
        android.app.Dialog dialog = liveDialog;
        liveDialog = null;
        main.removeCallbacks(liveTimeout);
        awaitingLive = false;
        if (live != null) {
            live.stop();
            live = null;
            send(0x44, 0x30, 0x01); // end of the session, nothing is deleted
        }
        photoBusy = false;
        dialog.dismiss();
    }

    private void cancelDetailed() {
        main.removeCallbacks(askCount);
        main.removeCallbacks(openWifi);
        main.removeCallbacks(shoot);
        main.removeCallbacks(openWifiLater);
        main.removeCallbacks(ssidTimeout);
        if (joinWifi != null) main.removeCallbacks(joinWifi);
        if (wifi != null) wifi.cancel();
        wifi = null;
        awaitingSsid = false;
    }

    private void finishDetailed(byte[] jpeg) {
        boolean deleted = wifi != null && wifi.deleted;
        cancelDetailed();
        send(0x44, 0x30, 0x01); // close the session; this value never wipes the glasses
        if (deleted) main.removeCallbacks(autoSync); // nothing new is left from this shot
        send(0x40);
        if (jpeg != null) say(deleted ? "Фото для ИИ удалено с очков" : "Фото для ИИ осталось на очках");
        photoBusy = false;
        Bitmap b = null;
        if (jpeg != null) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 2;
            b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);
        }
        say("Подробное фото за " + (System.currentTimeMillis() - photoStarted) / 1000 + " с"
                + (b == null ? ": не получено" : ", " + b.getWidth() + "x" + b.getHeight()));
        usePhoto(b);
    }

    // ---------- Album ----------

    private void onCount(int count) {
        glassesCount = count;
        int known = getPreferences(MODE_PRIVATE).getInt("synced", 0);
        if (count < known) getPreferences(MODE_PRIVATE).edit().putInt("synced", count).apply();
        if (count <= known || !getPreferences(MODE_PRIVATE).getBoolean("autoSync", true)) return;
        main.removeCallbacks(autoSync);
        main.postDelayed(autoSync, 15000); // let a series of shots finish
    }

    private void startSync(boolean manual) {
        main.removeCallbacks(autoSync);
        String problem = null;
        WifiManager wm = getApplicationContext().getSystemService(WifiManager.class);
        if (!ready) problem = "Сначала подключите очки";
        else if (Build.VERSION.SDK_INT < 29) problem = "Нужен Android 10 или новее";
        else if (!wm.isWifiEnabled()) problem = "Включите Wi-Fi, чтобы выгрузить файлы";
        if (problem != null) {
            warn(problem);
            return;
        }
        if (syncing) return;
        if (photoBusy || recording || thinking || (tts != null && tts.isSpeaking())) {
            main.postDelayed(autoSync, 10000);
            return;
        }
        // Counted as tried: a failure must not open the glasses' Wi-Fi again and again.
        if (glassesCount >= 0) getPreferences(MODE_PRIVATE).edit().putInt("synced", glassesCount).apply();
        syncing = true;
        photoBusy = true;
        wakeLock.acquire(180000);
        status.setText("Выгружаю файлы с очков…");
        openWifi.run();
    }

    private void finishSync(boolean ok) {
        int saved = wifi == null ? 0 : wifi.saved;
        cancelDetailed();
        send(0x44, 0x30, 0x01); // keep the files on the glasses
        syncing = false;
        photoBusy = false;
        String result = ok ? "Выгружено новых файлов: " + saved
                : "Не выгрузилось. Добавьте приложение в исключения VPN и попробуйте снова";
        say(result);
        if (!ok) warn(result);
        albumScreen.refresh();
    }

    private void usePhoto(Bitmap b) {
        lastBitmap = b;
        lastJpeg = null;
        if (b != null) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 95, out);
            lastJpeg = out.toByteArray();
        }
        Runnable next = afterPhoto;
        afterPhoto = null;
        if (next != null) {
            if (lastJpeg != null) next.run();
            else warn("Фото не получилось, попробуйте ещё раз");
        }
    }

    private void takePhoto() {
        if (!ready || photoBusy) return;
        if (detailedMode) {
            takeDetailedPhoto();
            return;
        }
        photoBusy = true;
        photo = new byte[0];
        photoChunks = 0;
        files.clear();
        lastBitmap = null;
        send(0x22, 0x31); // preview only, nothing is stored on the glasses
        main.postDelayed(photoTimeout, 12000);
    }

    private void finishPhoto() {
        main.removeCallbacks(photoTimeout);
        photoBusy = false;
        Bitmap b = BitmapFactory.decodeByteArray(photo, 0, photo.length);
        say("Фото: кусков " + photoChunks + ", байт " + photo.length
                + (b == null ? ", не открылось" : ", " + b.getWidth() + "x" + b.getHeight()));
        usePhoto(b);
    }

    private boolean stopping;

    private void startRecord() {
        voice.clear();
        recording = true;
        stopping = false;
        status.setText("Говорите… (нажмите ещё раз, чтобы закончить)");
        send(0x57, 0);
        main.postDelayed(autoStop, 15000);
    }

    private void stopRecord() {
        if (!recording || stopping) return;
        stopping = true;
        main.removeCallbacks(autoStop);
        send(0x56, 0);
        main.postDelayed(this::finishRecording, 500);
        ignoreWakeUntil = System.currentTimeMillis() + 3000;
    }

    private File recordingFile() {
        return new File(getCacheDir(), "mic.ogg");
    }

    private void finishRecording() {
        recording = false;
        status.setText("Запись окончена");
        int bytes = 0;
        for (byte[] p : voice) bytes += p.length;
        say("Микрофон: пакетов " + voice.size() + ", байт " + bytes);
        lastWav = null;
        Runnable next = afterRecording;
        afterRecording = null;
        if (voice.isEmpty()) return;
        try {
            try (FileOutputStream out = new FileOutputStream(recordingFile())) {
                Ogg.write(out, voice);
            }
            lastWav = Audio.toWav(recordingFile());
        } catch (Exception e) {
            say("Ошибка записи: " + e);
            return;
        }
        if (next != null) next.run();
    }

    // ---------- Model ----------

    private File modelFile() {
        return new File(getExternalFilesDir(null), MODEL_NAME);
    }

    private void download() {
        if (getPreferences(MODE_PRIVATE).getLong("download", -1) != -1) {
            say("Модель уже скачивается");
            return;
        }
        if (modelFile().exists()) {
            say("Модель уже скачана");
            return;
        }
        if (getExternalFilesDir(null).getUsableSpace() < 3_500_000_000L) {
            modelStatus.setText("Освободите хотя бы 3,5 ГБ памяти");
            return;
        }
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(MODEL_URL))
                .setTitle("Gemma 4 E2B")
                .setAllowedOverMetered(false)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(this, null, MODEL_NAME);
        long id = getSystemService(DownloadManager.class).enqueue(request);
        getPreferences(MODE_PRIVATE).edit().putLong("download", id).apply();
        main.removeCallbacks(downloadPoll);
        main.post(downloadPoll);
    }

    private final Runnable downloadPoll = new Runnable() {
        @Override
        public void run() {
            long id = getPreferences(MODE_PRIVATE).getLong("download", -1);
            if (id == -1) {
                if (useCloud) showModel();
                else modelStatus.setText(modelFile().exists() ? "Модель скачана" : "Модель не скачана");
                return;
            }
            DownloadManager manager = getSystemService(DownloadManager.class);
            try (Cursor c = manager.query(new DownloadManager.Query().setFilterById(id))) {
                if (c == null || !c.moveToFirst()) {
                    forget(manager, id, "Загрузка отменена");
                    return;
                }
                int state = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                long done = c.getLong(c.getColumnIndexOrThrow(
                        DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                if (state == DownloadManager.STATUS_SUCCESSFUL) {
                    getPreferences(MODE_PRIVATE).edit().remove("download").apply();
                    modelStatus.setText("Модель скачана");
                    ensureModel();
                    return;
                }
                if (state == DownloadManager.STATUS_FAILED) {
                    int reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON));
                    forget(manager, id, "Ошибка загрузки " + reason);
                    return;
                }
                modelStatus.setText("Скачано " + done / 1_000_000 + " МБ из ~2600"
                        + (state == DownloadManager.STATUS_PAUSED ? " (пауза, нужен Wi-Fi)" : ""));
            }
            main.postDelayed(this, 2000);
        }
    };

    private void forget(DownloadManager manager, long id, String text) {
        manager.remove(id);
        getPreferences(MODE_PRIVATE).edit().remove("download").apply();
        modelStatus.setText(text);
        say(text);
    }

    private void loadModel(boolean gpu) {
        if (brain.loading || brain.busy) return;
        usingGpu = gpu;
        modelStatus.setText("Загружаю модель, это может занять минуту…");
        getPreferences(MODE_PRIVATE).edit().putBoolean("loading", true).commit();
        brain.load(this, modelFile(), gpu);
    }

    private boolean modelBusy() {
        return useCloud ? cloud.busy : brain.busy;
    }

    private void showModel() {
        if (useCloud) {
            modelStatus.setText("");
        } else {
            modelStatus.setText(brain.ready ? "Модель готова" : brain.loading ? "Загружаю модель…"
                    : modelFile().exists() ? "Локальная модель не загружена" : "Модель не скачана");
        }
    }

    @Override
    public void loaded(boolean ok, String info) {
        getPreferences(MODE_PRIVATE).edit().putBoolean("loading", false).apply();
        modelStatus.setText(ok ? "Модель готова" : "Модель не загрузилась, см. журнал");
        if (useCloud) showModel();
        say(info);
        if (!ok && usingGpu && !useCloud) loadModel(false);
    }

    // ---------- Questions ----------

    private boolean canAsk(boolean needsGlasses) {
        if (syncing) {
            warn("Идёт выгрузка файлов. ■ — отменить");
            return false;
        }
        if (useCloud && cloud.key.isEmpty()) {
            warn("Добавьте ключ Gemini в настройках");
            return false;
        }
        if (!useCloud && !brain.ready) {
            warn("Модель ещё не готова");
            return false;
        }
        if (needsGlasses && !ready) {
            warn("Сначала подключитесь к очкам");
            return false;
        }
        return !thinking && !modelBusy() && !recording && !photoBusy;
    }

    private void wake() {
        ignoreWakeUntil = System.currentTimeMillis() + 3000;
        say("Сигнал от очков: голосовая активация");
        wakeLock.acquire(120000);
        if (!canAsk(true)) {
            send(0x56, 0); // close the stream we are not going to use
            return;
        }
        tts.stop();
        // Whether a photo is needed is decided from the words, see route().
        afterRecording = () -> ask(null, null, lastWav);
        voice.clear();
        recording = true;
        stopping = false;
        status.setText("Слушаю…");
        main.postDelayed(autoStop, 6000);
    }

    private void voiceQuestion(boolean photoToo) {
        if (recording) {
            stopRecord();
            return;
        }
        if (!canAsk(true)) return;
        tts.stop();
        if (photoToo && detailedMode) {
            afterRecording = () -> {
                byte[] wav = lastWav;
                status.setText("Снимаю, не отводите взгляд…");
                afterPhoto = () -> ask(null, lastJpeg, wav);
                takePhoto();
            };
            startRecord();
            return;
        }
        Runnable listen = () -> {
            byte[] jpeg = photoToo ? lastJpeg : null;
            afterRecording = () -> ask(null, jpeg, lastWav);
            startRecord();
        };
        if (photoToo) {
            status.setText("Снимаю…");
            afterPhoto = listen;
            takePhoto();
        } else {
            listen.run();
        }
    }

    private void textQuestion() {
        String text = question.getText().toString().trim();
        if (text.isEmpty()) return;
        Commands.Command command = Commands.parse(text);
        if (command != null && !thinking && !recording) {
            question.setText("");
            run(command, text);
            return;
        }
        if (!canAsk(attachPhoto)) return;
        question.setText("");
        if (attachPhoto) {
            status.setText("Снимаю…");
            afterPhoto = () -> ask(text, lastJpeg, null);
            takePhoto();
        } else {
            ask(text, null, null);
        }
    }

    private static final Pattern REMEMBER = Pattern.compile(
            "(?iu)^\\W*(?:пожалуйста\\W+)?запомни(?:те)?[\\s,:.\\-—]+(?:что\\s+)?(.+)$", Pattern.DOTALL);

    /** A spoken question is written down first, so that it can be shown and remembered. */
    private void ask(String text, byte[] jpeg, byte[] wav) {
        thinking = true;
        int number = ++questionNumber;
        answer.setLength(0);
        sentence.setLength(0);
        answerView = null;
        askedAt = System.currentTimeMillis();
        Bitmap picture = jpeg == null ? null : lastBitmap;
        if (wav == null) {
            route(text, jpeg, picture);
            return;
        }
        status.setText("Разбираю, что вы сказали…");
        Brain.Heard onHeard = heard -> {
            if (number != questionNumber) return;
            String said = heard.trim();
            say("Распознано: " + said);
            if (said.isEmpty()) {
                thinking = false;
                speak("Не расслышал, повторите.");
                return;
            }
            route(said, jpeg, picture);
        };
        if (useCloud) cloud.transcribe(wav, onHeard);
        else brain.transcribe(wav, onHeard);
    }

    /** Notes, timers and alarms are done by the app itself. */
    private void run(Commands.Command c, String said) {
        String reply;
        if (c.kind >= Commands.ASK_TIMER) {
            reply = tell(c);
        } else if (c.kind == Commands.NOTE) {
            if (c.text.isEmpty()) {
                reply = "Что записать? Скажите всё одной фразой.";
            } else {
                planner.addNote(c.text);
                reply = "Записал в заметки.";
            }
        } else if (c.kind == Commands.TIMER) {
            if (c.seconds < 0) {
                reply = "Не понял, на сколько поставить таймер.";
            } else {
                planner.timer(c.seconds);
                reply = "Таймер на " + Planner.lengthText(c.seconds) + " поставлен.";
            }
        } else if (c.hour < 0) {
            reply = "Не понял, на какое время будильник.";
        } else {
            planner.alarm(c.hour, c.minute);
            reply = String.format(Locale.ROOT, "Будильник на %d:%02d поставлен.", c.hour, c.minute);
        }
        currentQuestion = said;
        bubble(said, true, null);
        bubble(reply, false, null);
        speak(reply);
        thinking = false;
        if (tab == 3) plannerScreen.show();
        startWork();
        say("Команда: " + said + " → " + reply);
    }

    /** Answers about timers, alarms and notes from what is stored. */
    private String tell(Commands.Command c) {
        if (c.kind == Commands.ASK_TIMER || c.kind == Commands.ASK_ALARM) {
            boolean alarm = c.kind == Commands.ASK_ALARM;
            List<String> found = new ArrayList<>();
            long now = System.currentTimeMillis();
            for (Planner.Ring r : planner.rings()) {
                if (r.alarm != alarm || r.at <= now) continue;
                found.add(alarm ? Planner.clockText(r.at) : Planner.lengthText((r.at - now + 999) / 1000));
            }
            if (found.isEmpty()) return alarm ? "Будильник не стоит." : "Таймер не стоит.";
            String all = android.text.TextUtils.join(", и ", found);
            return alarm ? "Будильник стоит на " + all + "." : "До конца таймера осталось " + all + ".";
        }
        List<String> notes = new ArrayList<>(planner.notes());
        java.util.Collections.reverse(notes); // the first note is the oldest
        if (notes.isEmpty()) return "Заметок пока нет.";
        if (c.kind == Commands.COUNT_NOTES) return "Всего заметок: " + notes.size() + ".";
        if (c.kind == Commands.READ_NOTE) {
            int n = c.number == Commands.LAST ? notes.size() : c.number;
            if (n < 1 || n > notes.size()) return "Такой заметки нет, всего заметок: " + notes.size() + ".";
            return "Заметка " + n + ": " + notes.get(n - 1);
        }
        StringBuilder all = new StringBuilder("Всего заметок: " + notes.size() + ".");
        for (int i = 0; i < notes.size(); i++) all.append(" Заметка ").append(i + 1).append(": ").append(notes.get(i)).append('.');
        return all.toString();
    }

    /** Takes a photo first when the words ask for one and none is attached yet. */
    private void route(String text, byte[] jpeg, Bitmap picture) {
        Commands.Command command = Commands.parse(text);
        if (command != null) {
            run(command, text);
            return;
        }
        if (jpeg != null || !ready || photoBusy || REMEMBER.matcher(text).matches()
                || !PhotoIntent.wants(text)) {
            respond(text, jpeg, picture);
            return;
        }
        say("Нужно фото по смыслу вопроса");
        thinking = false; // the camera has its own busy flag
        afterPhoto = () -> {
            thinking = true;
            askedAt = System.currentTimeMillis();
            respond(text, lastJpeg, lastBitmap);
        };
        status.setText("Снимаю…");
        if (!detailedMode) speak("Снимаю.");
        takePhoto();
    }

    private void respond(String text, byte[] jpeg, Bitmap picture) {
        currentQuestion = text;
        answerView = null;
        bubble(text, true, picture);
        Matcher remember = REMEMBER.matcher(text);
        if (jpeg == null && remember.matches()) {
            memory.addFact(remember.group(1).trim());
            bubble("Запомнил.", false, null);
            speak("Запомнил.");
            thinking = false;
            status.setText("Сохранено в памяти");
            return;
        }
        answer.setLength(0);
        sentence.setLength(0);
        answerView = bubble("…", false, null);
        status.setText("Думаю…");
        firstChunk = true;
        String instruction = "Ты голосовой помощник в умных очках. Отвечай по-русски, коротко, "
                + "1-3 предложения, без списков и значков. Фото с камеры может быть нечётким: "
                + "не придумывай предметы, а если не уверен, так и скажи. "
                + "Заметки, таймеры и будильники делает само приложение, а не ты: не говори, что записал "
                + "или поставил что-то. Если об этом просят, подскажи сказать «запиши в заметки …», "
                + "«поставь таймер на …» или «поставь будильник на …»." + memory.forPrompt();
        if (useCloud) cloud.ask(text, jpeg, instruction);
        else brain.ask(text, jpeg, instruction);
    }

    @Override
    public void chunk(String text) {
        if (text.isEmpty()) return;
        if (firstChunk) {
            firstChunk = false;
            say("Первые слова через " + (System.currentTimeMillis() - askedAt) / 1000.0 + " с");
            status.setText("Отвечаю…");
        }
        answer.append(text);
        if (answerView != null) answerView.setText(answer);
        scrollDown();
        sentence.append(text.replace("*", "").replace("#", ""));
        String t = sentence.toString();
        int cut = Math.max(Math.max(t.lastIndexOf(". "), t.lastIndexOf('!')),
                Math.max(t.lastIndexOf('?'), t.lastIndexOf('\n')));
        if (cut >= 0) {
            speak(t.substring(0, cut + 1));
            sentence.delete(0, cut + 1);
        }
    }

    @Override
    public void finished(String error) {
        thinking = false;
        speak(sentence.toString());
        sentence.setLength(0);
        if (answer.length() > 0) memory.addTurn(currentQuestion, answer.toString());
        else if (answerView != null) answerView.setText("Не получилось ответить.");
        if (error != null && useCloud) {
            if (answer.length() == 0) bubble(error, false, null);
            speak("Не получилось получить ответ.");
        }
        status.setText(error == null ? "Готово" : useCloud ? error : "Ошибка ответа, отправьте журнал");
        say(error == null
                ? "Ответ за " + (System.currentTimeMillis() - askedAt) / 1000.0 + " с: " + answer
                : "Ошибка ответа: " + error);
    }

    private void speak(String text) {
        if (ttsReady && !text.trim().isEmpty()) {
            tts.speak(text, TextToSpeech.QUEUE_ADD, null, "answer");
        }
    }

    private void stopAnswer() {
        brain.cancel();
        cloud.cancel();
        questionNumber++;
        if (!brain.busy || answerView == null) thinking = false;
        afterPhoto = null;
        if (wifi != null || awaitingSsid) {
            cancelDetailed();
            send(0x44, 0x30, 0x01);
            photoBusy = false;
            syncing = false;
            afterPhoto = null;
            status.setText("Отменено");
            albumScreen.refresh();
        }
        sentence.setLength(0);
        if (tts != null) tts.stop();
    }

    private void share() {
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, log.toString());
        startActivity(Intent.createChooser(i, "Отправить журнал"));
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        close();
        brain.close();
        cloud.cancel();
        stopService(new Intent(this, KeepAlive.class));
        wakeLock.release();
        if (tts != null) tts.shutdown();
        
        super.onDestroy();
    }
}
