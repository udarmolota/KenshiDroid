package com.kenshidroid.fragments;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.method.ScrollingMovementMethod;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.kenshidroid.InstanceBackup;
import com.kenshidroid.R;
import com.kenshidroid.SteamAnonModDownloader;
import com.kenshidroid.SteamDownloadSpike;
import com.kenshidroid.SteamDownloadState;
import com.kenshidroid.StorageAccess;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * "Download game (Steam)" screen — front-end for the in-app Steam downloader (SteamDownloadSpike).
 * One page, two tabs sharing the console log:
 *   • Game — downloads Kenshi under the player's Steam account straight into a new instance, optionally
 *     keeping a zip copy in the public Download folder.
 *   • Mods — public Workshop items, anonymously, as zips (needs All-files access).
 * Login is sent to Steam (like DepotDownloader) and never stored; the token lives only in memory.
 */
public class DownloadFragment extends Fragment implements SteamDownloadState.View {
    /** Workshop ids to download right away, space-separated (from the Steam Workshop screen). */
    public static final String ARG_MOD_IDS = "mod_ids";

    private final Handler mainH = new Handler(Looper.getMainLooper());

    private EditText etUser, etPass, etModsIds, etModsBrowserId;
    private Button btnStart, btnModsStart, btnModsBrowser, btnCancel;
    private CheckBox cbBackupZip;
    private ProgressBar progress;
    private TextView tvStatus;
    private View blockLogin, sectionGame, sectionMods, sectionModsBrowser, tvLoginNote, btnInstallContent;
    private android.content.Context appCtx;   // for the keep-alive service (valid even if detached)

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_download, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(v, savedInstanceState);
        appCtx = requireContext().getApplicationContext();
        etUser     = v.findViewById(R.id.et_dl_user);
        cbBackupZip = v.findViewById(R.id.cb_dl_backup_zip);
        cbBackupZip.setText(getString(R.string.download_backup_zip, InstanceBackup.freeSpace() >> 30));
        etPass     = v.findViewById(R.id.et_dl_pass);
        btnStart   = v.findViewById(R.id.btn_dl_start);
        etModsIds  = v.findViewById(R.id.et_mods_ids);
        btnModsStart = v.findViewById(R.id.btn_mods_start);
        etModsBrowserId = v.findViewById(R.id.et_mods_browser_id);
        btnModsBrowser = v.findViewById(R.id.btn_mods_browser);
        progress   = v.findViewById(R.id.progress_dl);
        tvStatus   = v.findViewById(R.id.tv_dl_status);
        blockLogin  = v.findViewById(R.id.block_login);
        sectionGame = v.findViewById(R.id.section_game);
        sectionMods = v.findViewById(R.id.section_mods);
        sectionModsBrowser = v.findViewById(R.id.section_mods_browser);
        tvLoginNote = v.findViewById(R.id.tv_login_note);

        btnInstallContent = v.findViewById(R.id.btn_install_content);
        btnCancel = v.findViewById(R.id.btn_dl_cancel);
        tvStatus.setMovementMethod(new ScrollingMovementMethod());   // make the log area scrollable
        btnStart.setOnClickListener(view -> startGame());
        btnModsStart.setOnClickListener(view -> startMods());
        btnModsBrowser.setOnClickListener(view -> openModInBrowser());
        btnCancel.setOnClickListener(view -> confirmCancel());
        btnInstallContent.setOnClickListener(view ->
                androidx.navigation.Navigation.findNavController(view).navigate(R.id.action_open_install));

