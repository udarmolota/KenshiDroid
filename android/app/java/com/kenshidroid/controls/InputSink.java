package com.kenshidroid.controls;

import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;

import org.libsdl.app.SDLActivity;

/**
 * Where the on-screen controls deliver their input. Same static API as ValDroid's and Zomdroid's
 * sinks, so the ported elements call it unchanged; here everything goes to SDL, which the game reads
 * through Silk.NET's SDL input: keys as Android key codes ({@code SDLActivity.onNativeKeyDown/Up}),
 * the mouse as {@code SDLActivity.onNativeMouse} (button mask, MotionEvent action, surface pixels).
 * The overlay covers the SDL surface exactly, so view pixels are surface pixels.
 *
 * <p>The right mouse button is a modifier for {@link DirectTouch}: while an on-screen button bound
 * to MOUSE_BUTTON_RIGHT is held (or toggled on), a finger on the bare screen presses the right
 * button instead of the left one. Kenshi gives orders with the right button and turns the camera
 * by dragging it. A press and release of that button with no touch in between is a right click
 * where the cursor is.
 */
public final class InputSink {
    private static final String TAG = "KenshiDroid/InputSink";

    private InputSink() {}

    // ------------------------------------------------------------------ diagnostics

    private static Boolean diag;

    /** KENSHIDROID_DIAG=1 in the environment: the touchpad and mouse stick log their tap decisions. */
    public static boolean isDiag() {
        if (diag == null) diag = "1".equals(System.getenv("KENSHIDROID_DIAG"));
        return diag;
    }

    /** A tap decision of the touchpad or the mouse stick, under KENSHIDROID_DIAG=1. */
    public static void logTap(String who, boolean accepted, float dist, long elapsedMs, long eventMs) {
        if (!isDiag()) return;
        Log.i(TAG, "tap " + (accepted ? "accepted" : "rejected") + " on " + who + ": moved " + (int) dist
                + " px, " + elapsedMs + " ms by the clock, " + eventMs + " ms by the touch times");
    }

    // ------------------------------------------------------------------ geometry

    // The elements send the cursor as "view px * render scale" (Zomdroid's convention). The game
    // surface is the whole view here, so only the scale is undone.
    private static float renderScale = 1f;

    /** Called by InputControlsView whenever the render scale or the game rect changes. */
    static void setGeometry(float scale, int left, int top, int w, int h) {
        renderScale = scale > 0f ? scale : 1f;
    }

    // ------------------------------------------------------------------ keyboard

    public static void sendKeyboard(int key, boolean isPressed) {
        int code = androidKeyForGlfw(key);
        if (code == KeyEvent.KEYCODE_UNKNOWN) {
            Log.w(TAG, "no Android key code for GLFW key " + key);
            return;
        }
        try {
            if (isPressed) SDLActivity.onNativeKeyDown(code);
            else SDLActivity.onNativeKeyUp(code);
        } catch (UnsatisfiedLinkError e) {
            // The editor runs without the game: nothing to deliver to.
        }
    }

    /** Not delivered: SDL makes text from its own text-input session, not from key presses. */
    public static void sendChar(int codepoint) {}

    // ------------------------------------------------------------------ mouse

    private static final int LEFT = MotionEvent.BUTTON_PRIMARY;
    private static final int RIGHT = MotionEvent.BUTTON_SECONDARY;
    private static final int MIDDLE = MotionEvent.BUTTON_TERTIARY;

    /** Kenshi shows its own mouse cursor at all times, so the overlay draws none. */
    static final boolean GAME_DRAWS_CURSOR = true;

    private static float cursorX, cursorY;   // surface px
    private static int buttonMask;           // what SDL believes is held
    private static boolean rightHeld;        // the modifier, see the class comment
    private static boolean rightUsed;        // a direct touch used the modifier since it went down

    /** The game holds no mouse here that the overlay could ask about. */
    public static boolean isMouseLocked() {
        return false;
    }

    /** False: there is no mouse-lock signal, so callers must not read "not locked" as "in a menu". */
    public static boolean hasMouseLockSignal() {
        return false;
    }

    public static boolean isGameCursorHidden() {
        return false;
    }

    /** Nothing moves the pointer behind the overlay's back. */
    static float[] pointerInView() {
        return null;
    }

    /** Relative movement (touchpad, mouse stick), in view px * render scale. */
    public static void sendCursorDelta(double dx, double dy) {
        moveTo(cursorX + (float) (dx / renderScale), cursorY + (float) (dy / renderScale));
    }

    /** Absolute position, in view px * render scale. */
    public static void sendCursorPos(double x, double y) {
        moveTo((float) (x / renderScale), (float) (y / renderScale));
    }

    /** GLFW button 0/1/2 = left/right/middle; the right one is the direct-touch modifier. */
    public static void sendMouseButton(int button, boolean isPressed) {
        switch (button) {
            case 0:
                press(LEFT, isPressed);
                return;
            case 1:
                if (isPressed) {
                    rightHeld = true;
                    rightUsed = false;
                } else {
                    rightHeld = false;
                    if (!rightUsed) {
                        press(RIGHT, true);
                        press(RIGHT, false);
                    }
                }
                return;
            case 2:
                press(MIDDLE, isPressed);
                return;
            default:
        }
    }

    public static void sendMouseScroll(double xoffset, double yoffset) {
        if (xoffset == 0 && yoffset == 0) return;
        try {
            SDLActivity.onNativeMouse(buttonMask, MotionEvent.ACTION_SCROLL, (float) xoffset, (float) yoffset, false);
        } catch (UnsatisfiedLinkError e) {
            // no game behind the overlay (the editor)
        }
    }

