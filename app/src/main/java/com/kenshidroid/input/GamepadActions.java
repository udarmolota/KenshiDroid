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
 * Kept per instance: SharedPreferences, one key per instance and button ("instance:SLOT") holding a {@link Binding}
 * name. A key without an instance is from 0.1.2's first builds, when the actions were shared: read as a fallback.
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

    /** Reads {@code instance}'s saved actions; call before the game uses the gamepad. */
    public static void load(Context ctx, String instance) {
        current.clear();
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        for (Slot s : Slot.values()) {
            String name = p.getString(key(instance, s), p.getString(s.name(), null));
            Binding b = Binding.fromName(name, null);
            if (b != null) current.put(s, b);
        }
    }

    /** The player's action for {@code slot} (of the instance last loaded), null for the default. */
    public static Binding get(Slot slot) {
        return current.get(slot);
    }

    /** Sets {@code instance}'s action of {@code slot}; null returns it to the default. */
    public static void set(Context ctx, String instance, Slot slot, Binding action) {
        SharedPreferences.Editor e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        e.remove(slot.name());   // an old shared key would come back as the fallback
        if (action == null) {
            current.remove(slot);
            e.remove(key(instance, slot));
        } else {
            current.put(slot, action);
            e.putString(key(instance, slot), action.name());
        }
        e.apply();
    }

    /** Returns every button of {@code instance} to the default. */
    public static void reset(Context ctx, String instance) {
        current.clear();
        SharedPreferences.Editor e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        for (Slot s : Slot.values()) e.remove(key(instance, s)).remove(s.name());
        e.apply();
    }

    private static String key(String instance, Slot slot) {
        return instance + ":" + slot.name();
    }
}
