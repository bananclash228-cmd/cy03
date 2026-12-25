package ru.cy03.test;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.tts.TextToSpeech;

import java.util.Locale;

/** The phone plays a sound until "Стоп" (a minute at most), the glasses say once what happened. */
public class RingService extends Service {
    private final Handler main = new Handler(Looper.getMainLooper());
    private Ringtone ringtone;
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
        manager.createNotificationChannel(new NotificationChannel("ring", "Таймеры и будильники",
                NotificationManager.IMPORTANCE_HIGH));
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, RingService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "ring")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(alarm ? "Будильник" : "Таймер")
                .setContentText("Нажмите, чтобы выключить")
                .setContentIntent(stop)
                .addAction(new Notification.Action.Builder(null, "Стоп", stop).build())
                .setOngoing(true)
                .build();
        startForeground(7, n);
        quiet();
        ringtone = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(
                alarm ? RingtoneManager.TYPE_ALARM : RingtoneManager.TYPE_NOTIFICATION));
        if (ringtone != null) {
            ringtone.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM).build());
            ringtone.play();
        }
        tts = new TextToSpeech(this, code -> {
            if (code != TextToSpeech.SUCCESS || tts == null) return;
            tts.setLanguage(new Locale("ru", "RU"));
            main.postDelayed(speak, 1500);
        });
        main.postDelayed(this::stopSelf, alarm ? 60000 : 15000);
        return START_NOT_STICKY;
    }

    private void quiet() {
        main.removeCallbacksAndMessages(null);
        if (ringtone != null) ringtone.stop();
        if (tts != null) tts.shutdown();
        ringtone = null;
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
