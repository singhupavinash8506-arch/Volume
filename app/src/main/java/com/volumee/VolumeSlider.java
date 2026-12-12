package com.volumee;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * Vertical pill slider in the style of modern phone volume panels.
 * Drag up or down anywhere on it; the fill follows the finger smoothly and
 * the volume snaps to the nearest system step.
 */
public class VolumeSlider extends View {

    public interface Listener {
        /** Called when the user drags to a new step. */
        void onStep(int step);
        /** Called on every touch so the owner can postpone auto-hide. */
        void onTouched();
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float maxRadius;
    private final int maxIcon;
    private final PorterDuffColorFilter iconLight =
            new PorterDuffColorFilter(0xFFFFFFFF, PorterDuff.Mode.SRC_IN);
    private final PorterDuffColorFilter iconDark =
            new PorterDuffColorFilter(0xFF1E1B4B, PorterDuff.Mode.SRC_IN);

    private Drawable icon;
    private float level;          // 0..1, what is drawn
    private int min, max = 15, step;
    private float downY, downLevel;
    private ValueAnimator anim;
    private boolean dragging;
    private Listener listener;

    public VolumeSlider(Context c) {
        super(c);
        float d = c.getResources().getDisplayMetrics().density;
        maxRadius = 22 * d;
        maxIcon = (int) (22 * d);
        trackPaint.setColor(0xE6202230);
        fillPaint.setColor(0xFFF1F1FF);
    }

    public void setListener(Listener l) { listener = l; }

    public void setIcon(Drawable d) {
        if (icon == d) return;
        icon = d;
        invalidate();
    }

    public void setFillColor(int color) {
        fillPaint.setColor(color);
        invalidate();
    }

    /** Sets the range and current step without notifying the listener. */
    public void setState(int min, int max, int step, boolean animate) {
        this.min = min;
        this.max = Math.max(1, max);
        this.step = step;
        float target = (float) step / this.max;
        if (animate) animateTo(target); else { cancelAnim(); level = target; invalidate(); }
    }

    public int getStep() { return step; }

    public boolean isDragging() { return dragging; }

    private void cancelAnim() { if (anim != null) anim.cancel(); }

    private void animateTo(float target) {
        cancelAnim();
        anim = ValueAnimator.ofFloat(level, target);
        anim.setDuration(160);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> { level = (float) a.getAnimatedValue(); invalidate(); });
        anim.start();
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float radius = Math.min(maxRadius, w / 2f);
        int iconSize = (int) Math.min(maxIcon, w * 0.5f);
        rect.set(0, 0, w, h);
        c.drawRoundRect(rect, radius, radius, trackPaint);

        float top = h * (1f - level);
        int save = c.save();
        c.clipRect(0, top, w, h);
        c.drawRoundRect(rect, radius, radius, fillPaint);
        c.restoreToCount(save);

        if (icon != null) {
            int l = (int) ((w - iconSize) / 2);
            int b = (int) (h - (w - iconSize) / 2);
            int t = b - iconSize;
            icon.setBounds(l, t, l + iconSize, b);
            icon.setColorFilter(top < t + iconSize / 2f ? iconDark : iconLight);
            icon.draw(c);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (listener != null) listener.onTouched();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelAnim();
                dragging = true;
                downY = e.getY();
                downLevel = level;
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE: {
                float lv = downLevel + (downY - e.getY()) / (getHeight() * 0.9f);
                float minLv = (float) min / max;
                level = Math.max(minLv, Math.min(1f, lv));
                invalidate();
                int s = Math.round(level * max);
                if (s != step) {
                    step = s;
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (listener != null) listener.onStep(s);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                animateTo((float) step / max);
                return true;
        }
        return false;
    }
}
