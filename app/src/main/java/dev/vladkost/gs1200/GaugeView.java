package dev.vladkost.gs1200;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** The battery ring: a 270-degree arc that fills with the charge, the number in the middle. */
final class GaugeView extends View {
    private static final float START = 135f;
    private static final float SWEEP = 270f;

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint number = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unit = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    private float shown;
    private int percent = -1;
    private String caption = "";
    private ValueAnimator anim;

    GaugeView(Context c) {
        super(c);
        float stroke = Ui.dp(c, 13);
        for (Paint p : new Paint[] {track, arc, glow}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(stroke);
        }
        track.setColor(Ui.RAISED);
        glow.setStrokeWidth(stroke * 2.2f);
        number.setColor(Ui.TEXT);
        number.setTypeface(Ui.LIGHT);
        number.setTextAlign(Paint.Align.CENTER);
        unit.setColor(Ui.MUTED);
        unit.setTypeface(Ui.MEDIUM);
        label.setColor(Ui.MUTED);
        label.setTypeface(Ui.MEDIUM);
        label.setTextAlign(Paint.Align.CENTER);
        label.setLetterSpacing(0.1f);
    }

    void set(int newPercent, String newCaption) {
        caption = newCaption == null ? "" : newCaption;
        if (newPercent == percent) {
            invalidate();
            return;
        }
        percent = newPercent;
        float to = Math.max(0, Math.min(100, newPercent));
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(shown, to);
        anim.setDuration(700);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            shown = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    private static int colorFor(float pct) {
        return pct <= 10 ? Ui.RED : pct <= 25 ? Ui.AMBER : Ui.GREEN;
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        int side = Math.min(width, Ui.dp(getContext(), 236));
        setMeasuredDimension(width, side);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float side = Math.min(getWidth(), getHeight());
        float pad = Ui.dp(getContext(), 20);
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f + Ui.dp(getContext(), 8);
        float r = side / 2f - pad;
        oval.set(cx - r, cy - r, cx + r, cy + r);

        canvas.drawArc(oval, START, SWEEP, false, track);
        if (percent >= 0 && shown > 0.5f) {
            int color = colorFor(shown);
            glow.setColor(Ui.tint(color, 0x22));
            arc.setColor(color);
            float sweep = SWEEP * shown / 100f;
            canvas.drawArc(oval, START, sweep, false, glow);
            canvas.drawArc(oval, START, sweep, false, arc);
        }

        number.setTextSize(r * 0.62f);
        unit.setTextSize(r * 0.2f);
        String n = percent < 0 ? "--" : String.valueOf(Math.round(shown));
        float nw = number.measureText(n);
        float base = cy + r * 0.16f;
        canvas.drawText(n, cx - unit.measureText("%") / 2f, base, number);
        canvas.drawText("%", cx + nw / 2f - unit.measureText("%") / 2f + Ui.dp(getContext(), 3), base, unit);

        label.setTextSize(r * 0.13f);
        canvas.drawText(caption.toUpperCase(), cx, cy + r * 0.48f, label);
    }
}
