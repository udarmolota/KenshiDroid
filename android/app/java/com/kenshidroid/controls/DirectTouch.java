package com.kenshidroid.controls;

import android.view.MotionEvent;

/**
 * Fingers on the bare screen, where no on-screen control is: the game's own mouse.
 * <ul>
 *   <li>one finger: the cursor goes to the finger and a mouse button is held while it is down, so a
 *       tap clicks and a drag drags (the selection box). The button is the left one, or the right
 *       one while its on-screen button is held or toggled on ({@link InputSink#directButton});</li>
 *   <li>a second finger: the button is released and the two fingers pinch the mouse wheel (zoom).</li>
 * </ul>
 * The overlay takes these touches itself; passed on to SDL's surface they would only ever be left
 * clicks (SDL's touch-to-mouse emulation).
 */
final class DirectTouch {
    /** Finger travel, in px, that turns the wheel by one notch while pinching. */
    private static final float PINCH_STEP = 48f;

    private int first = -1, second = -1;   // pointer ids; -1 = none
    private int button;                    // the button the first finger holds; 0 = none
    private float pinchDistance;           // distance between the fingers at the last notch

    /** DOWN / POINTER_DOWN that no element took. True when this finger is now tracked here. */
    boolean down(MotionEvent e) {
        int index = e.getActionIndex();
        int id = e.getPointerId(index);
        if (first == -1) {
            first = id;
            InputSink.moveTo(e.getX(index), e.getY(index));
            button = InputSink.directButton();
            InputSink.press(button, true);
            return true;
        }
        if (second == -1) {
            second = id;
            release();
            pinchDistance = distance(e);
            return true;
        }
        return false;
    }

    /** MOVE / UP / POINTER_UP / CANCEL, which carry every pointer. True when a tracked finger was in it. */
    boolean track(MotionEvent e) {
        if (first == -1) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                move(e);
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                return pointerUp(e.getPointerId(e.getActionIndex()));
            default:   // UP, CANCEL: the gesture is over
                reset();
                return true;
        }
    }

    /** Drops every finger and the held button (leaving the game, entering the editor). */
    void reset() {
        release();
        first = -1;
        second = -1;
    }

    private void move(MotionEvent e) {
        if (second != -1) {
            pinch(e);
            return;
        }
        int index = e.findPointerIndex(first);
        if (index >= 0) InputSink.moveTo(e.getX(index), e.getY(index));
    }

    private void pinch(MotionEvent e) {
        float d = distance(e);
        if (d < 0f) return;
        int notches = (int) ((d - pinchDistance) / PINCH_STEP);
        if (notches == 0) return;
        pinchDistance += notches * PINCH_STEP;
        InputSink.sendMouseScroll(0, notches);   // fingers apart = wheel up = zoom in
    }

    private boolean pointerUp(int id) {
        if (id == second) {
            second = -1;   // the first finger stays, without a button: no click at the end of a pinch
            return true;
        }
        if (id != first) return false;
        release();
        first = second;    // the remaining finger, if any, goes on without a button
        second = -1;
        return true;
    }

    private void release() {
        if (button != 0) InputSink.press(button, false);
        button = 0;
    }

    private float distance(MotionEvent e) {
        int a = e.findPointerIndex(first), b = e.findPointerIndex(second);
        if (a < 0 || b < 0) return -1f;
        return (float) Math.hypot(e.getX(a) - e.getX(b), e.getY(a) - e.getY(b));
    }
}
