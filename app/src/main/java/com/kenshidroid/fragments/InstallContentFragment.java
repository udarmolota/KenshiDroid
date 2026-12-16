package com.kenshidroid.fragments;

import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.kenshidroid.ContentInstaller;
import com.kenshidroid.R;
import com.kenshidroid.game.GameInstance;
import com.kenshidroid.game.GameInstanceManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Dedicated "Install mod" page: pick one or multiple .zip files from anywhere on the phone (SAF),
 * choose the target instance, then Install. A persistent page (not a dialog-from-callback)
 * so the selection survives the file-picker round trip reliably. Install itself reuses {@link ContentInstaller}.
 */
public class InstallContentFragment extends Fragment {

    private Spinner spInstance;
    private TextView tvFile;
    private List<GameInstance> instances = new ArrayList<>();
    private final List<Uri> selectedZips = new ArrayList<>();
    /** True while the spinner carries the "choose an instance" prompt at index 0. */
    private boolean hasInstancePrompt;

    private final ActivityResultLauncher<String[]> picker =
            registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(), uris -> {
                if (uris == null || uris.isEmpty()) return;
                selectedZips.clear();
                selectedZips.addAll(uris);
                updateFileText();
            });

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_install_content, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(v, savedInstanceState);
        spInstance = v.findViewById(R.id.sp_install_instance);
        tvFile     = v.findViewById(R.id.tv_install_file);
        Button btnPick = v.findViewById(R.id.btn_install_pick);
        Button btnGo   = v.findViewById(R.id.btn_install_go);

        GameInstanceManager.requireSingleton().reload();
        instances = GameInstanceManager.requireSingleton().getInstances();
        List<String> names = new ArrayList<>();
        if (instances.isEmpty()) {
            names.add(getString(R.string.no_instances));
            btnGo.setEnabled(false);
        } else {
            // With more than one instance, index 0 is a deliberate "choose an instance" placeholder
            // rather than a real instance: preselecting one makes it far too easy to install content
            // into the wrong instance without ever looking at this field. Install refuses to run while the placeholder is selected.
            // With exactly one instance there is no wrong choice to make, so the prompt would be
            // nothing but an extra tap - the instance is selected outright instead.
            hasInstancePrompt = instances.size() > 1;
            if (hasInstancePrompt) names.add(getString(R.string.choose_instance_prompt));
            for (GameInstance gi : instances) names.add(gi.getName());
        }
        ArrayAdapter<String> a = new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_spinner_item, names);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spInstance.setAdapter(a);

        // A mod .zip.
        btnPick.setOnClickListener(x -> picker.launch(com.kenshidroid.C.mime.GAME_ARCHIVE));

        btnGo.setOnClickListener(x -> {
            if (instances.isEmpty()) return;
            if (selectedZips.isEmpty()) {
                Toast.makeText(requireContext(), R.string.install_content_no_file, Toast.LENGTH_SHORT).show();
                return;
            }
            // The prompt, when present, shifts every real instance one place down. Nothing chosen →
            // say so instead of silently installing into whatever happened to be first.
            int idx = spInstance.getSelectedItemPosition() - (hasInstancePrompt ? 1 : 0);
            if (idx < 0 || idx >= instances.size()) {
                Toast.makeText(requireContext(), R.string.choose_instance_first, Toast.LENGTH_LONG).show();
                return;
            }
            GameInstance inst = instances.get(idx);
            ContentInstaller.install(requireActivity(), selectedZips, inst);
        });
    }

    private void updateFileText() {
        if (selectedZips.isEmpty()) {
            tvFile.setText(R.string.install_content_no_file);
        } else if (selectedZips.size() == 1) {
            tvFile.setText(displayName(selectedZips.get(0)));
        } else {
            StringBuilder sb = new StringBuilder();
            sb.append(getString(R.string.install_content_files_selected, selectedZips.size())).append("\n");
            for (Uri uri : selectedZips) {
                sb.append("• ").append(displayName(uri)).append("\n");
            }
            tvFile.setText(sb.toString().trim());
        }
    }

    private String displayName(Uri uri) {
        try (android.database.Cursor c = requireContext().getContentResolver().query(
                uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) return n;
            }
        } catch (Exception ignored) {}
        String seg = uri.getLastPathSegment();
        return seg != null ? seg : "selected.zip";
    }
}
