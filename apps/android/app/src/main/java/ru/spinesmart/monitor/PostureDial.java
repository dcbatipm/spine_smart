package ru.spinesmart.monitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

final class PostureDial extends View {
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();
    private float angle = Float.NaN, tolerance = 15;
    private boolean beyond;

    PostureDial(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
    }

    void show(float angle, float tolerance, boolean beyond) {
        this.angle = angle;
        this.tolerance = tolerance;
        this.beyond = beyond;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() / 2f, cy = getHeight() * .52f;
        float radius = Math.min(getWidth(), getHeight()) * .39f;
        arc.set(cx - radius, cy - radius, cx + radius, cy + radius);
        float scale = Math.max(45, Float.isFinite(angle) ? angle : 0);
        float threshold = 264 * tolerance / scale;
        stroke.setStrokeWidth(radius * .12f);
        stroke.setColor(0xff527466);
        canvas.drawArc(arc, 138, 264, false, stroke);
        stroke.setColor(Float.isFinite(angle) ? 0xff9dc970 : 0xff729981);
        canvas.drawArc(arc, 138, threshold, false, stroke);
        if (Float.isFinite(angle)) {
            double radians = Math.toRadians(138 + 264 * angle / scale);
            float x = cx + (float)Math.cos(radians) * radius;
            float y = cy + (float)Math.sin(radians) * radius;
            stroke.setStyle(Paint.Style.FILL);
            stroke.setColor(beyond ? 0xfffaddab : 0xffd9f2ae);
            canvas.drawCircle(x, y, radius * .15f, stroke);
            stroke.setStyle(Paint.Style.STROKE);
        }
        stroke.setColor(0xffb7d0c3);
        stroke.setStrokeWidth(radius * .055f);
        canvas.drawLine(cx, cy - radius * .32f, cx, cy + radius * .30f, stroke);
        canvas.drawLine(cx - radius * .16f, cy + radius * .28f, cx + radius * .16f, cy + radius * .28f, stroke);
    }
}
