package ru.cy03.test;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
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
public class MainActivity extends Activity {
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
        button(root, "1. Подключиться к очкам", v -> connect());
        button(root, "2. Сделать фото", v -> takePhoto());
        button(root, "3. Записать микрофон (5 сек)", v -> record());
        button(root, "4. Прослушать запись", v -> play());
        button(root, "5. Проверить озвучку", v -> speak());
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
            if (recording) voice.add(p);
            return;
        }
        say(String.format("← %02x: %s", cmd, hex(p)));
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

    private void takePhoto() {
        if (!ready || photoBusy) return;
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
        image.setImageBitmap(b);
    }

    private void record() {
        if (!ready || recording) return;
        voice.clear();
        recording = true;
        status.setText("Говорите…");
        send(0x57, 0);
        main.postDelayed(() -> {
            send(0x56, 0);
            main.postDelayed(this::finishRecording, 500);
        }, 5000);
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
        if (voice.isEmpty()) return;
        say("Первый пакет: " + hex(voice.get(0)));
        try (FileOutputStream out = new FileOutputStream(recordingFile())) {
            Ogg.write(out, voice);
        } catch (Exception e) {
            say("Ошибка записи: " + e);
        }
    }

    private void play() {
        if (!recordingFile().exists()) {
            say("Сначала сделайте запись");
            return;
        }
        try {
            if (player != null) player.release();
            player = new MediaPlayer();
            player.setDataSource(recordingFile().getAbsolutePath());
            player.prepare();
            player.start();
        } catch (Exception e) {
            say("Не удалось проиграть: " + e);
        }
    }

    private void speak() {
        if (!ttsReady) {
            say("Синтезатор речи не готов");
            return;
        }
        tts.speak("Привет! Если вы слышите это в очках, звук работает.",
                TextToSpeech.QUEUE_FLUSH, null, "test");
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
        if (tts != null) tts.shutdown();
        if (player != null) player.release();
        super.onDestroy();
    }
}
