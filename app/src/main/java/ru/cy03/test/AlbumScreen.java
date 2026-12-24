package ru.cy03.test;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The "Альбом" panel: filters, a grid of files, save to phone and delete. */
final class AlbumScreen {
    interface Actions {
        void sync();
        void close();
    }

    final ScrollView view;
    private final Activity activity;
    private final Album album;
    private final Actions actions;
    private final LinearLayout page;
    private final ExecutorService thumbnails = Executors.newSingleThreadExecutor();
    private final int background, surface, ink, muted, line, accent;
    private final String[] filters = {"Весь", "Фото", "Видео", "Запись"};
    private int filter;
    private String note = "";

    AlbumScreen(Activity activity, Album album, Actions actions, int[] colors) {
        this.activity = activity;
        this.album = album;
        this.actions = actions;
        background = colors[0];
        surface = colors[1];
        ink = colors[2];
        muted = colors[3];
        line = colors[4];
        accent = colors[5];
        view = new ScrollView(activity);
        view.setBackgroundColor(background);
        view.setVisibility(View.GONE);
        page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(8), dp(16), dp(16));
        view.addView(page);
    }

    private int dp(int v) {
        return (int) (v * activity.getResources().getDisplayMetrics().density);
    }

    private TextView text(String value, int size, int color) {
        TextView t = new TextView(activity);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private TextView chip(String label, boolean selected, View.OnClickListener action) {
        TextView t = text(label, 14, selected ? 0xFFFFFFFF : ink);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable d = new GradientDrawable(); // solid colour
        d.setColor(selected ? accent : surface);
        d.setCornerRadius(dp(20));
        d.setStroke(dp(1), selected ? accent : line);
        t.setBackground(d);
        t.setOnClickListener(action);
        return t;
    }

    void status(String value) {
        note = value;
        if (view.getVisibility() == View.VISIBLE) show();
    }

    void show() {
        page.removeAllViews();
        LinearLayout tabs = new LinearLayout(activity);
        for (int i = 0; i < filters.length; i++) {
            int index = i;
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            p.setMargins(i == 0 ? 0 : dp(6), 0, 0, 0);
            tabs.addView(chip(filters[i], filter == i, v -> {
                filter = index;
                show();
            }), p);
        }
        page.addView(tabs);

        CheckBox auto = new CheckBox(activity);
        auto.setText("Выгружать с очков автоматически");
        auto.setTextColor(ink);
        auto.setChecked(activity.getPreferences(Activity.MODE_PRIVATE).getBoolean("autoSync", true));
        auto.setOnCheckedChangeListener((v, on) ->
                activity.getPreferences(Activity.MODE_PRIVATE).edit().putBoolean("autoSync", on).apply());
        LinearLayout.LayoutParams full = new LinearLayout.LayoutParams(-1, -2);
        full.setMargins(0, dp(10), 0, 0);
        page.addView(auto, full);
        page.addView(chip("Выгрузить сейчас", false, v -> actions.sync()), full);
        if (!note.isEmpty()) page.addView(text(note, 14, muted), full);

        File[] files = album.files(filter);
        if (files.length == 0) {
            TextView empty = text("Нет файлов\n\nСнимите что-нибудь очками", 16, muted);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(80), 0, dp(80));
            page.addView(empty, full);
        } else {
            GridLayout grid = new GridLayout(activity);
            grid.setColumnCount(3);
            int size = (activity.getResources().getDisplayMetrics().widthPixels - dp(32)) / 3 - dp(6);
            for (File file : files) grid.addView(cell(file, size), cellParams(size));
            page.addView(grid, full);
        }
        page.addView(chip("Назад к чату", false, v -> actions.close()), full);
    }

    private GridLayout.LayoutParams cellParams(int size) {
        GridLayout.LayoutParams p = new GridLayout.LayoutParams();
        p.width = size;
        p.height = size;
        p.setMargins(dp(3), dp(3), dp(3), dp(3));
        return p;
    }

    private View cell(File file, int size) {
        FrameLayout box = new FrameLayout(activity);
        box.setBackgroundColor(surface);
        box.setOnClickListener(v -> menu(file));
        if (Album.type(file.getName()) == Album.PHOTO) {
            ImageView image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            box.addView(image, new FrameLayout.LayoutParams(-1, -1));
            thumbnails.execute(() -> {
                Bitmap b = decode(file, size);
                activity.runOnUiThread(() -> image.setImageBitmap(b));
            });
        } else {
            TextView label = text(Album.type(file.getName()) == Album.VIDEO ? "▶\nВидео" : "♪\nЗапись", 16, ink);
            label.setGravity(Gravity.CENTER);
            box.addView(label, new FrameLayout.LayoutParams(-1, -1));
        }
        return box;
    }

    private static Bitmap decode(File file, int width) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), o);
        int sample = 1;
        while (o.outWidth / (sample * 2) >= width) sample *= 2;
        o.inJustDecodeBounds = false;
        o.inSampleSize = sample;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), o);
    }

    private void menu(File file) {
        String size = file.length() >= 1_000_000 ? file.length() / 1_000_000 + " МБ" : file.length() / 1000 + " КБ";
        new AlertDialog.Builder(activity)
                .setTitle(file.getName() + " · " + size)
                .setItems(new String[]{"Открыть", "Скачать в телефон", "Удалить"}, (d, which) -> {
                    if (which == 0) preview(file);
                    else if (which == 1) export(file);
                    else confirmDelete(file);
                }).show();
    }

    private void export(File file) {
        if (Build.VERSION.SDK_INT < 29) {
            toast("Нужен Android 10 или новее");
            return;
        }
        thumbnails.execute(() -> {
            String result;
            try {
                album.export(file);
                result = "Сохранено в папку «Мои очки»";
            } catch (Exception e) {
                result = "Не сохранилось: " + e.getMessage();
            }
            String message = result;
            activity.runOnUiThread(() -> toast(message));
        });
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    private void confirmDelete(File file) {
        new AlertDialog.Builder(activity)
                .setTitle("Удалить из приложения?")
                .setMessage("Копия в памяти очков и уже скачанные в телефон файлы останутся.")
                .setPositiveButton("Удалить", (d, w) -> {
                    if (!file.delete()) toast("Не удалось удалить");
                    show();
                })
                .setNegativeButton("Отмена", null).show();
    }

    private void preview(File file) {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout box = new FrameLayout(activity);
        FrameLayout.LayoutParams center = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
        int type = Album.type(file.getName());
        if (type == Album.PHOTO) {
            ImageView image = new ImageView(activity);
            image.setImageBitmap(decode(file, activity.getResources().getDisplayMetrics().widthPixels));
            box.addView(image, new FrameLayout.LayoutParams(-1, -1));
        } else if (type == Album.VIDEO) {
            VideoView video = new VideoView(activity);
            video.setVideoPath(file.getAbsolutePath());
            video.setMediaController(new MediaController(activity));
            video.setOnPreparedListener(p -> video.start());
            box.addView(video, center);
        } else {
            TextView label = text("♪ Играет запись", 20, 0xFFFFFFFF);
            label.setGravity(Gravity.CENTER);
            box.addView(label, center);
            MediaPlayer player = new MediaPlayer();
            try {
                player.setDataSource(file.getAbsolutePath());
                player.prepare();
                player.start();
            } catch (Exception e) {
                label.setText("Не получается проиграть этот формат");
            }
            dialog.setOnDismissListener(d -> player.release());
        }
        dialog.setContentView(box);
        dialog.show();
    }
}
