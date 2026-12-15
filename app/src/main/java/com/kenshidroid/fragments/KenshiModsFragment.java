package com.kenshidroid.fragments;

import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.Navigation;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.kenshidroid.R;
import com.kenshidroid.game.GameInstance;
import com.kenshidroid.game.GameInstanceManager;
import com.kenshidroid.game.KenshiEngine;
import com.kenshidroid.game.KenshiMods;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Kenshi's mods of an instance (KenshiMods): the enabled ones in load order, then the rest. A switch enables or
 * disables a mod, the arrows move it in the load order (a later mod overrides an earlier one), the bin deletes it.
 * Every change is written to data/mods.cfg at once, the file the game and MeitouClient read. Adding mods: the
 * install screen (a zip) and the Steam Workshop. Built in code: one row per mod, no list adapter needed for the
 * few dozen mods a game has.
 */
public class KenshiModsFragment extends Fragment {
    public static final String ARG_INSTANCE = ModsFragment.ARG_INSTANCE;

    private final List<GameInstance> instances = new ArrayList<>();
    private Spinner spinner;
    private LinearLayout list;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle state) {
        ScrollView scroll = new ScrollView(requireContext());
        LinearLayout root = new LinearLayout(requireContext());
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        spinner = new Spinner(requireContext());
        root.addView(spinner);

        LinearLayout buttons = new LinearLayout(requireContext());
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.addView(button(R.string.kenshi_mods_add, v ->
                Navigation.findNavController(v).navigate(R.id.action_open_install)));
        buttons.addView(button(R.string.kenshi_mods_workshop, v ->
                Navigation.findNavController(v).navigate(R.id.action_open_workshop)));
        root.addView(buttons);

        TextView hint = new TextView(requireContext());
        hint.setText(R.string.kenshi_mods_hint);
        hint.setPadding(0, dp(8), 0, dp(8));
        root.addView(hint);

        list = new LinearLayout(requireContext());
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);
        return scroll;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        for (GameInstance gi : GameInstanceManager.requireSingleton().getInstances())
            if (KenshiEngine.isKenshi(gi)) instances.add(gi);
        List<String> names = new ArrayList<>();
        int selected = 0;
        String wanted = getArguments() == null ? null : getArguments().getString(ARG_INSTANCE);
        for (int i = 0; i < instances.size(); i++) {
            names.add(instances.get(i).getName());
            if (instances.get(i).getName().equals(wanted)) selected = i;
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(selected);
        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) { refresh(); }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });
        refresh();
    }

    @Nullable
    private File game() {
        int i = spinner.getSelectedItemPosition();
        return i < 0 || i >= instances.size() ? null : new File(instances.get(i).getGamePath());
    }

    private void refresh() {
        list.removeAllViews();
        File game = game();
        if (game == null) {
            list.addView(text(getString(R.string.kenshi_mods_no_instance), false));
            return;
        }
        List<String> order = KenshiMods.reconcile(game);
        Map<String, KenshiMods.Mod> installed = KenshiMods.installed(game);
        if (installed.isEmpty()) {
            list.addView(text(getString(R.string.kenshi_mods_none), false));
            return;
        }

        list.addView(text(getString(R.string.kenshi_mods_enabled, order.size()), true));
        for (int i = 0; i < order.size(); i++) {
            KenshiMods.Mod mod = installed.get(order.get(i));
            list.addView(row(game, order.get(i), mod, true, i, order));
        }
        List<String> rest = new ArrayList<>();
        for (String name : installed.keySet()) if (!order.contains(name)) rest.add(name);
        list.addView(text(getString(R.string.kenshi_mods_disabled, rest.size()), true));
        for (String name : rest) list.addView(row(game, name, installed.get(name), false, -1, order));
    }

    /** One mod: its name and source, the switch, and for an enabled one the arrows; the bin when it is installed. */
    private View row(File game, String name, @Nullable KenshiMods.Mod mod, boolean enabled, int index, List<String> order) {
        LinearLayout row = new LinearLayout(requireContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));

        TextView label = text(name + (mod == null ? "  (" + getString(R.string.kenshi_mods_missing) + ")"
                : mod.workshop ? "  (Workshop)" : ""), false);
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (enabled) {
            row.addView(icon(android.R.drawable.arrow_up_float, index > 0, v -> move(game, order, index, -1)));
            row.addView(icon(android.R.drawable.arrow_down_float, index < order.size() - 1, v -> move(game, order, index, 1)));
        }
        if (mod != null) row.addView(icon(android.R.drawable.ic_menu_delete, true, v -> confirmDelete(game, mod)));

        MaterialSwitch toggle = new MaterialSwitch(requireContext());
        toggle.setChecked(enabled);
        toggle.setOnCheckedChangeListener((b, on) -> {
            List<String> next = new ArrayList<>(KenshiMods.enabled(game));
            if (on && !next.contains(name)) next.add(name);
            if (!on) next.remove(name);
            KenshiMods.write(game, next);
            list.post(this::refresh);
        });
        row.addView(toggle);
        return row;
    }

    private void move(File game, List<String> order, int index, int by) {
        List<String> next = new ArrayList<>(order);
        String name = next.remove(index);
        next.add(index + by, name);
        KenshiMods.write(game, next);
        refresh();
    }

    private void confirmDelete(File game, KenshiMods.Mod mod) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(mod.name)
                .setMessage(mod.workshop ? R.string.kenshi_mods_delete_workshop : R.string.kenshi_mods_delete)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    KenshiMods.delete(game, mod);
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private MaterialButton button(int text, View.OnClickListener click) {
        MaterialButton b = new MaterialButton(requireContext());
        b.setText(text);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(8));
        b.setLayoutParams(lp);
        return b;
    }

    private ImageButton icon(int drawable, boolean enabled, View.OnClickListener click) {
        ImageButton b = new ImageButton(requireContext());
        b.setImageResource(drawable);
        b.setBackground(null);
        b.setEnabled(enabled);
        b.setAlpha(enabled ? 1f : 0.3f);
        b.setOnClickListener(click);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        return b;
    }

    private TextView text(String s, boolean header) {
        TextView t = new TextView(requireContext());
        t.setText(s);
        t.setTextAppearance(header ? com.google.android.material.R.style.TextAppearance_Material3_TitleSmall
                : com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        if (header) t.setPadding(0, dp(12), 0, dp(4));
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
