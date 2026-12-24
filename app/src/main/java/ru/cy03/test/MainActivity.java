package ru.cy03.test;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.database.Cursor;
import android.net.Uri;
import android.widget.CheckBox;
import android.widget.RadioButton;
import android.widget.RadioGroup;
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
import android.media.MediaPlayer;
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
    private final StringBuilder answer = new StringBuilder();
    private final StringBuilder sentence = new StringBuilder();
    private Runnable afterPhoto, afterRecording;
    private byte[] lastJpeg, lastWav;
    private EditText question;
    private CheckBox withPhoto, useGpu, wakePhoto;
    private long ignoreWakeUntil, photoStarted;
    private RadioButton detailed;
    private WifiPhoto wifi;
    private boolean awaitingSsid;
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

    private TextView status, logView;
    private ImageView image;
    private TextToSpeech tts;
    private boolean ttsReady;
    private MediaPlayer player;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        status = new TextView(this);
        status.setTextSize(18);
        status.setText("Не подключено");
        root.addView(status);
        button(root, "Подключиться к очкам", v -> connect());

        modelStatus = new TextView(this);
        root.addView(modelStatus);
        button(root, "Скачать модель (2,6 ГБ, по Wi-Fi)", v -> download());
        useGpu = new CheckBox(this);
        useGpu.setText("Ускорять на GPU (если вылетает, выключите)");
        root.addView(useGpu);
        button(root, "Загрузить модель в память", v -> loadModel());

        RadioGroup modes = new RadioGroup(this);
        RadioButton fast = new RadioButton(this);
        fast.setText("Быстрое фото (несколько секунд)");
        fast.setId(View.generateViewId());
        detailed = new RadioButton(this);
        detailed.setText("Подробное фото по Wi-Fi (дольше)");
        detailed.setId(View.generateViewId());
        modes.addView(fast);
        modes.addView(detailed);
        modes.check(fast.getId());
        root.addView(modes);
        wakePhoto = new CheckBox(this);
        wakePhoto.setText("По «Hey Star» ещё и делать фото");
        root.addView(wakePhoto);
        button(root, "🎤 Спросить голосом / стоп", v -> voiceQuestion(false));
        button(root, "📷🎤 Фото + вопрос голосом / стоп", v -> voiceQuestion(true));
        button(root, "👁 Что я вижу?", v -> lookAndDescribe());
        question = new EditText(this);
        question.setHint("Вопрос текстом");
        root.addView(question);
        withPhoto = new CheckBox(this);
        withPhoto.setText("Приложить фото с очков");
        root.addView(withPhoto);
        button(root, "Спросить текстом", v -> textQuestion());
        button(root, "⏹ Остановить ответ", v -> stopAnswer());
        answerView = new TextView(this);
        answerView.setTextSize(18);
        answerView.setTextIsSelectable(true);
        root.addView(answerView);
        button(root, "Прослушать мой вопрос", v -> play());
        button(root, "Отправить журнал", v -> share());

        image = new ImageView(this);
        image.setAdjustViewBounds(true);
        root.addView(image, new LinearLayout.LayoutParams(-1, -2));
        logView = new TextView(this);
        logView.setTextSize(11);
        logView.setTextIsSelectable(true);
        root.addView(logView);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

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
    }

    private void button(LinearLayout root, String text, View.OnClickListener action) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(action);
        root.addView(b, new LinearLayout.LayoutParams(-1, -2));
    }

    private void say(String s) {
        log.append(s).append('\n');
        if (log.length() > 60000) log.delete(0, log.length() - 50000);
        logView.setText(log.length() > 6000 ? log.substring(log.length() - 6000) : log);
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
            return;
        }
        close();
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
            status.setText("Очки не найдены. Закройте StarGlasses и попробуйте снова");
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
        say("Найдены: " + name + " " + device.getAddress());
        status.setText("Подключаюсь…");
        gatt = device.connectGatt(this, false, callback, BluetoothDevice.TRANSPORT_LE);
    }

    private void close() {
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
        queue.clear();
        commands.clear();
        files.clear();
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
                    status.setText("Отключено. Нажмите «Подключиться»");
                    close();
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
                    status.setText("Нет нужной службы. Отправьте журнал");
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
        main.postDelayed(() -> {
            send(0x17, 0);   // battery
            send(0x55);      // firmware versions
            send(0x95);      // supported features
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
        if (cmd == 0x97 && !recording) wake();
        if (cmd == 0x17 && p.length >= 2) {
            status.setText("Подключено, заряд " + ((p[0] & 0x0F) * 10 + (p[1] & 0x0F)) + "%");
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
        finishDetailed(null);
    };

    private void takeDetailedPhoto() {
        if (Build.VERSION.SDK_INT < 29) {
            say("Подробное фото требует Android 10 или новее");
            afterPhoto = null;
            return;
        }
        WifiManager wm = getApplicationContext().getSystemService(WifiManager.class);
        if (!wm.isWifiEnabled()) {
            status.setText("Включите Wi-Fi на телефоне");
            afterPhoto = null;
            return;
        }
        photoBusy = true;
        photoStarted = System.currentTimeMillis();
        image.setImageDrawable(null);
        status.setText("Подробное фото, это долго…");
        speak("Снимаю подробное фото, подождите.");
        send(0x22, 0x30); // stored on the glasses, full resolution
        main.postDelayed(openWifi, 2500);
    }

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
                finishDetailed(jpeg);
            }
        });
        // The access point needs a while to appear after the command.
        main.postDelayed(joinWifi = () -> wifi.join(ssid), 12000);
    }

    private Runnable joinWifi;

    private void cancelDetailed() {
        main.removeCallbacks(openWifi);
        main.removeCallbacks(ssidTimeout);
        if (joinWifi != null) main.removeCallbacks(joinWifi);
        if (wifi != null) wifi.cancel();
        wifi = null;
        awaitingSsid = false;
    }

    private void finishDetailed(byte[] jpeg) {
        cancelDetailed();
        send(0x44, 0x30, 0x01); // close the session, keep the files on the glasses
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

    private void usePhoto(Bitmap b) {
        image.setImageBitmap(b);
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
            else status.setText("Фото не получилось, попробуйте ещё раз");
        }
    }

    private void takePhoto() {
        if (!ready || photoBusy) return;
        if (detailed.isChecked()) {
            takeDetailedPhoto();
            return;
        }
        photoBusy = true;
        photo = new byte[0];
        photoChunks = 0;
        files.clear();
        image.setImageDrawable(null);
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

    private void play() {
        if (lastWav == null) {
            say("Сначала задайте вопрос голосом");
            return;
        }
        try {
            File file = new File(getCacheDir(), "mic.wav");
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(lastWav);
            }
            if (player != null) player.release();
            player = new MediaPlayer();
            player.setDataSource(file.getAbsolutePath());
            player.prepare();
            player.start();
        } catch (Exception e) {
            say("Не удалось проиграть: " + e);
        }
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
                modelStatus.setText(modelFile().exists() ? "Модель скачана" : "Модель не скачана");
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

    private void loadModel() {
        if (getPreferences(MODE_PRIVATE).getLong("download", -1) != -1 || !modelFile().exists()) {
            modelStatus.setText("Сначала дождитесь загрузки модели");
            return;
        }
        if (brain.loading || brain.busy) return;
        modelStatus.setText("Загружаю модель, это может занять минуту…");
        brain.load(this, modelFile(), useGpu.isChecked());
    }

    @Override
    public void loaded(boolean ok, String info) {
        modelStatus.setText(info);
        say(info);
    }

    // ---------- Questions ----------

    private boolean canAsk(boolean needsGlasses) {
        if (!brain.ready) {
            status.setText("Сначала загрузите модель в память");
            return false;
        }
        if (needsGlasses && !ready) {
            status.setText("Сначала подключитесь к очкам");
            return false;
        }
        return !brain.busy && !recording && !photoBusy;
    }

    private void wake() {
        ignoreWakeUntil = System.currentTimeMillis() + 3000;
        say("Сигнал от очков: голосовая активация");
        if (!canAsk(true)) {
            send(0x56, 0); // close the stream we are not going to use
            return;
        }
        tts.stop();
        boolean photoToo = wakePhoto.isChecked();
        afterRecording = () -> {
            byte[] wav = lastWav;
            if (photoToo) {
                status.setText("Снимаю…");
                afterPhoto = () -> ask(null, lastJpeg, wav);
                takePhoto();
            } else {
                ask(null, null, wav);
            }
        };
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
        if (photoToo && detailed.isChecked()) {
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

    private void lookAndDescribe() {
        if (!canAsk(true)) return;
        status.setText("Снимаю…");
        afterPhoto = () -> ask("Где снято это фото и какие предметы на нём видны? Перечисли самые заметные, "
                + "только те, в которых уверен.", lastJpeg, null);
        takePhoto();
    }

    private void textQuestion() {
        String text = question.getText().toString().trim();
        if (text.isEmpty() || !canAsk(withPhoto.isChecked())) return;
        if (withPhoto.isChecked()) {
            status.setText("Снимаю…");
            afterPhoto = () -> ask(text, lastJpeg, null);
            takePhoto();
        } else {
            ask(text, null, null);
        }
    }

    private void ask(String text, byte[] jpeg, byte[] wav) {
        answer.setLength(0);
        sentence.setLength(0);
        answerView.setText("");
        status.setText("Думаю…");
        askedAt = System.currentTimeMillis();
        firstChunk = true;
        brain.ask(text, jpeg, wav);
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
        answerView.setText(answer);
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
        speak(sentence.toString());
        sentence.setLength(0);
        status.setText(error == null ? "Готово" : "Ошибка ответа, отправьте журнал");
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
        if (wifi != null || awaitingSsid) {
            cancelDetailed();
            send(0x44, 0x30, 0x01);
            photoBusy = false;
            afterPhoto = null;
            status.setText("Отменено");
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
        if (tts != null) tts.shutdown();
        if (player != null) player.release();
        super.onDestroy();
    }
}
