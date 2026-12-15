package com.kenshidroid;

import android.app.Activity;
import android.text.InputType;
import android.widget.EditText;
import android.widget.FrameLayout;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.function.Consumer;

/**
 * Asks the name of the instance a game download becomes, before the download starts: the downloaded files are
 * moved into it as they are, so the name is fixed up front. The field starts with the first free default name.
 * The rules are the new-instance screen's (NewInstanceFragment): letters, digits, '.', '_' and '-' only (other
 * characters become '-'), at most 40 characters, and no instance of that name yet.
 */
public final class InstanceNameDialog {
    private static final int MAX_NAME_LEN = 40;

    private InstanceNameDialog() {}

    /** The name as an instance folder can hold it: other characters become '-', no '-' at the ends. */
    public static String sanitize(String raw) {
        return raw.trim().replaceAll("[^A-Za-z0-9._-]+", "-").replaceAll("^-+|-+$", "");
    }

    /** Shows the dialog; {@code onName} gets the checked name when the player confirms it. */
    public static void show(Activity activity, Consumer<String> onName) {
        EditText field = new EditText(activity);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setHint(R.string.instance_name_hint);
        field.setText(AppStorage.freeDefaultInstanceName());
        field.setSelectAllOnFocus(true);
        FrameLayout box = new FrameLayout(activity);
        int pad = (int) (20 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(field);

        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.download_instance_name_title)
                .setView(box)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        // Set after show(): an error keeps the dialog open.
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = sanitize(field.getText().toString());
            if (name.isEmpty()) { field.setError(activity.getString(R.string.error_name_required)); return; }
            if (name.length() > MAX_NAME_LEN) {
                field.setError(activity.getString(R.string.error_name_too_long, MAX_NAME_LEN));
                return;
            }
            if (AppStorage.requireSingleton().getInstanceDir(name).exists()) {
                field.setError(activity.getString(R.string.error_name_exists));
                return;
            }
            dialog.dismiss();
            onName.accept(name);
        }));
        dialog.show();
    }
}
