package com.kenshidroid.controls;

import android.app.Activity;
import android.view.ViewGroup;

/**
 * Puts the on-screen controls over the game. Called from the game activity (C#, MainActivity) by name
 * through JNI, so the .NET side needs no binding for this package.
 */
public final class GameOverlay {
    private static InputControlsView view;

    private GameOverlay() {}

    /**
     * Adds the controls above the activity's content (SDL's surface) and loads the saved layout, or
     * the bundled one. Call on the UI thread, once the activity has its content view.
     */
    public static void attach(Activity activity) {
        ControlsStorage.setHome(activity.getFilesDir());
        view = new InputControlsView(activity);
        view.setInstanceName(null);
        view.setKeyboardToggleListener(() -> keyboardToggle = true);
        activity.addContentView(view, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private static volatile boolean keyboardToggle;

    /**
     * True once after the on-screen keyboard button (UI_TOGGLE_KEYBOARD) was pressed. The game thread asks every
     * frame (AndroidWindow.DoEvents) and starts or stops SDL's text input there: that shows or hides Android's
     * keyboard and makes SDL deliver what is typed as text.
     */
    public static boolean takeKeyboardToggle() {
        if (!keyboardToggle) return false;
        keyboardToggle = false;
        return true;
    }

    /** Releases every held key and button: the activity is pausing or closing. */
    public static void releaseAll() {
        if (view != null) view.resetAll();
    }
}
