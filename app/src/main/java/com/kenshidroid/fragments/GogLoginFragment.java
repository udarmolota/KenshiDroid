package com.kenshidroid.fragments;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;

import com.kenshidroid.AppStorage;
import com.kenshidroid.GogAuth;
import com.kenshidroid.GogLibrary;
import com.kenshidroid.R;
import com.kenshidroid.StorageAccess;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * GOG sign-in screen: a WebView on GOG's own login page.
 *
 * <p>We never see the password — GOG's page handles it, along with the CAPTCHA, e-mail two-step and
 * TOTP prompts a headless login could not clear. We only watch for the navigation to Galaxy's
 * redirect target and take the authorisation code out of it; the cookies the page leaves behind in
 * Android's store are the other half of the credentials (see {@link GogAuth}).
 *
 * <p>When a session already exists the WebView is skipped and the screen looks for Kenshi in the
 * account: when found, one button downloads it through GOG Galaxy straight into a new instance.
 */
public class GogLoginFragment extends Fragment {
    private static final String TAG = "KenshiDroid/GOG";

    /**
     * How many products one scan will open. Titles are only knowable by opening each product (see
     * {@link #probeLibrary}), so this is a ceiling on requests, not on what the user owns.
     */
    private static final int SCAN_LIMIT = 100;

    /**
     * The last scan's result, kept for the life of the process: coming back to this screen then
     * shows the download button straight away, instead of an empty list and another round of requests.
     */
    private static volatile GogLibrary.Product lastScan;

