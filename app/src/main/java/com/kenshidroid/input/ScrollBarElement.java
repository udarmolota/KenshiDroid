package com.kenshidroid.input;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;

/**
 * A scroll bar, the mouse wheel on a strip (from Zomdroid / DwarfDroid, 2026-12-01): a finger
 * sliding up the tall capsule turns the wheel up (in RimWorld: zoom in, or scroll a list up), down
 * turns it down, one notch per step of the finger (shorter with a higher sensitivity). The wheel
 * acts at the cursor, as a real wheel would.
 */
public class ScrollBarElement extends ControlElement {

    private static final float BASE_W_DP = 22f, BASE_H_DP = 140f;   // at scale 1
    private static final float STEP_DP = 18f;                        // finger travel per notch at sensitivity 1
    private static final float MIN_SENS = 0.25f, MAX_SENS = 8.0f;

    private float sensitivity;
    private int pointerId = -1;
    private float lastY;

    /** The arrow, from the built-in icon pack. */
    private static final String ARROWS = "pack_rimdroid_default_scroll.png";

    private final RectF rect = new RectF();
    private final RectF arrowRect = new RectF();
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fill   = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);

    public ScrollBarElement(InputControlsView view, ControlElementDescription d) {
        super(view, d);
        sensitivity = clamp(d.sensitivity, MIN_SENS, MAX_SENS);
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
    }

    private void updateRect() {
        float hw = dp(BASE_W_DP) * scale / 2f, hh = dp(BASE_H_DP) * scale / 2f;
        rect.set(centerX() - hw, centerY() - hh, centerX() + hw, centerY() + hh);
    }

    /** The touch area is wider than the drawn bar, so the thin strip is easy to hit. */
    @Override public boolean isPointOver(float x, float y) {
        updateRect();
        float pad = dp(14) * scale;
        return x >= rect.left - pad && x <= rect.right + pad && y >= rect.top && y <= rect.bottom;
    }

    @Override public boolean handleTouch(MotionEvent e) {
        int action = e.getActionMasked();
        int idx = e.getActionIndex();
        int pid = e.getPointerId(idx);
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                if (isPointOver(e.getX(idx), e.getY(idx))
                        && (pointerId < 0 || e.findPointerIndex(pointerId) < 0)) {
                    pointerId = pid;
                    lastY = e.getY(idx);
                    view.invalidate();
                    return true;
                }
                return false;
            case MotionEvent.ACTION_MOVE: {
                if (pointerId < 0) return false;
                int i = e.findPointerIndex(pointerId);
                if (i < 0) return true;
                float y = e.getY(i);
                float step = dp(STEP_DP) / sensitivity;
                while (lastY - y >= step) { view.inject(Binding.SCROLL_UP, true); lastY -= step; }
                while (y - lastY >= step) { view.inject(Binding.SCROLL_DOWN, true); lastY += step; }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_CANCEL: {
                boolean cancel = action == MotionEvent.ACTION_CANCEL;
                if (cancel || pid == pointerId) {
                    pointerId = -1;
                    view.invalidate();
                    return !cancel;
                }
                return false;
            }
        }
        return false;
    }

    @Override public void reset() { pointerId = -1; }

    @Override public void draw(Canvas c) {
        updateRect();
        float r = rect.width() / 2f;
        fill.setColor(plateColor(pointerId >= 0));
        stroke.setColor(rimColor());
        stroke.setStrokeWidth(rimWidth());
        c.drawRoundRect(rect, r, r, fill);
        c.drawRoundRect(rect, r, r, stroke);
        drawArrows(c);
    }

    /** The up-and-down arrow in the middle: it reads as something to slide. */
    private void drawArrows(Canvas c) {
        android.graphics.Bitmap arrows = IconPacks.loadButtonIcon(ARROWS);
        if (arrows == null) return;
        int ink = inkColor(pointerId >= 0);
        float half = rect.width() * 0.8f;   // the picture is square, the arrow in it half as wide
        arrowRect.set(rect.centerX() - half, rect.centerY() - half, rect.centerX() + half, rect.centerY() + half);
        arrowPaint.setColorFilter(new android.graphics.PorterDuffColorFilter(ink | 0xFF000000,
                android.graphics.PorterDuff.Mode.SRC_IN));
        arrowPaint.setAlpha(ink >>> 24);
        c.drawBitmap(arrows, null, arrowRect, arrowPaint);
    }

    @Override public ControlElementDescription describe() {
        ControlElementDescription d = new ControlElementDescription();
        d.type = "SCROLL_BAR";
        d.sensitivity = sensitivity;
        d.bindings = new String[0];
        return baseDescribe(d);
    }

    @Override public String editorLabel() { return "Scroll bar (mouse wheel)"; }

    public float getSensitivity() { return sensitivity; }
    public void setSensitivity(float s) { sensitivity = clamp(s, MIN_SENS, MAX_SENS); }
}
