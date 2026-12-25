package ru.cy03.test;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** The "Заметки" tab: timers, alarms and notes. */
final class PlannerScreen {
    final ScrollView view;
    private final Activity activity;
    private final Planner planner;
    private final LinearLayout page;
    private final List<TextView> countdowns = new ArrayList<>();
    private List<Planner.Ring> rings = new ArrayList<>();

    PlannerScreen(Activity activity, Planner planner) {
        this.activity = activity;
        this.planner = planner;
        view = new ScrollView(activity);
        page = column();
        page.setPadding(dp(16), dp(4), dp(16), dp(16));
        view.addView(page);
    }

    private int dp(int v) {
        return (int) (v * activity.getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView text(String value, int size, int color) {
        TextView t = new TextView(activity);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private GradientDrawable outline(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(24));
        d.setStroke(dp(1), 0x55FFFFFF);
        return d;
    }

    private TextView pill(String label, View.OnClickListener action) {
        TextView t = text(label, 14, 0xFFF2F7F6);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), dp(12), dp(14), dp(12));
        t.setBackground(outline(0x1FFFFFFF));
        t.setOnClickListener(action);
        return t;
    }

    private LinearLayout.LayoutParams full(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(0, dp(top), 0, 0);
        return p;
    }

    private void row(String value, View extra, Runnable remove) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(6), dp(6), dp(6));
        row.setBackground(outline(0x14FFFFFF));
        TextView t = text(value, 16, 0xFFF2F7F6);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        if (extra != null) row.addView(extra);
        TextView x = text("✕", 18, 0xFF8FA5A0);
        x.setPadding(dp(14), dp(10), dp(14), dp(10));
        x.setOnClickListener(v -> remove.run());
        row.addView(x);
        page.addView(row, full(8));
    }

    void show() {
        page.removeAllViews();
        countdowns.clear();
        LinearLayout add = new LinearLayout(activity);
        add.addView(pill("+ Таймер", v -> pickTimer()), new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(0, -2, 1);
        second.setMargins(dp(8), 0, 0, 0);
        add.addView(pill("+ Будильник", v -> pickAlarm()), second);
        page.addView(add);
        rings = planner.rings();
        for (Planner.Ring ring : rings) {
            TextView left = text("", 14, Theme.accent);
            countdowns.add(left);
            row((ring.alarm ? "Будильник " : "Таймер до ") + Planner.clockText(ring.at), left, () -> {
                planner.remove(ring.id);
                show();
            });
        }
        tick();

        page.addView(text("Заметки", 18, 0xFFF2F7F6), full(22));
        EditText field = new EditText(activity);
        field.setHint("Новая заметка");
        field.setTextColor(0xFFF2F7F6);
        field.setHintTextColor(0xFF8FA5A0);
        page.addView(field, full(4));
        page.addView(pill("Добавить", v -> {
            String value = field.getText().toString().trim();
            if (value.isEmpty()) return;
            planner.addNote(value);
            show();
        }), full(6));
        List<String> notes = planner.notes();
        for (int i = 0; i < notes.size(); i++) {
            int index = i;
            row((notes.size() - i) + ". " + notes.get(i), null, () -> new AlertDialog.Builder(activity).setTitle("Удалить заметку?")
                    .setPositiveButton("Удалить", (d, w) -> {
                        planner.removeNote(index);
                        show();
                    })
                    .setNegativeButton("Отмена", null).show());
        }
    }

    /** Called a few times a second while the tab is open. */
    void tick() {
        long now = System.currentTimeMillis();
        for (int i = 0; i < countdowns.size(); i++) {
            long left = (rings.get(i).at - now + 999) / 1000;
            if (left <= 0) {
                if (planner.rings().size() != rings.size()) view.post(this::show);
                return;
            }
            countdowns.get(i).setText("через " + Planner.lengthText(left));
        }
    }

    private void pickTimer() {
        int[] minutes = {1, 3, 5, 10, 15, 30, 60};
        String[] labels = new String[minutes.length];
        for (int i = 0; i < minutes.length; i++) labels[i] = minutes[i] + " мин";
        new AlertDialog.Builder(activity).setTitle("Таймер").setItems(labels, (d, which) -> {
            planner.timer(minutes[which] * 60L);
            show();
        }).show();
    }

    private void pickAlarm() {
        Calendar now = Calendar.getInstance();
        new TimePickerDialog(activity, (picker, hour, minute) -> {
            planner.alarm(hour, minute);
            show();
        }, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), true).show();
    }
}
