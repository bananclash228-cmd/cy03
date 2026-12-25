package ru.cy03.test;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/** Our own simple drawings: the glasses on the home tab and the sphere of the empty chat. */
final class Art extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean sphere;

    Art(Context context, boolean sphere) {
        super(context);
        this.sphere = sphere;
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (sphere) {
            float r = Math.min(w, h) / 2.2f;
            paint.setShader(new RadialGradient(w / 2 - r / 3, h / 2 - r / 3, r * 1.6f,
                    new int[]{Theme.mix(0xFFFFFFFF, 0.3f), Theme.accent, Theme.mix(0xFF101418, 0.3f)}, new float[]{0, 0.45f, 1},
                    Shader.TileMode.CLAMP));
            c.drawCircle(w / 2, h / 2, r, paint);
            return;
        }
        // A soft teal light behind the dark frames.
        paint.setShader(new RadialGradient(w / 2, h / 2, Math.max(1, Math.min(w, h) * 0.6f),
                new int[]{Theme.mix(0xFF141819, 0.34f), Theme.mix(0xFF141819, 0.34f) & 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
        c.drawCircle(w / 2, h / 2, Math.min(w, h) * 0.6f, paint);
        paint.setShader(null);
        paint.setAlpha(255);
        float u = Math.min(w / 100, h / 55);
        c.translate((w - 100 * u) / 2, (h - 55 * u) / 2);
        c.scale(u, u);
        c.rotate(-5, 50, 28);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(0xFF05090A);
        paint.setStrokeWidth(3.2f);
        c.drawRoundRect(new RectF(8, 16, 42, 40), 10, 10, paint);
        c.drawRoundRect(new RectF(58, 16, 92, 40), 10, 10, paint);
        Path p = new Path();
        p.moveTo(42, 24);
        p.quadTo(50, 17, 58, 24);
        p.moveTo(8, 21);
        p.quadTo(2, 24, 3, 48);
        p.moveTo(92, 21);
        p.quadTo(98, 24, 97, 48);
        c.drawPath(p, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Theme.accent);
        c.drawCircle(10, 19, 1.3f, paint);
        c.drawCircle(90, 19, 1.3f, paint);
    }
}