    /** The button a finger on the bare screen presses: the right one while its modifier is held. */
    static int directButton() {
        if (!rightHeld) return LEFT;
        rightUsed = true;
        return RIGHT;
    }

    /** A direct touch: the cursor jumps to the finger (surface px). */
    static void moveTo(float x, float y) {
        cursorX = x;
        cursorY = y;
        try {
            SDLActivity.onNativeMouse(buttonMask, buttonMask != 0 ? MotionEvent.ACTION_MOVE : MotionEvent.ACTION_HOVER_MOVE,
                    x, y, false);
        } catch (UnsatisfiedLinkError e) {
            // no game behind the overlay (the editor)
        }
    }

    /** Presses or releases one Android mouse button (a MotionEvent.BUTTON_* bit) at the cursor. */
    static void press(int androidButton, boolean isPressed) {
        int mask = isPressed ? (buttonMask | androidButton) : (buttonMask & ~androidButton);
        if (mask == buttonMask) return;
        buttonMask = mask;
        try {
            // SDL finds the changed button by comparing the mask with the one it saw last.
            SDLActivity.onNativeMouse(mask, isPressed ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_UP, cursorX, cursorY, false);
        } catch (UnsatisfiedLinkError e) {
            // no game behind the overlay (the editor)
        }
    }

    // ------------------------------------------------------------------ gamepad

    // The game is played with keyboard and mouse; gamepad elements of an imported layout do nothing.

    public static void sendJoystickAxis(int axis, float state) {}

    public static void sendJoystickDpad(int dpad, char state) {}

    public static void sendJoystickButton(int button, boolean isPressed) {}

    public static void sendJoystickConnected() {}

    // ------------------------------------------------------------------ key table

    /** GLFW key code -> Android key code. The one table every on-screen key uses. */
    static int androidKeyForGlfw(int key) {
        if (key >= 65 && key <= 90) return KeyEvent.KEYCODE_A + (key - 65);          // A..Z
        if (key >= 48 && key <= 57) return KeyEvent.KEYCODE_0 + (key - 48);          // 0..9
        if (key >= 290 && key <= 301) return KeyEvent.KEYCODE_F1 + (key - 290);      // F1..F12
        if (key >= 320 && key <= 329) return KeyEvent.KEYCODE_NUMPAD_0 + (key - 320);
        switch (key) {
            case 32:  return KeyEvent.KEYCODE_SPACE;
            case 39:  return KeyEvent.KEYCODE_APOSTROPHE;
            case 44:  return KeyEvent.KEYCODE_COMMA;
            case 45:  return KeyEvent.KEYCODE_MINUS;
            case 46:  return KeyEvent.KEYCODE_PERIOD;
            case 47:  return KeyEvent.KEYCODE_SLASH;
            case 59:  return KeyEvent.KEYCODE_SEMICOLON;
            case 61:  return KeyEvent.KEYCODE_EQUALS;
            case 91:  return KeyEvent.KEYCODE_LEFT_BRACKET;
            case 92:  return KeyEvent.KEYCODE_BACKSLASH;
            case 93:  return KeyEvent.KEYCODE_RIGHT_BRACKET;
            case 96:  return KeyEvent.KEYCODE_GRAVE;
            case 256: return KeyEvent.KEYCODE_ESCAPE;
            case 257: return KeyEvent.KEYCODE_ENTER;
            case 258: return KeyEvent.KEYCODE_TAB;
            case 259: return KeyEvent.KEYCODE_DEL;             // Backspace
            case 260: return KeyEvent.KEYCODE_INSERT;
            case 261: return KeyEvent.KEYCODE_FORWARD_DEL;     // Delete
            case 262: return KeyEvent.KEYCODE_DPAD_RIGHT;
            case 263: return KeyEvent.KEYCODE_DPAD_LEFT;
            case 264: return KeyEvent.KEYCODE_DPAD_DOWN;
            case 265: return KeyEvent.KEYCODE_DPAD_UP;
            case 266: return KeyEvent.KEYCODE_PAGE_UP;
            case 267: return KeyEvent.KEYCODE_PAGE_DOWN;
            case 268: return KeyEvent.KEYCODE_MOVE_HOME;
            case 269: return KeyEvent.KEYCODE_MOVE_END;
            case 280: return KeyEvent.KEYCODE_CAPS_LOCK;
            case 281: return KeyEvent.KEYCODE_SCROLL_LOCK;
            case 282: return KeyEvent.KEYCODE_NUM_LOCK;
            case 283: return KeyEvent.KEYCODE_SYSRQ;           // Print Screen
            case 284: return KeyEvent.KEYCODE_BREAK;           // Pause
            case 330: return KeyEvent.KEYCODE_NUMPAD_DOT;
            case 331: return KeyEvent.KEYCODE_NUMPAD_DIVIDE;
            case 332: return KeyEvent.KEYCODE_NUMPAD_MULTIPLY;
            case 333: return KeyEvent.KEYCODE_NUMPAD_SUBTRACT;
            case 334: return KeyEvent.KEYCODE_NUMPAD_ADD;
            case 335: return KeyEvent.KEYCODE_NUMPAD_ENTER;
            case 340: return KeyEvent.KEYCODE_SHIFT_LEFT;
            case 341: return KeyEvent.KEYCODE_CTRL_LEFT;
            case 342: return KeyEvent.KEYCODE_ALT_LEFT;
            case 344: return KeyEvent.KEYCODE_SHIFT_RIGHT;
            case 345: return KeyEvent.KEYCODE_CTRL_RIGHT;
            case 346: return KeyEvent.KEYCODE_ALT_RIGHT;
            default:  return KeyEvent.KEYCODE_UNKNOWN;
        }
    }
}
