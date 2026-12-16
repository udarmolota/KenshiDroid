package com.kenshidroid.input;

/**
 * Where the on-screen controls (and a gamepad, through them) deliver their input: the {@link Backend}
 * the game screen installs (ClrInput); nothing goes anywhere without one. Coordinates are game pixels;
 * buttons and keys are SDL's, as the bindings are.
 */
public final class InputSink {
    private InputSink() {}

    public interface Backend {
        /** The cursor moved. */
        void touch(int x, int y);
        /** 1 = left, 2 = middle, 3 = right. */
        void button(int button, boolean down, int x, int y);
        /** One wheel step; dy +1 = up (zoom in). */
        void scroll(int x, int y, int dy);
        void key(int sdlScancode, int sdlKeycode, boolean down);
        void text(String text);
        /** The on-screen TOGGLE_KEYBOARD button. */
        void toggleKeyboard();
    }

    private static volatile Backend backend;

    public static void setBackend(Backend b) {
        backend = b;
    }

    public static boolean hasBackend() {
        return backend != null;
    }

    public static void touch(int x, int y) {
        Backend b = backend;
        if (b != null) b.touch(x, y);
    }

    public static void button(int button, boolean down, int x, int y) {
        Backend b = backend;
        if (b != null) b.button(button, down, x, y);
    }

    public static void scroll(int x, int y, int dy) {
        Backend b = backend;
        if (b != null) b.scroll(x, y, dy);
    }

    public static void key(int sdlScancode, int sdlKeycode, boolean down) {
        Backend b = backend;
        if (b != null) b.key(sdlScancode, sdlKeycode, down);
    }

    public static void text(String text) {
        Backend b = backend;
        if (b != null) b.text(text);
    }

    public static void toggleKeyboard() {
        Backend b = backend;
        if (b != null) b.toggleKeyboard();
    }
}