        // Game / Mods selector → swap the visible section. The login block is for the game only (mods
        // download anonymously); the "install downloaded content" button is for mods only (the game
        // download becomes an instance by itself).
        com.google.android.material.button.MaterialButtonToggleGroup toggle =
                v.findViewById(R.id.toggle_dl_type);
        toggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            boolean game = checkedId == R.id.btn_type_game;
            boolean mods = checkedId == R.id.btn_type_mods;
            sectionGame.setVisibility(game ? View.VISIBLE : View.GONE);
            sectionMods.setVisibility(mods ? View.VISIBLE : View.GONE);
            sectionModsBrowser.setVisibility(mods ? View.VISIBLE : View.GONE);
            blockLogin.setVisibility(mods ? View.GONE : View.VISIBLE);
            tvLoginNote.setVisibility(mods ? View.GONE : View.VISIBLE);
            btnInstallContent.setVisibility(game ? View.GONE : View.VISIBLE);
        });
        toggle.check(R.id.btn_type_game);   // default to Game
        String queued = getArguments() == null ? null : getArguments().getString(ARG_MOD_IDS);
        if (queued != null && !queued.trim().isEmpty()) {
            toggle.check(R.id.btn_type_mods);
            etModsIds.setText(queued);
            getArguments().remove(ARG_MOD_IDS);   // once: coming back here must not start it again
            if (!SteamDownloadState.get().isDownloading()) v.post(this::startMods);
        }

        // Re-attach to a download already running in the background (the worker thread outlives this
        // fragment via SteamDownloadState), restoring the log + progress + "busy" state on return.
        SteamDownloadState st = SteamDownloadState.get();
        st.setView(this);
        tvStatus.setText(st.getLog());
        scrollLogToBottom();
        boolean busy = st.isDownloading();
        setControlsEnabled(!busy);
        btnCancel.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (busy) {
            progress.setVisibility(View.VISIBLE);
            if (st.isIndeterminate() || st.getPercent() < 0) {
                progress.setIndeterminate(true);
            } else {
                progress.setIndeterminate(false);
                progress.setProgress(st.getPercent());
            }
        } else {
            progress.setVisibility(View.GONE);
        }
    }

    @Override
    public void onDestroyView() {
        SteamDownloadState.get().clearView(this);
        super.onDestroyView();
    }

    // ---- Game ----
    private void startGame() {
        if (SteamDownloadState.get().isDownloading()) return;
        if (!loginFilled()) return;
        // Kenshi: the name of the instance the download becomes is asked first.
        com.kenshidroid.InstanceNameDialog.show(requireActivity(), this::startGame);
    }

    private void startGame(String instanceName) {
        if (!isAdded() || SteamDownloadState.get().isDownloading()) return;

        // Kenshi goes straight into the app's storage; only its zip copy needs the public /Download folder,
        // which takes All-files access on Android 11+.
        boolean backup = cbBackupZip.isChecked();
        if (backup && !StorageAccess.hasAllFilesAccess()) {
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireActivity())
                    .setTitle("Storage access needed")
                    .setMessage("The zip copy of the game goes into the public Download folder. Please grant "
                            + "\"All files access\" to KenshiDroid, then tap Download again.")
                    .setPositiveButton("Grant", (d, w) -> StorageAccess.requestAllFilesAccess(requireActivity()))
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }

        SteamDownloadState st = SteamDownloadState.get();
        SteamDownloadSpike dl = new SteamDownloadSpike(text(etUser), etPass.getText().toString(), st)
                .backupZip(backup)
                .instanceName(instanceName);
        st.begin(appCtx);
        st.setActive(dl);
        beginUi();
        new Thread(dl, "rd-download").start();
    }

    // ---- Mods (by Workshop ID) — ANONYMOUS, no login. We resolve each item's owning game
    //      (consumer_app_id) ourselves, so this works for ANY public Workshop item, not just
    //      Kenshi. Items that require ownership fall back to the browser/ggntw option below. ----
    private void startMods() {
        if (SteamDownloadState.get().isDownloading()) return;
        // Numbers, Workshop links (…?id=NUMBER) of mods or of collections: a collection is unfolded
        // into its mods by the downloader (SteamAnonModDownloader.expandCollections).
        List<Long> ids = SteamAnonModDownloader.parseWorkshopIds(text(etModsIds));
        if (ids.isEmpty()) {
            Toast.makeText(requireContext(), "Enter a Workshop ID or link (mod or collection)", Toast.LENGTH_SHORT).show();
            return;
        }

        // Mods zip into the public /Download folder → needs All-files access on Android 11+.
        if (!StorageAccess.hasAllFilesAccess()) {
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireActivity())
                    .setTitle("Storage access needed")
                    .setMessage("Mods are saved as zips into the public Download folder so you can see, "
                            + "share and reuse them. Please grant \"All files access\" to KenshiDroid, "
                            + "then tap Download again.")
                    .setPositiveButton("Grant", (d, w) -> StorageAccess.requestAllFilesAccess(requireActivity()))
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }

        SteamDownloadState st = SteamDownloadState.get();
        SteamAnonModDownloader dl = new SteamAnonModDownloader(ids, st);
        st.begin(appCtx);
        st.setActive(dl);
        beginUi();
        new Thread(dl, "rd-anon-mod").start();
    }

    private void confirmCancel() {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireActivity())
                .setMessage(R.string.download_cancel_confirm)
                .setPositiveButton(R.string.download_cancel, (d, w) -> SteamDownloadState.get().cancel())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // ---- Mods without login: ask the ggntw.com third-party service for a download link, open it in the
    //      browser (same approach as Zomdroid). The user downloads the .zip there, then Installs it. ----
    private void openModInBrowser() {
        final String id = text(etModsBrowserId);
        if (id.isEmpty()) {
            Toast.makeText(requireContext(), "Enter a Workshop ID", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(requireContext(), "Requesting download link…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String resultUrl = null, err = null;
            try {
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                        new java.net.URL("https://api.ggntw.com/steam.request").openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("Accept", "application/json, text/plain, */*");
                conn.setRequestProperty("Origin", "https://ggntw.com");
                conn.setRequestProperty("Referer", "https://ggntw.com/");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                conn.setDoOutput(true);
                String body = new org.json.JSONObject().put("url",
                        "https://steamcommunity.com/sharedfiles/filedetails/?id=" + id).toString();
                conn.getOutputStream().write(body.getBytes("UTF-8"));
                int code = conn.getResponseCode();
                java.io.InputStream is = code == 200 ? conn.getInputStream() : conn.getErrorStream();
                java.util.Scanner sc = new java.util.Scanner(is).useDelimiter("\\A");
                String resp = sc.hasNext() ? sc.next() : "";
                sc.close();
                conn.disconnect();
                if (resp.startsWith("http")) {
                    resultUrl = resp.trim();
                } else {
                    try {
                        org.json.JSONObject o = new org.json.JSONObject(resp);
                        resultUrl = o.optString("url", o.optString("link", null));
                    } catch (Exception ignored) {}
                }
                if (resultUrl == null || resultUrl.isEmpty()) err = "service returned: " + resp;
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String fUrl = resultUrl, fErr = err;
            mainH.post(() -> {
                if (!isAdded()) return;
                if (fUrl != null && !fUrl.isEmpty()) {
                    try {
                        startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(fUrl)));
                    } catch (Exception e) {
                        Toast.makeText(requireContext(), "Can't open browser: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                } else {
                    Toast.makeText(requireContext(), "Download link failed — " + (fErr != null ? fErr : "no link"),
                            Toast.LENGTH_LONG).show();
                }
            });
        }, "rd-ggntw").start();
    }

    // ---- shared ----
    private boolean loginFilled() {
        if (text(etUser).isEmpty()) { etUser.setError("Required"); return false; }
        if (etPass.getText().toString().isEmpty()) { etPass.setError("Required"); return false; }
        return true;
    }

    private void beginUi() {
        setControlsEnabled(false);
        btnCancel.setVisibility(View.VISIBLE);
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(true);   // until the first real percent arrives
        tvStatus.setText("");              // SteamDownloadState already cleared its log buffer in begin()
    }

    /** Enable/disable the start controls (everything except Cancel) while a download runs. */
    private void setControlsEnabled(boolean enabled) {
        if (btnStart != null) btnStart.setEnabled(enabled);
        if (btnModsStart != null) btnModsStart.setEnabled(enabled);
        if (btnModsBrowser != null) btnModsBrowser.setEnabled(enabled);
        if (etUser != null) etUser.setEnabled(enabled);
        if (etPass != null) etPass.setEnabled(enabled);
        if (etModsIds != null) etModsIds.setEnabled(enabled);
    }

    // ---- SteamDownloadState.View (callbacks already posted to the main thread by the state) ----
    @Override
    public void onLog(CharSequence fullLog) {
        if (tvStatus == null) return;
        tvStatus.setText(fullLog);
        scrollLogToBottom();
    }

    @Override
    public void onPercent(int percent, boolean indeterminate) {
        if (progress == null) return;
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(indeterminate);
        if (!indeterminate) progress.setProgress(Math.max(0, Math.min(100, percent)));
    }

    @Override
    public void onFinished(String message) {
        setControlsEnabled(true);
        if (progress != null) progress.setVisibility(View.GONE);
        if (btnCancel != null) btnCancel.setVisibility(View.GONE);
        if (isAdded()) {
            Toast.makeText(requireContext().getApplicationContext(), message, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public CompletableFuture<String> requestSteamGuardCode(boolean prevWrong, String email) {
        final CompletableFuture<String> fut = new CompletableFuture<>();
        mainH.post(() -> {
            if (!isAdded()) { fut.complete(""); return; }
            final EditText etCode = new EditText(requireActivity());
            etCode.setHint(email != null ? ("Code emailed to " + email) : "Steam Guard code");
            etCode.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireActivity())
                    .setTitle(prevWrong ? "Code incorrect — try again" : "Enter Steam Guard code")
                    .setView(etCode)
                    .setCancelable(false)
                    .setPositiveButton("OK", (d, w) -> fut.complete(etCode.getText().toString().trim()))
                    .show();
        });
        return fut;
    }


    private void scrollLogToBottom() {
        if (tvStatus == null) return;
        android.text.Layout layout = tvStatus.getLayout();
        if (layout != null) {
            int y = layout.getLineTop(tvStatus.getLineCount()) - tvStatus.getHeight();
            tvStatus.scrollTo(0, Math.max(0, y));
        }
    }

    private static String text(EditText e) {
        return e.getText() == null ? "" : e.getText().toString().trim();
    }
}