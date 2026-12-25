package ru.cy03.test;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.tts.TextToSpeech;

import java.util.Locale;

/** The phone plays a sound until "Стоп" (a minute at most), the glasses say once what happened. */
public class RingService extends Service {
    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaPlayer melody;
    private TextToSpeech tts;
    private String words = "";

    private final Runnable speak = new Runnable() {
        @Override
        public void run() {
            if (tts != null) tts.speak(words, TextToSpeech.QUEUE_FLUSH, null, "ring");
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || "stop".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean alarm = intent.getBooleanExtra("alarm", false);
        words = alarm ? "Будильник. Уже " + Planner.clockText(System.currentTimeMillis()) : "Время таймера вышло.";
        NotificationManager manager = getSystemService(NotificationManager.class);
        // The old channel had its own sound, which also went to the glasses.
        manager.deleteNotificationChannel("ring");
        NotificationChannel channel = new NotificationChannel("ring2", "Таймеры и будильники",
                NotificationManager.IMPORTANCE_HIGH);
        channel.setSound(null, null);
        manager.createNotificationChannel(channel);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, RingService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "ring2")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(alarm ? "Будильник" : "Таймер")
                .setContentText("Нажмите, чтобы выключить")
                .setContentIntent(stop)
                .addAction(new Notification.Action.Builder(null, "Стоп", stop).build())
                .setOngoing(true)
                .build();
        startForeground(7, n);
        quiet();
        play(alarm);
        tts = new TextToSpeech(this, code -> {
            if (code != TextToSpeech.SUCCESS || tts == null) return;
            tts.setLanguage(new Locale("ru", "RU"));
            main.postDelayed(speak, 1500);
        });
        main.postDelayed(this::stopSelf, alarm ? 60000 : 15000);
        return START_NOT_STICKY;
    }

    /** The melody, pinned to the phone's speaker: the glasses only get the spoken words. */
    private void play(boolean alarm) {
        AudioDeviceInfo speaker = null;
        for (AudioDeviceInfo d : getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) speaker = d;
        }
        try {
            melody = new MediaPlayer();
            melody.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
            melody.setDataSource(this, RingtoneManager.getDefaultUri(
                    alarm ? RingtoneManager.TYPE_ALARM : RingtoneManager.TYPE_NOTIFICATION));
            melody.setLooping(alarm);
            melody.setPreferredDevice(speaker);
            melody.prepare();
            melody.start();
        } catch (Exception e) {
            android.util.Log.w("cy03", "no melody", e);
        }
    }

    private void quiet() {
        main.removeCallbacksAndMessages(null);
        if (melody != null) melody.release();
        if (tts != null) tts.shutdown();
        melody = null;
        tts = null;
    }

    @Override
    public void onDestroy() {
        quiet();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
