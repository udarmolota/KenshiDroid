package com.kenshidroid.fragments;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.fragment.app.Fragment;
import androidx.navigation.Navigation;

import com.kenshidroid.InstallerService;
import com.kenshidroid.R;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

public class NewInstanceFragment extends Fragment {

    // The instance name is a directory name in every game path. Kept short (inherited from RimDroid,
    // where it had to fit a 108-byte Unix-socket path): repack zips carry very long names.
    private static final int MAX_NAME_LEN = 40;

    private EditText etInstanceName;
    private Button   btnPickZip;
    private Button   btnInstall;
    private TextView tvSelectedZip;

    private Uri selectedZipUri;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final BroadcastReceiver installerReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            String action = intent.getAction();
            if (InstallerService.BROADCAST_DONE.equals(action)) {
                leave();
            } else if (InstallerService.BROADCAST_ERROR.equals(action)) {
                mainHandler.post(() -> {
                    btnInstall.setEnabled(true);
                    btnInstall.setText(R.string.install);
                    String msg = intent.getStringExtra(InstallerService.EXTRA_MESSAGE);
                    etInstanceName.setError(msg != null ? msg : getString(R.string.error_name_required));
                });
            }
        }
    };

    private final ActivityResultLauncher<String[]> zipPicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                selectedZipUri = uri;
                tvSelectedZip.setText(uri.getLastPathSegment());
                // Deliberately do NOT auto-fill the name from the zip filename: repack zips carry
                // very long names (see MAX_NAME_LEN). The field
                // is pre-filled with a short free default in onViewCreated; the user can still edit
                // it, and startInstall enforces the length + collision checks.
                if (etInstanceName.getText().toString().trim().isEmpty()) {
                    etInstanceName.setText(freeDefaultName());
                }
                btnInstall.setEnabled(true);
            });

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_new_instance, container, false);
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        etInstanceName = view.findViewById(R.id.et_instance_name);
        btnPickZip     = view.findViewById(R.id.btn_pick_zip);
        btnInstall     = view.findViewById(R.id.btn_install);
        tvSelectedZip  = view.findViewById(R.id.tv_selected_zip);

        btnInstall.setEnabled(false);

        // Pre-fill a short, always-fits default so most users just tap Install and never hit the
        // name-length limit; the field stays editable for anyone who wants a custom name.
        if (etInstanceName.getText().toString().trim().isEmpty()) {
            etInstanceName.setText(freeDefaultName());
        }

        // A .zip of a Kenshi game folder (InstallerService checks for data/gamedata.base).
        btnPickZip.setOnClickListener(v -> zipPicker.launch(com.kenshidroid.C.mime.GAME_ARCHIVE));

        btnInstall.setOnClickListener(v -> startInstall());

        IntentFilter f = new IntentFilter();
        f.addAction(InstallerService.BROADCAST_DONE);
        f.addAction(InstallerService.BROADCAST_ERROR);
        requireContext().registerReceiver(installerReceiver, f, Context.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        requireContext().unregisterReceiver(installerReceiver);
    }

    /** Set when an install ended while the launcher was in the background (see leave). */
    private boolean leaveOnResume;

    /**
     * Back to the launcher. Android refuses a navigation while the app is in the background (its
     * state is saved), and the screen then stayed on "Installing..." with the instance long done
     * (2026-10-18): the return waits for onResume instead.
     */
    private void leave() {
        if (!isAdded() || getView() == null) return;
        if (isStateSaved()) { leaveOnResume = true; return; }
        Navigation.findNavController(requireView()).popBackStack();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (leaveOnResume) { leaveOnResume = false; leave(); }
    }

    /** "Kenshi", or "Kenshi2"/"Kenshi3"/... — the first name with no existing instance directory. */
    private static String freeDefaultName() {
        return com.kenshidroid.AppStorage.freeDefaultInstanceName();
    }

    private void startInstall() {
        if (selectedZipUri == null) return;
        String rawName = etInstanceName.getText().toString().trim();
        // Instance name = directory name = part of every game path: sanitize to a URL/path-safe name
        // up front (no spaces or other characters a game might not escape in a path).
        final String instanceName = rawName.replaceAll("[^A-Za-z0-9._-]+", "-")
                                           .replaceAll("^-+|-+$", "");
        if (instanceName.isEmpty()) {
            etInstanceName.setError(getString(R.string.error_name_required));
            return;
        }
        // Cap the length (see MAX_NAME_LEN).
        if (instanceName.length() > MAX_NAME_LEN) {
            etInstanceName.setError(getString(R.string.error_name_too_long, MAX_NAME_LEN));
            return;
        }
        // Refuse a name whose instance directory already exists, so we never install over (or beside)
        // an existing instance. InstallerService double-checks, but catching it here gives a clear
        // field error instead of a late broadcast failure.
        if (com.kenshidroid.AppStorage.requireSingleton().getInstanceDir(instanceName).exists()) {
            etInstanceName.setError(getString(R.string.error_name_exists));
            return;
        }

        btnInstall.setEnabled(false);
        btnInstall.setText(R.string.installing);

        // Grab the context HERE, on the UI thread: copying the zip takes long enough for the user to
        // leave the screen, and requireContext()/requireActivity() from the worker then throw
        // IllegalStateException ("Fragment not attached") — an uncaught crash on a background thread,
        // seen in a tester's log. The application context outlives the fragment; UI touches go
        // through mainHandler behind an isAdded() check.
        final android.content.Context appCtx = requireContext().getApplicationContext();
        final Uri zipUri = selectedZipUri;
        final String title = getString(R.string.install_progress_installing, instanceName);
        final String copying = getString(R.string.install_progress_copying);
        InstallerService.postState(title, copying, -1);
        new Thread(() -> {
            try {
                File cacheZip = new File(appCtx.getCacheDir(), "instance.zip");
                com.kenshidroid.InstallerService.busy = true;   // the launcher must not clear it while it is copied
                long size = -1;
                try (android.database.Cursor c = appCtx.getContentResolver().query(zipUri,
                        new String[]{android.provider.OpenableColumns.SIZE}, null, null, null)) {
                    if (c != null && c.moveToFirst() && !c.isNull(0)) size = c.getLong(0);
                } catch (Exception ignored) { }
                try (InputStream in = appCtx.getContentResolver().openInputStream(zipUri);
                     FileOutputStream out = new FileOutputStream(cacheZip)) {
                    byte[] buf = new byte[65536];
                    int len;
                    long copied = 0, lastPost = 0;
                    while ((len = in.read(buf)) != -1) {
                        out.write(buf, 0, len);
                        copied += len;
                        long now = android.os.SystemClock.uptimeMillis();
                        if (size > 0 && now - lastPost >= 300) {
                            lastPost = now;
                            InstallerService.postState(title, copying, (int) Math.min(100, copied * 100 / size));
                        }
                    }
                }
                InstallerService.startInstallInstance(appCtx, cacheZip.getAbsolutePath(), instanceName);
            } catch (Exception e) {
                com.kenshidroid.InstallerService.busy = false;
                InstallerService.postIdle();
                mainHandler.post(() -> android.widget.Toast.makeText(appCtx,
                        "Install failed: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show());
            }
        }).start();
        // Back to the main screen at once: the progress shows there (as in Zomdroid), with the new
        // instance when it is done.
        leave();
    }
}
