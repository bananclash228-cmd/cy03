package ru.cy03.test;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import java.util.function.IntConsumer;

/** Bottom bar: the highlighted pill slides and stretches to the chosen tab; it can also be dragged. */
final class Nav extends View {
    private static final String[] LABELS = {"Главная", "Чат ИИ", "Альбом", "Заметки", "Настройки"};
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final IntConsumer chosen;
    private float position, downX;
    private boolean dragging;
    private ValueAnimator animator;

    Nav(Context context, IntConsumer chosen) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.chosen = chosen;
    }

    void select(int index) {
        if (animator != null) animator.cancel();
        animator = ValueAnimator.ofFloat(position, index);
        animator.setDuration(360);
        animator.setInterpolator(new DecelerateInterpolator(1.8f));
        animator.addUpdateListener(a -> {
            position = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    private static float near(float position, int i) {
        return Math.max(0, 1 - Math.abs(position - i));
    }

    /** Left edge and width of every item when the pill is at this position. */
    private float[][] layout() {
        float pad = 5 * density, total = getWidth() - 2 * pad;
        float[][] r = new float[LABELS.length][2];
        float x = pad, unit = total / (LABELS.length + 1.4f);
        for (int i = 0; i < LABELS.length; i++) {
            r[i][0] = x;
            r[i][1] = unit * (1 + 1.4f * near(position, i));
            x += r[i][1];
        }
        return r;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight(), pad = 5 * density;
        RectF bar = new RectF(density, density, w - density, h - density);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xF21E2324);
        canvas.drawRoundRect(bar, h / 2, h / 2, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(density);
        paint.setColor(0x66FFFFFF);
        canvas.drawRoundRect(bar, h / 2, h / 2, paint);

        float[][] r = layout();
        int from = Math.max(0, Math.min(LABELS.length - 1, (int) position));
        int to = Math.min(LABELS.length - 1, from + 1);
        float f = Math.max(0, Math.min(1, position - from));
        float left = r[from][0] + (r[to][0] - r[from][0]) * f;
        float width = r[from][1] + (r[to][1] - r[from][1]) * f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Theme.accent);
        canvas.drawRoundRect(new RectF(left, pad, left + width, h - pad), h / 2, h / 2, paint);

        paint.setTextSize(13 * density);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        for (int i = 0; i < LABELS.length; i++) {
            float n = near(position, i);
            int color = blend(0xFF8A9090, Theme.onAccent(), n);
            float label = paint.measureText(LABELS[i]);
            float icon = 22 * density, gap = 7 * density;
            float x = r[i][0] + (r[i][1] - icon - (gap + label) * n) / 2;
            icon(canvas, i, x, h / 2 - icon / 2, icon, color);
            if (n > 0.5f) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(color);
                paint.setAlpha((int) (255 * (n - 0.5f) * 2));
                canvas.drawText(LABELS[i], x + icon + gap, h / 2 + 5 * density, paint);
            }
        }
    }

    private static int blend(int a, int b, float f) {
        int r = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            int x = (a >>> shift) & 255, y = (b >>> shift) & 255;
            r |= (int) (x + (y - x) * f) << shift;
        }
        return r;
    }

    private void icon(Canvas c, int which, float x, float y, float s, int color) {
        paint.setColor(color);
        paint.setStrokeWidth(s / 11);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStyle(Paint.Style.STROKE);
        c.save();
        c.translate(x, y);
        float u = s / 22;
        c.scale(u, u);
        paint.setStrokeWidth(2);
        Path p = new Path();
        if (which == 0) {
            p.moveTo(3, 10); p.lineTo(11, 3); p.lineTo(19, 10); p.lineTo(19, 19);
            p.lineTo(3, 19); p.close();
            c.drawPath(p, paint);
            c.drawLine(11, 19, 11, 14, paint);
        } else if (which == 1) {
            c.drawRoundRect(new RectF(2, 5, 18, 17), 5, 5, paint);
            c.drawLine(6, 17, 5, 20, paint);
            c.drawLine(18, 1, 18, 7, paint);
            c.drawLine(15, 4, 21, 4, paint);
        } else if (which == 2) {
            c.drawRoundRect(new RectF(2, 3, 20, 19), 4, 4, paint);
            c.drawCircle(8, 8.5f, 1.6f, paint);
            p.moveTo(3, 17); p.lineTo(9, 12); p.lineTo(13, 15); p.lineTo(16, 12); p.lineTo(20, 16);
            c.drawPath(p, paint);
        } else if (which == 3) {
            c.drawRoundRect(new RectF(4, 2, 18, 20), 4, 4, paint);
            c.drawLine(8, 8, 14, 8, paint);
            c.drawLine(8, 12, 14, 12, paint);
            c.drawLine(8, 16, 11, 16, paint);
        } else {
            for (int i = 0; i < 3; i++) {
                float line = 5 + i * 6, knob = i == 1 ? 14 : 8;
                c.drawLine(3, line, 19, line, paint);
                c.drawCircle(knob, line, 2.2f, paint);
            }
        }
        c.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX();
        if (e.getAction() == MotionEvent.ACTION_DOWN) {
            downX = x;
            dragging = false;
        } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
            if (Math.abs(x - downX) > 12 * density) dragging = true;
            if (dragging) {
                if (animator != null) animator.cancel();
                float at = x / getWidth() * LABELS.length - 0.5f;
                position = Math.max(0, Math.min(LABELS.length - 1, at));
                invalidate();
            }
        } else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
            int index = Math.round(position);
            if (!dragging) {
                float[][] r = layout();
                for (int i = 0; i < r.length; i++) if (x >= r[i][0]) index = i;
            }
            chosen.accept(index);
        }
        return true;
    }
}
