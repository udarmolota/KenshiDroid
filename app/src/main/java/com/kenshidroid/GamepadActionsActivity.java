package com.kenshidroid;

import android.graphics.Insets;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.kenshidroid.game.GameInstance;
import com.kenshidroid.game.GameInstanceManager;
import com.kenshidroid.input.Binding;
import com.kenshidroid.input.GamepadActions;

import java.util.ArrayList;
import java.util.List;

/**
 * Kenshi: the player's own action for each gamepad button (GamepadActions). Each button has a list: first "Default"
 * with what the built-in layout does, then "Nothing" and every action the on-screen buttons can have. A simple
 * button-to-action editor: the default layout's double uses (A tapped or held, B with Y/X) are not offered here.
 *
 * Opened from the drawer. The actions are per instance, chosen at the top: the only one is chosen already, of several
 * none is, and a change before one is chosen shows a message instead.
 */
public class GamepadActionsActivity extends AppCompatActivity {

    private LinearLayout rows;
    /** The instance whose buttons are shown, null until one is chosen. */
    private String instance;
    /** The rows' views count before the first button row: the instance label and list, and the note. */
    private static final int HEAD_VIEWS = 3;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_gamepad_actions);

        // Edge-to-edge: pad the root by the system bars, as GamepadMapperActivity does.
        findViewById(R.id.actions_root).setOnApplyWindowInsetsListener((v, wi) -> {
            Insets bars = wi.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return wi;
        });
        MaterialToolbar toolbar = findViewById(R.id.actions_toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        rows = findViewById(R.id.actions_rows);
        bindInstances();
        findViewById(R.id.actions_reset).setOnClickListener(v -> {
            if (!instanceChosen()) return;
            GamepadActions.reset(this, instance);
            showRows();
        });
    }

    /** The instance list: the only instance chosen, several with an empty first entry and none chosen. */
    private void bindInstances() {
        GameInstanceManager mgr = GameInstanceManager.requireSingleton();
        mgr.reload();
        final List<String> names = new ArrayList<>();
        for (GameInstance gi : mgr.getInstances()) names.add(gi.getName());
        final boolean several = names.size() != 1;
        List<String> texts = new ArrayList<>();
        if (several) texts.add(getString(R.string.gamepad_instance_choose));
        texts.addAll(names);

        Spinner spinner = findViewById(R.id.actions_instance);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, texts);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                int index = several ? pos - 1 : pos;
                instance = index >= 0 && index < names.size() ? names.get(index) : null;
                showRows();
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        instance = several ? null : names.get(0);
        showRows();
    }

    /** True when an instance is chosen; otherwise says to choose one first. */
    private boolean instanceChosen() {
        if (instance != null) return true;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.gamepad_no_instance_title)
                .setMessage(R.string.gamepad_no_instance_msg)
                .setPositiveButton(android.R.string.ok, null)
                .show();
        return false;
    }

    /** The button rows, with the chosen instance's actions (all defaults while none is chosen). */
    private void showRows() {
        if (rows.getChildCount() > HEAD_VIEWS) rows.removeViews(HEAD_VIEWS, rows.getChildCount() - HEAD_VIEWS);
        if (instance != null) GamepadActions.load(this, instance);
        addRows();
    }

    /** One row per button: its name and the list of actions. */
    private void addRows() {
        String[] names = getResources().getStringArray(R.array.gamepad_actions_buttons);
        String[] defaults = getResources().getStringArray(R.array.gamepad_actions_defaults);
        GamepadActions.Slot[] slots = GamepadActions.Slot.values();
        for (int i = 0; i < slots.length; i++) addRow(slots[i], names[i], defaults[i]);
    }

    private void addRow(GamepadActions.Slot slot, String name, String defaultUse) {
        float density = getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);

        TextView label = new TextView(this);
        label.setText(name);
        label.setTextSize(15);
        row.addView(label, new LinearLayout.LayoutParams((int) (110 * density), LinearLayout.LayoutParams.WRAP_CONTENT));

        // The choices: index 0 the default, then Binding.NONE ("Nothing") and the other bindings.
        List<Binding> actions = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        actions.add(null);
        texts.add(getString(R.string.gamepad_actions_default, defaultUse));
        actions.add(Binding.NONE);
        texts.add(getString(R.string.gamepad_actions_none));
        for (Binding b : Binding.values()) {
            if (b == Binding.NONE) continue;
            actions.add(b);
            texts.add(b.label);
        }

        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, texts);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        int shown = instance == null ? 0 : Math.max(0, actions.indexOf(GamepadActions.get(slot)));
        spinner.setSelection(shown, false);
        final int[] last = { shown };   // the list reports its first layout as a selection too: not a change
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (pos == last[0]) return;
                if (!instanceChosen()) {
                    spinner.setSelection(last[0], false);   // back to the default
                    return;
                }
                last[0] = pos;
                GamepadActions.set(GamepadActionsActivity.this, instance, slot, actions.get(pos));
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        row.addView(spinner, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (6 * density);
        rows.addView(row, lp);
    }
}
