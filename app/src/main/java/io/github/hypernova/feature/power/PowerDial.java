// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.power;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;
import io.github.hypernova.HypernovaApp;
import io.github.hypernova.config.Feature;

/** The same 180-unit canvas is used for RemoteViews and the live launcher preview. */
final class PowerDial extends Drawable {
    static final String LOCK_KEY = "power_widget_locked";
    private static final int YELLOW = 0xffffc529, GREEN = 0xff20bc6b;
    private static final int INK = 0xff143d32, MUTED = 0xff8a9894;
    private static final int SIZE = 432;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Typeface digits = Typeface.create(Typeface.DEFAULT, 600, false);
    private int saver, cutoff;
    final boolean saverEnabled, cutoffEnabled, locked;
    float lockOpen;

    PowerDial(SharedPreferences prefs, boolean saverEnabled, boolean cutoffEnabled) {
        this.saverEnabled = saverEnabled;
        this.cutoffEnabled = cutoffEnabled;
        locked = prefs != null && prefs.getBoolean(LOCK_KEY, false);
        lockOpen = locked ? 0f : 1f;
        saver = prefs == null ? ThresholdArc.SAVER.initial : PowerSaveRule.clampThreshold(
                prefs.getInt(ThresholdArc.SAVER.key, ThresholdArc.SAVER.initial));
        cutoff = prefs == null ? ThresholdArc.CUTOFF.initial : ChargeControlRule.clampThreshold(
                prefs.getInt(ThresholdArc.CUTOFF.key, ThresholdArc.CUTOFF.initial));
    }

    static PowerDial read(HypernovaApp app) {
        SharedPreferences prefs = app.preferences();
        if (prefs == null) return new PowerDial(null, false, false);
        var scopes = app.widgetScopes();
        boolean save = prefs.getBoolean(Feature.AUTO_POWER_SAVE.key, false);
        boolean cut = prefs.getBoolean(Feature.CHARGE_CONTROL.key, false);
        return new PowerDial(prefs, ThresholdArc.SAVER.enabled(scopes, save, cut),
                ThresholdArc.CUTOFF.enabled(scopes, save, cut));
    }

    private boolean enabled(ThresholdArc side) {
        return side == ThresholdArc.SAVER ? saverEnabled : side == ThresholdArc.CUTOFF && cutoffEnabled;
    }

    boolean canAdjust(ThresholdArc side) {
        return !locked && enabled(side);
    }

    String description() {
        return (locked ? "小组件已锁定，" : "") + "自动省电 " + saver + "%" + (saverEnabled ? "" : "，不可用")
                + "，自动断电 " + cutoff + "%" + (cutoffEnabled ? "" : "，不可用");
    }

    Bitmap bitmap() {
        Bitmap result = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        setBounds(0, 0, SIZE, SIZE);
        draw(new Canvas(result));
        return result;
    }

    static float coordinate(float position, int extent, ImageView image) {
        int side = Math.min(image.getWidth(), image.getHeight());
        return (position - (extent - side) / 2f) * 180 / Math.max(1, side);
    }

    int adjust(ThresholdArc side, float y) {
        int value = side.valueAt(y);
        if (side == ThresholdArc.SAVER) saver = value;
        else cutoff = value;
        invalidateSelf();
        return value;
    }

    @Override public void draw(Canvas canvas) {
        canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.scale(getBounds().width() / 180f, getBounds().height() / 180f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        canvas.drawRoundRect(0, 0, 180, 180, 30, 30, paint);
        arc(canvas, ThresholdArc.SAVER, saver);
        arc(canvas, ThresholdArc.CUTOFF, cutoff);
        battery(canvas);
        plug(canvas);
        percentage(canvas, 61, saver, saverEnabled);
        percentage(canvas, 119, cutoff, cutoffEnabled);
        drawLock(canvas);
        canvas.restore();
    }

    private void drawLock(Canvas canvas) {
        canvas.translate(ThresholdArc.LOCK_CENTER, ThresholdArc.LOCK_CENTER);
        canvas.scale(0.66f, 0.66f);
        stroke(0xff85888e, 2f);
        float hinge = 5 - 3.5f * lockOpen;
        path.reset();
        path.moveTo(hinge, -1);
        path.lineTo(hinge, -5 - 2 * lockOpen);
        path.cubicTo(hinge, -12 - 3 * lockOpen, -5 - 3 * lockOpen, -12 - 2 * lockOpen,
                -5 - 7 * lockOpen, -5 - 2 * lockOpen);
        path.lineTo(-5 - 8.5f * lockOpen, -1 - 4 * lockOpen);
        canvas.drawPath(path, paint);
        canvas.drawRoundRect(-8, -1, 8, 10, 2.5f, 2.5f, paint);
        canvas.drawLine(0, 3.5f, 0, 5.5f, paint);
    }

    private void stroke(int color, float width) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(width);
        paint.setColor(color);
    }

