package ru.cy03.test;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/** Notes, timers and alarms, stored on the phone. */
final class Planner {
    static final class Ring {
        final int id;
        final long at;
        final boolean alarm;

        Ring(int id, long at, boolean alarm) {
            this.id = id;
            this.at = at;
            this.alarm = alarm;
        }
    }

    private final Context context;
    private final SharedPreferences prefs;

    Planner(Context context) {
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences("planner", Context.MODE_PRIVATE);
    }

    private JSONArray array(String key) {
        try {
            return new JSONArray(prefs.getString(key, "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    /** Newest first. */
    List<String> notes() {
        JSONArray a = array("notes");
        List<String> result = new ArrayList<>();
        for (int i = a.length() - 1; i >= 0; i--) result.add(a.optString(i));
        return result;
    }

    void addNote(String text) {
        prefs.edit().putString("notes", array("notes").put(text).toString()).apply();
    }

    void removeNote(int newestFirstIndex) {
        JSONArray a = array("notes");
        a.remove(a.length() - 1 - newestFirstIndex);
        prefs.edit().putString("notes", a.toString()).apply();
    }

    List<Ring> rings() {
        JSONArray a = array("rings");
        List<Ring> result = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) result.add(new Ring(o.optInt("id"), o.optLong("at"), o.optBoolean("alarm")));
        }
        result.sort((x, y) -> Long.compare(x.at, y.at));
        return result;
    }

    private void save(List<Ring> rings) {
        JSONArray a = new JSONArray();
        try {
            for (Ring r : rings) a.put(new JSONObject().put("id", r.id).put("at", r.at).put("alarm", r.alarm));
        } catch (JSONException ignored) {
        }
        prefs.edit().putString("rings", a.toString()).commit();
    }

    void timer(long seconds) {
        add(System.currentTimeMillis() + seconds * 1000, false);
    }

    /** The next time the clock shows this. */
    long alarm(int hour, int minute) {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, hour);
        c.set(Calendar.MINUTE, minute);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (c.getTimeInMillis() <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_MONTH, 1);
        add(c.getTimeInMillis(), true);
        return c.getTimeInMillis();
    }

    private void add(long at, boolean alarm) {
        int id = prefs.getInt("next", 1);
        prefs.edit().putInt("next", id + 1).apply();
        List<Ring> all = rings();
        Ring r = new Ring(id, at, alarm);
        all.add(r);
        save(all);
        schedule(r);
    }

    void remove(int id) {
        List<Ring> all = rings();
        all.removeIf(r -> r.id == id);
        save(all);
        context.getSystemService(AlarmManager.class).cancel(intent(id, false));
    }

    /** After a phone restart or an update the system has forgotten the alarms. */
    void rescheduleAll() {
        for (Ring r : rings()) schedule(r);
    }

    private PendingIntent intent(int id, boolean alarm) {
        Intent i = new Intent(context, AlarmReceiver.class).setAction("ring").putExtra("id", id).putExtra("alarm", alarm);
        return PendingIntent.getBroadcast(context, id, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void schedule(Ring r) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        PendingIntent show = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        try {
            manager.setAlarmClock(new AlarmManager.AlarmClockInfo(r.at, show), intent(r.id, r.alarm));
        } catch (SecurityException e) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, intent(r.id, r.alarm));
        }
    }

    static String clockText(long at) {
        return new java.text.SimpleDateFormat("HH:mm", Locale.ROOT).format(new java.util.Date(at));
    }

    static String lengthText(long seconds) {
        long h = seconds / 3600, m = seconds / 60 % 60, s = seconds % 60;
        return ((h > 0 ? h + " ч " : "") + (m > 0 ? m + " мин " : "") + (s > 0 || h + m == 0 ? s + " с" : "")).trim();
    }
}
