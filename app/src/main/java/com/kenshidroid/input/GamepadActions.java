package com.kenshidroid.input;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.EnumMap;
import java.util.Map;

/**
 * Kenshi: the player's own action for a gamepad button, set in the launcher (GamepadActionsActivity). A button
 * without one keeps Kenshi's default layout (GamepadHandler), including its double uses (A tapped or held, B with
 * Y/X); a button with one does that single action, held while the button is.
 *
 * Saved in SharedPreferences, one key per button (its {@link Slot} name) holding a {@link Binding} name.
 */
public final class GamepadActions {

    /** The buttons an action can be set for, in the editor's order. */
    public enum Slot {
        A, B, X, Y, LB, RB, LT, RT, SELECT, START, L3, R3,
        DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT
    }

    private static final String PREFS = "kenshi_gamepad_actions";

    private static final Map<Slot, Binding> current = new EnumMap<>(Slot.class);

    private GamepadActions() {}

    /** Reads the saved actions; call before the game uses the gamepad. */
    public static void load(Context ctx) {
        current.clear();
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        for (Slot s : Slot.values()) {
            Binding b = Binding.fromName(p.getString(s.name(), null), null);
            if (b != null) current.put(s, b);
        }
    }

    /** The player's action for {@code slot}, null for the default. */
    public static Binding get(Slot slot) {
        return current.get(slot);
    }

    /** Sets the action of {@code slot}; null returns it to the default. */
    public static void set(Context ctx, Slot slot, Binding action) {
        SharedPreferences.Editor e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        if (action == null) {
            current.remove(slot);
            e.remove(slot.name());
        } else {
            current.put(slot, action);
            e.putString(slot.name(), action.name());
        }
        e.apply();
    }

    /** Returns every button to the default. */
    public static void reset(Context ctx) {
        current.clear();
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
    }
}
