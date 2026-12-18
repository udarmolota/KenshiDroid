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
import com.kenshidroid.input.Binding;
import com.kenshidroid.input.GamepadActions;

import java.util.ArrayList;
import java.util.List;

/**
 * Kenshi: the player's own action for each gamepad button (GamepadActions). Each button has a list: first "Default"
 * with what the built-in layout does, then "Nothing" and every action the on-screen buttons can have. A simple
 * button-to-action editor: the default layout's double uses (A tapped or held, B with Y/X) are not offered here.
 */
public class GamepadActionsActivity extends AppCompatActivity {

    private LinearLayout rows;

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

        GamepadActions.load(this);
        rows = findViewById(R.id.actions_rows);
        addRows();
        findViewById(R.id.actions_reset).setOnClickListener(v -> {
            GamepadActions.reset(this);
            rows.removeViews(1, rows.getChildCount() - 1);   // keep the note
            addRows();
        });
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
        spinner.setSelection(Math.max(0, actions.indexOf(GamepadActions.get(slot))), false);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                GamepadActions.set(GamepadActionsActivity.this, slot, actions.get(pos));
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
