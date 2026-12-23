package com.kenshidroid.input;

import android.graphics.Canvas;
import android.view.MotionEvent;

/**
 * Base class for an on-screen control element. Subclasses: {@link ButtonElement},
 * {@link MouseStickElement}, {@link WasdStickElement}.
 *
 * Position is stored relative (0..1) to the parent {@link InputControlsView}; size is a
 * scale multiplier on the subclass's base size. Each element handles its own touch in
 * play mode and renders itself; the editor manipulates it via the geometry/scale/alpha
 * setters and serializes it via {@link #describe()}.
 */
public abstract class ControlElement {

    public static final float MIN_SCALE = 0.4f;
    public static final float MAX_SCALE = 2.0f;

    protected final InputControlsView view;
    protected float centerXRel, centerYRel;   // 0..1
    protected float scale;
    protected int alpha;                       // 0..255
    protected boolean highlighted;             // editor selection outline

    protected ControlElement(InputControlsView view, ControlElementDescription d) {
        this.view = view;
        this.centerXRel = d.centerXRelative;
        this.centerYRel = d.centerYRelative;
        this.scale = clamp(d.scale, MIN_SCALE, MAX_SCALE);
        this.alpha = clampInt(d.alpha, 0, 255);
    }

    // --- geometry (screen px) ---
    public float centerX() { return centerXRel * view.getWidth(); }
    public float centerY() { return centerYRel * view.getHeight(); }

    public void setCenterPx(float x, float y) {
        int w = Math.max(1, view.getWidth()), h = Math.max(1, view.getHeight());
        centerXRel = clamp(x / w, 0.02f, 0.98f);
        centerYRel = clamp(y / h, 0.02f, 0.98f);
    }
    public void moveCenterPx(float dx, float dy) { setCenterPx(centerX() + dx, centerY() + dy); }

    // --- size / opacity ---
    public float getScale() { return scale; }
    public void  setScale(float s) { scale = clamp(s, MIN_SCALE, MAX_SCALE); }
    public int   getAlpha() { return alpha; }
    public void  setAlpha(int a) { alpha = clampInt(a, 0, 255); }
    public void  setHighlighted(boolean h) { highlighted = h; }

    // ---- the look: the plates of Kenshi's mobile HUD (MeitouClient's UiTokens), see-through by the element's opacity ----

    private static final int PLATE = 0x191412, PLATE_PRESSED = 0x4A3E33;   // the panels' dark brown; lighter under a finger
    private static final int RIM = 0xC4AE8C;
    private static final int INK = 0xAFA68B, INK_PRESSED = 0xD9CEB8;       // the game's button text, and a pressed button's

    /** The dark plate under a control. */
    protected int plateColor(boolean pressed) {
        return argb(pressed ? PLATE_PRESSED : PLATE, alpha * 5f + (pressed ? 40 : 0));
    }

    /** The wide field of a stick or a touchpad: half as dense, the game shows through. */
    protected int fieldColor() { return argb(PLATE, alpha * 2.5f); }

    /** The thin line round a control; the editor's blue one while it is selected ({@link #highlighted}). */
    protected int rimColor() { return highlighted ? 0xFF33C0FF : argb(RIM, 30 + alpha * 2f); }

    protected float rimWidth() { return dp(highlighted ? 3f : 1.5f); }

    /** What is drawn on the plate: an icon, a label, grip lines. */
    protected int inkColor(boolean pressed) { return argb(pressed ? INK_PRESSED : INK, 75 + alpha * 5.5f + (pressed ? 40 : 0)); }

    private static int argb(int rgb, float a) { return rgb | clampInt(Math.round(a), 0, 255) << 24; }

    /** dp -> px helper using the parent view's density. */
    protected float dp(float v) { return v * view.density(); }

    // --- contract ---
    public abstract void draw(Canvas c);
    public abstract boolean isPointOver(float x, float y);
    /** Play-mode touch. Return true if this element consumed the event. */
    public abstract boolean handleTouch(MotionEvent e);
    /** Release any held input + reset visual state (called when leaving play mode). */
    public abstract void reset();

    /**
     * Called at the very start of a new gesture (first finger down, no other pointers active).
     * At that moment no element can legitimately still own a pointer, so clear any STALE pointer
     * ownership (and release a stuck hold) — this fixes the "first tap on a stick/button after a
     * menu just pans the map" bug, where a leftover pointerId rejected the fresh touch-down.
     * Default = reset(); ButtonElement overrides it to PRESERVE intentional toggle latches.
     */
    public void clearStalePointer() { reset(); }
    public abstract ControlElementDescription describe();
    /** Short human label for the editor "selected: ..." line. */
    public abstract String editorLabel();

    protected ControlElementDescription baseDescribe(ControlElementDescription d) {
        d.centerXRelative = centerXRel;
        d.centerYRelative = centerYRel;
        d.scale = scale;
        d.alpha = alpha;
        return d;
    }

    protected static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
    protected static int clampInt(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