    private void arc(Canvas c, ThresholdArc side, int value) {
        float sign = side == ThresholdArc.SAVER ? 1 : -1;
        float start = 90 + sign * (90 - ThresholdArc.ANGLE);
        float sweep = sign * (ThresholdArc.ANGLE + side.angle(value));
        float low = ThresholdArc.CENTER - ThresholdArc.RADIUS, high = 180 - low;
        boolean active = enabled(side);
        stroke(0xffe6e8eb, 18);
        c.drawArc(low, low, high, high, start, sign * 2 * ThresholdArc.ANGLE, false, paint);
        stroke(active ? Color.WHITE : 0xffe6e8eb, 16);
        c.drawArc(low, low, high, high, start, sign * 2 * ThresholdArc.ANGLE, false, paint);
        int fill = side == ThresholdArc.SAVER ? YELLOW : GREEN;
        paint.setColor(active ? fill : 0xffb5bac0);
        c.drawArc(low, low, high, high, start, sweep, false, paint);
        double angle = Math.toRadians(start + sweep);
        float x = 90 + (float) Math.cos(angle) * ThresholdArc.RADIUS;
        float y = 90 + (float) Math.sin(angle) * ThresholdArc.RADIUS;
        paint.setStyle(Paint.Style.FILL);
        c.drawCircle(x, y, 8, paint);
        paint.setColor(active ? Color.WHITE : 0xffe6e8eb);
        c.drawCircle(x, y, 5.6f, paint);
    }

    private void battery(Canvas c) {
        stroke(saverEnabled ? 0xff128953 : MUTED, 2.4f);
        c.drawRoundRect(51, 59, 71, 86, 4, 4, paint);
        c.drawLine(58, 55, 64, 55, paint);
        path.reset();
        path.moveTo(55, 78);
        path.cubicTo(53, 69, 61, 70, 67, 65);
        path.cubicTo(69, 76, 65, 81, 58, 80);
        path.lineTo(64, 71);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        c.drawPath(path, paint);
    }

    private void plug(Canvas c) {
        stroke(cutoffEnabled ? INK : MUTED, 2.6f);
        c.drawLine(113, 57, 113, 65, paint);
        c.drawLine(125, 57, 125, 65, paint);
        c.drawLine(107, 65, 131, 65, paint);
        path.reset();
        path.moveTo(109, 65);
        path.lineTo(109, 70);
        path.cubicTo(109, 84, 129, 84, 129, 70);
        path.lineTo(129, 65);
        c.drawPath(path, paint);
        c.drawLine(119, 81, 119, 86, paint);
        stroke(Color.WHITE, 6);
        c.drawLine(106, 59, 132, 83, paint);
        stroke(cutoffEnabled ? 0xfff25a57 : MUTED, 3);
        c.drawLine(106, 59, 132, 83, paint);
    }

    private void percentage(Canvas c, float center, int value, boolean active) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(active ? INK : MUTED);
        paint.setTypeface(digits);
        paint.setTextSize(12);
        float suffix = paint.measureText("%");
        paint.setTextSize(value == 100 ? 20 : 24);
        String number = Integer.toString(value);
        float width = paint.measureText(number);
        float start = center - (width + suffix + 1) / 2;
        c.drawText(number, start, 118, paint);
        paint.setTextSize(12);
        c.drawText("%", start + width + 1, 117.5f, paint);
    }

    @Override public int getIntrinsicWidth() { return SIZE; }
    @Override public int getIntrinsicHeight() { return SIZE; }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter filter) { }
}