    private WebView web;
    private ProgressBar progress;
    private TextView status;
    private View signedInBlock;
    /** "User ID: …" under "Signed in to GOG" in the signed-in block. */
    private TextView userLine;
    /** The redirect fires for the page load AND its sub-resources; only act on the first one. */
    private boolean codeTaken = false;
    /** True while we are loading www.gog.com purely to make GOG hand us a www session cookie. */
    private boolean establishingSession = false;
    /** Holds the Kenshi download button (renderKenshi). */
    private ViewGroup gameList;
    /** The scroll around gameList; visible only while signed in (see showSignedIn). */
    private View gameScroll;
    /**
     * Worker threads reach the UI only through this (see {@link #onUi}). requireActivity() and
     * getString() both throw once the user has left the screen, and a scan can easily outlive it.
     */
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_gog_login, container, false);
    }

    @Override
    @SuppressLint("SetJavaScriptEnabled")   // GOG's login page does not work without it
    public void onViewCreated(@NonNull View v, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(v, savedInstanceState);
        web           = v.findViewById(R.id.web_gog);
        progress      = v.findViewById(R.id.progress_gog);
        status        = v.findViewById(R.id.tv_gog_status);
        signedInBlock = v.findViewById(R.id.block_gog_signed_in);
        userLine      = v.findViewById(R.id.tv_gog_user);
        gameList      = v.findViewById(R.id.gog_game_list);
        gameScroll    = v.findViewById(R.id.scroll_gog_games);

        // Disclaimer card: collapsed by default; tapping the header expands or collapses it and the
        // arrow flips to match — the same behaviour as Settings → Advanced. Wired before the
        // signed-in early return below, because the card is on screen in both states.
        final TextView discHeader = v.findViewById(R.id.tv_gog_disclaimer_header);
        final View discText = v.findViewById(R.id.tv_gog_disclaimer_text);
        discHeader.setOnClickListener(x -> {
            boolean show = discText.getVisibility() != View.VISIBLE;
            discText.setVisibility(show ? View.VISIBLE : View.GONE);
            discHeader.setCompoundDrawablesWithIntrinsicBounds(0, 0,
                    show ? android.R.drawable.arrow_up_float : android.R.drawable.arrow_down_float, 0);
        });

        v.findViewById(R.id.btn_gog_check).setOnClickListener(x -> probeLibrary());
        v.findViewById(R.id.btn_gog_sign_out).setOnClickListener(x -> {
            GogAuth.signOut();
            lastScan = null;
            status.setText("");
            clearCards();
            showSignedIn(false);
            codeTaken = false;
            web.loadUrl(GogAuth.authUrl());
        });

        if (GogAuth.isSignedIn()) {
            showSignedIn(true);
            GogLibrary.Product shown = lastScan;
            // Who is signed in is shown in the signed-in block; the status line is for notes only.
            status.setText("");
            if (shown != null) renderKenshi(shown);
            return;
        }

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handle(request.getUrl().toString());
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                // The redirect can arrive as a plain navigation rather than one we get to override,
                // so check here too. handle() is idempotent.
                handle(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (establishingSession && url != null && url.contains("gog.com")) finishSignIn();
            }
        });

        web.loadUrl(GogAuth.authUrl());
    }

    /**
     * Swap between the login WebView and the signed-in controls. The game list and the WebView share
     * the leftover height, so exactly one of them may be visible — both at once split the screen in
     * half and pushed the sign-in page to the bottom under an empty list.
     */
    private void showSignedIn(boolean signedIn) {
        signedInBlock.setVisibility(signedIn ? View.VISIBLE : View.GONE);
        gameScroll.setVisibility(signedIn ? View.VISIBLE : View.GONE);
        web.setVisibility(signedIn ? View.GONE : View.VISIBLE);
        if (signedIn) userLine.setText(getString(R.string.gog_user_id, String.valueOf(GogAuth.userId())));
    }

    /** @return true when the URL was the login callback and we consumed it. */
    private boolean handle(String url) {
        String code = GogAuth.codeFrom(url);
        if (code == null || codeTaken) return false;
        codeTaken = true;

        web.setVisibility(View.GONE);
        progress.setVisibility(View.VISIBLE);
        status.setText(R.string.gog_login_finishing);

        new Thread(() -> {
            String error = null;
            try {
                // Flush now: the tokens are useless without the cookies the page just set, and
                // Android writes them out lazily.
                CookieManager.getInstance().flush();
                GogAuth.signInWithCode(code);
            } catch (Exception e) {
                Log.e(TAG, "sign-in failed", e);
                error = e.getMessage();
            }
            final String err = error;
            onUi(() -> {
                if (err == null) {
                    establishSession();
                } else {
                    progress.setVisibility(View.GONE);
                    status.setText(getString(R.string.gog_login_failed, err));
                }
            });
        }, "rd-gog-token").start();
        return true;
    }

    /**
     * Having the tokens is not enough to read the library: those endpoints live on www.gog.com and
     * authorise by cookie, but the OAuth flow only ever touched auth/login/embed, so no www cookie
     * exists yet (device check, 2026-09-14: the store held galaxy-login-al and galaxy-login-s on
     * login.gog.com and nothing else). Load one www page so GOG turns that login into a www
     * session. If it never finishes we carry on anyway — GogAuth.cookieHeader() falls back to
     * sending the login-host cookies, which may well be accepted.
     */
    private void establishSession() {
        establishingSession = true;
        progress.setVisibility(View.VISIBLE);
        status.setText(R.string.gog_login_finishing);
        web.loadUrl("https://www.gog.com/account");
        status.postDelayed(() -> { if (establishingSession) finishSignIn(); }, 15000);
    }

    /** Settle the sign-in once the www page has loaded (or we gave up waiting for it). */
    private void finishSignIn() {
        if (!establishingSession || !isAdded()) return;
        establishingSession = false;
        CookieManager.getInstance().flush();
        progress.setVisibility(View.GONE);
        Toast.makeText(requireContext(), R.string.gog_login_ok, Toast.LENGTH_SHORT).show();
        showSignedIn(true);
        status.setText("");
    }

    /**
     * Look for Kenshi in the account.
     *
     * <p>GOG's owned-games endpoint returns bare ids, so a title is only knowable by opening each
     * product — one request per game, which is why the scan reports its progress and stops at
     * {@link #SCAN_LIMIT}. Other games are not listed: KenshiDroid installs only Kenshi.
     */
    private void probeLibrary() {
        progress.setVisibility(View.VISIBLE);
        status.setText(R.string.gog_checking);
        clearCards();

        new Thread(() -> {
            Throwable error = null;
            GogLibrary.Product found = null;
            try {
                List<Long> owned = GogLibrary.ownedIds();
                int of = Math.min(owned.size(), SCAN_LIMIT);
                int scanned = 0;
                for (Long id : owned) {
                    if (scanned >= SCAN_LIMIT) break;
                    // Resolved on the UI side: a fragment the user has left has no resources.
                    final int at = ++scanned;
                    onUi(() -> status.setText(getString(R.string.gog_scanning, at, of)));

                    // Kenshi has no Linux installer on GOG: it comes through GOG Galaxy's content system.
                    GogLibrary.Product p = GogLibrary.details(id);
                    if (p != null && isKenshi(p.title)) { found = p; break; }
                }
            } catch (Throwable t) {
                Log.e(TAG, "library scan failed", t);
                error = t;
            }

            final Throwable err = error;
            final GogLibrary.Product kenshi = found;
            if (kenshi != null) lastScan = kenshi;
            Log.i(TAG, "library scan: " + (kenshi != null ? "Kenshi found" : "no Kenshi"));
            onUi(() -> {
                progress.setVisibility(View.GONE);
                if (err != null) {
                    status.setText(getString(R.string.gog_probe_failed,
                            String.valueOf(err.getMessage())));
                    return;
                }
                if (kenshi == null) { status.setText(R.string.gog_no_kenshi); return; }
                status.setText("");
                renderKenshi(kenshi);
            });
        }, "rd-gog-probe").start();
    }

    private void clearCards() {
        gameList.removeAllViews();
    }

    private static boolean isKenshi(String title) {
        return title != null && title.toLowerCase(java.util.Locale.US).contains("kenshi");
    }

    /**
     * Kenshi in the account: one button that downloads it through GOG Galaxy's content system (GogGalaxyDownloader)
     * straight into a new instance, with its progress in the status line.
     */
    private void renderKenshi(GogLibrary.Product game) {
        clearCards();
        com.google.android.material.button.MaterialButton b = new com.google.android.material.button.MaterialButton(requireContext());
        b.setText(getString(R.string.gog_download_kenshi, game.title));
        android.widget.CheckBox backup = new android.widget.CheckBox(requireContext());
        backup.setText(getString(R.string.download_backup_zip, com.kenshidroid.InstanceBackup.freeSpace() >> 30));
        backup.setChecked(true);   // on by default, as on the Steam screen
        b.setOnClickListener(v -> {
            if (backup.isChecked() && !com.kenshidroid.StorageAccess.hasAllFilesAccess()) {
                com.kenshidroid.StorageAccess.requestAllFilesAccess(requireActivity());
                return;
            }
            // The name of the instance the download becomes is asked first.
            com.kenshidroid.InstanceNameDialog.show(requireActivity(), name -> startKenshi(game, b, backup, name));
        });
        gameList.addView(b);
        gameList.addView(backup);
    }

    /** Downloads Kenshi through GOG Galaxy into a new instance named {@code instanceName}. */
    private void startKenshi(GogLibrary.Product game, android.widget.Button b, android.widget.CheckBox backup,
                             String instanceName) {
        if (!isAdded()) return;
        {
            backup.setEnabled(false);
            b.setEnabled(false);
            progress.setVisibility(View.VISIBLE);
            progress.setIndeterminate(true);
            new Thread(new com.kenshidroid.GogGalaxyDownloader(game.id, new com.kenshidroid.SteamDownloadSpike.Listener() {
                @Override public java.util.concurrent.CompletableFuture<String> requestSteamGuardCode(boolean wrong, String email) {
                    return java.util.concurrent.CompletableFuture.completedFuture("");
                }
                @Override public void onProgress(String message) { onUi(() -> status.setText(message)); }
                @Override public void onPercent(int pct) {
                    onUi(() -> { progress.setIndeterminate(false); progress.setProgress(pct); });
                }
                @Override public void onDone(String message) {
                    onUi(() -> {
                        progress.setVisibility(View.GONE);
                        status.setText(message);
                        b.setEnabled(true);
                        backup.setEnabled(true);
                    });
                }
            }).backupZip(backup.isChecked()).instanceName(instanceName), "kd-gog-galaxy").start();
        }
    }

    /** Run {@code r} on the UI thread — or drop it, if the screen is gone by the time it gets there. */
    private void onUi(Runnable r) {
        main.post(() -> { if (isAdded()) r.run(); });
    }

    @Override
    public void onDestroyView() {
        if (web != null) {
            web.stopLoading();
            web.setWebViewClient(new WebViewClient());
            web.destroy();
            web = null;
        }
        super.onDestroyView();
    }
}
