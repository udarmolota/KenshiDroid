package com.kenshidroid;

import android.util.Log;

import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.steam.authentication.AuthPollResult;
import in.dragonbra.javasteam.steam.authentication.AuthSessionDetails;
import in.dragonbra.javasteam.steam.authentication.CredentialsAuthSession;
import in.dragonbra.javasteam.steam.authentication.IAuthenticator;
import in.dragonbra.javasteam.steam.authentication.SteamAuthentication;
import in.dragonbra.javasteam.steam.handlers.steamapps.License;
import in.dragonbra.javasteam.steam.handlers.steamapps.PICSProductInfo;
import in.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest;
import in.dragonbra.javasteam.steam.handlers.steamapps.SteamApps;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.LicenseListCallback;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSProductInfoCallback;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSTokensCallback;
import in.dragonbra.javasteam.types.AsyncJobMultiple;
import in.dragonbra.javasteam.types.KeyValue;
import in.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails;
import in.dragonbra.javasteam.steam.handlers.steamuser.SteamUser;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;
import in.dragonbra.javasteam.util.log.DefaultLogListener;
import in.dragonbra.javasteam.util.log.LogManager;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Kenshi from Steam into a new instance, under the player's own account.
 *
 * Log in (credentials, then the Steam Mobile approval push or a Steam Guard code), receive the account's
 * licenses, find Kenshi's Windows depot from the app's PICS info and fetch it chunk by chunk with
 * {@link SteamDepotFetcher} into a work folder that then becomes the instance folder.
 *
 * NO token storage: the refresh token is kept ONLY in memory (a field) for this run, never written
 * to disk. The in-memory copy lets us re-logon transparently after a transient CM disconnect WITHOUT
 * another Steam Mobile approval; the download is retried up to {@link #MAX_DOWNLOAD_ATTEMPTS} times.
 *
 * Run on a BACKGROUND thread (blocks in a callback loop + the download's completion). Pure network client.
 */
public class SteamDownloadSpike implements Runnable, Cancellable {

    private static final String TAG = "RimDroid/SteamDL";

    /** Steam's app id of Kenshi. Kenshi is Windows-only: its game files are the Windows depot's. */
    public static final int KENSHI_APP_ID = 233860;

    private static final int MAX_DOWNLOAD_ATTEMPTS = 3;
    /** Re-tries of the INITIAL sign-in if the CM connection drops mid-approval (Steam-Mobile excursion). */
    private static final int MAX_AUTH_ATTEMPTS = 3;

    public interface Listener {
        /** Steam Guard code prompt (only if the account is not approved via the Steam Mobile push). */
        CompletableFuture<String> requestSteamGuardCode(boolean previousWrong, String email);
        /** Human-readable progress line for an on-screen status view (NOT a toast). */
        void onProgress(String message);
        /** Overall depot progress 0..100 (for a determinate progress bar). Default no-op so older
         *  listeners (e.g. the debug button) need not implement it. */
        default void onPercent(int percent) {}
        /** Terminal message (success or error). */
        void onDone(String message);
    }

    private final String username, password;
    private final Listener listener;

    private SteamClient steamClient;
    private CallbackManager manager;
    private SteamUser steamUser;
    private List<License> licenseList;

    // In-memory session (never persisted) — reused to re-logon after a reconnect without re-approval.
    private volatile String accountName;
    private volatile String refreshToken;

    private volatile boolean running;
    private volatile Thread workerThread;          // the depot-download thread (interrupted on cancel)
    private volatile boolean cancelled;            // user requested cancel
    private volatile boolean doneEmitted;          // ensure exactly one terminal onDone
    private volatile boolean downloadStarted;     // a download attempt is queued/running this connection
    private volatile boolean downloadInProgress;   // a depot download is actively running
    private volatile boolean downloadCompleted;    // succeeded — stop everything
    private volatile Throwable lastError;          // the last failed attempt's error, for the final message
    private int downloadAttempts;
    private int authAttempts;                      // initial-sign-in attempts (drops during approval)

    public SteamDownloadSpike(String username, String password, Listener listener) {
        this.username = username;
        this.password = password;
        this.listener = listener;
    }

    /** Kenshi: also pack the new instance into a zip in /Download/KenshiDroid (InstanceBackup) once it is in. */
    private boolean backupZip;

    public SteamDownloadSpike backupZip(boolean on) { this.backupZip = on; return this; }

    /** Kenshi: the name of the instance the download becomes (InstanceNameDialog); null for the first free default. */
    private String instanceName;

    public SteamDownloadSpike instanceName(String name) { this.instanceName = name; return this; }

    private void progress(String m) {
        Log.i(TAG, m);
        if (listener != null) listener.onProgress(m);
    }

    private void done(String m) {
        if (doneEmitted) return;     // exactly one terminal message (cancel + a late retry-finish can race)
        doneEmitted = true;
        Log.i(TAG, "DONE: " + m);
        if (listener != null) listener.onDone(m);
    }

    /** {@link Cancellable}: stop the running download — break the blocking await + the CM loop. */
    @Override
    public void cancel() {
        cancelled = true;
        running = false;
        downloadCompleted = true;            // prevent the disconnect handler from reconnecting/retrying
        Thread w = workerThread;
        if (w != null) w.interrupt();        // break the wait for DepotDownloader; closing it stops its threads
        try { if (steamClient != null) steamClient.disconnect(); } catch (Throwable ignored) {}
        done("Download cancelled.");
    }

    @Override
    public void run() {
        try {
            LogManager.addListener(new DefaultLogListener());

            // Default client (same as the proven Milestone-0 auth spike). Depot CDN chunks are
            // downloaded by DepotDownloader's own ktor client, so no custom HTTP config is needed.
            steamClient = new SteamClient();
            manager = new CallbackManager(steamClient);
            steamUser = steamClient.getHandler(SteamUser.class);

            manager.subscribe(ConnectedCallback.class, this::onConnected);
            manager.subscribe(DisconnectedCallback.class, this::onDisconnected);
            manager.subscribe(LoggedOnCallback.class, this::onLoggedOn);
            manager.subscribe(LicenseListCallback.class, this::onLicenseList);

            running = true;
            progress("Tip: stay on ONE network (Wi-Fi or mobile) until the download finishes — "
                    + "switching mid-download can drop the sign-in.");
            progress("Connecting to Steam...");
            steamClient.connect();
            while (running) {
                manager.runWaitCallbacks(1000L);
            }
            Log.i(TAG, "Spike loop ended");
            // A finished download is packed into its zip on the worker thread, which can outlast the
            // Steam connection: let it finish before deciding that nothing was reported.
            Thread w = workerThread;
            if (w != null && w != Thread.currentThread()) w.join();
            // Safety net: never leave the UI stuck in "downloading" if the loop ended without a
            // terminal result (e.g. a disconnect path that set running=false but did not call done()).
            if (!doneEmitted) done("Stopped before finishing — please try again.");
        } catch (Throwable t) {
            Log.e(TAG, "SteamDownloadSpike crashed", t);
            done("crash: " + t);
        } finally {
            // ALWAYS tear the connection down on the way out. Otherwise a failed/finished session
            // (e.g. auth cancelled when the device switched Wi-Fi↔mobile) leaves an ORPHANED
            // SteamClient whose background ktor/reader thread keeps running; when the network then
            // changes its socket dies and the coroutine throws an UNCAUGHT exception on its own
            // thread — which hard-crashes the whole app (not caught by any try/catch here, never
            // logged). Disconnecting here cancels those coroutines cleanly so nothing is left to die.
            try { if (steamClient != null) steamClient.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private void onConnected(ConnectedCallback cb) {
        try {
            // Reconnect path: reuse the in-memory token, no second Steam Mobile approval.
            if (refreshToken != null) {
                progress("Reconnected. Logging on with cached session...");
                logOnWithToken();
                return;
            }

            progress("Connected. Authenticating '" + username + "'...");
            authAttempts++;
            AuthSessionDetails details = new AuthSessionDetails();
            details.username = username;
            details.password = password;
            details.persistentSession = false;          // do NOT persist — ephemeral token, no storage
            details.deviceFriendlyName = "KenshiDroid";
            details.authenticator = new PushAuthenticator();

            CredentialsAuthSession session =
                    new SteamAuthentication(steamClient).beginAuthSessionViaCredentials(details).get();
            progress("Approve the sign-in in your Steam Mobile app...");

            AuthPollResult poll = session.pollingWaitForResult().get();
            accountName = poll.getAccountName();
            refreshToken = poll.getRefreshToken();       // kept in memory only
            Log.i(TAG, "AUTH OK: account=" + accountName
                    + " tokenLen=" + (refreshToken == null ? 0 : refreshToken.length()));
            logOnWithToken();
        } catch (Throwable t) {
            Log.e(TAG, "Auth failed", t);
            // A CancellationException here = the CM connection DROPPED while we waited for the Steam
            // Mobile approval (e.g. the user briefly switched to the Steam app to approve), NOT a real
            // auth failure (wrong password / declined). Treat it as a transient drop: keep `running`
            // true so onDisconnected reconnects and re-runs the sign-in (a fresh approval push), up to
            // MAX_AUTH_ATTEMPTS. Only give up on a genuine failure or once attempts are exhausted.
            boolean connectionDropped =
                    (t instanceof java.util.concurrent.CancellationException)
                            || (t.getCause() instanceof java.util.concurrent.CancellationException);
            if (connectionDropped && !cancelled && authAttempts < MAX_AUTH_ATTEMPTS) {
                progress("Sign-in interrupted by a connection drop — reconnecting and asking you to "
                        + "approve again (attempt " + authAttempts + "/" + MAX_AUTH_ATTEMPTS + ")…");
                // running stays true → onDisconnected reconnects → onConnected re-runs the sign-in.
            } else {
                done("auth error: " + describe(t));
                running = false;
            }
        }
    }

    private void logOnWithToken() {
        LogOnDetails lod = new LogOnDetails();
        lod.setUsername(accountName);
        lod.setAccessToken(refreshToken);
        lod.setLoginID(149);
        progress("Logging in...");
        steamUser.logOn(lod);
    }

    private void onDisconnected(DisconnectedCallback cb) {
        Log.i(TAG, "Disconnected (userInitiated=" + cb.isUserInitiated() + ")");
        // Stop for good on a user-initiated disconnect, on success, or once retries are exhausted.
        if (cb.isUserInitiated() || downloadCompleted || downloadAttempts >= MAX_DOWNLOAD_ATTEMPTS
                || (refreshToken == null && authAttempts >= MAX_AUTH_ATTEMPTS)) {
            running = false;
            if (!downloadCompleted && !cb.isUserInitiated()) {
                done("connection lost; gave up after " + downloadAttempts + " attempt(s). "
                        + (lastError != null ? describe(lastError) : ""));
            }
            return;
        }
        // Transient drop mid-download — reconnect and let onLicenseList re-trigger the attempt.
        progress("Connection lost — reconnecting (attempt " + (downloadAttempts + 1) + ")...");
        downloadStarted = false;
        try { Thread.sleep(2000L); } catch (InterruptedException ignored) {}
        if (!running) return;   // cancelled while waiting to reconnect
        steamClient.connect();   // → onConnected reuses the cached token (no re-approval)
    }

    private void onLoggedOn(LoggedOnCallback cb) {
        if (cb.getResult() != EResult.OK) {
            done("logOn failed: " + cb.getResult());
            running = false;
            return;
        }
        progress("Logged on. Waiting for license list...");
        // The download starts in onLicenseList (DepotDownloader needs the account's licenses).
    }

    private void onLicenseList(LicenseListCallback cb) {
        if (cb.getResult() != EResult.OK) {
            done("license list failed: " + cb.getResult());
            running = false;
            return;
        }
        licenseList = cb.getLicenseList();
        progress("Got " + (licenseList == null ? 0 : licenseList.size()) + " licenses.");

        // Start exactly one download attempt per (re)connect; never while one is in flight or done.
        if (downloadStarted || downloadInProgress || downloadCompleted) return;
        downloadStarted = true;
        Thread t = new Thread(this::downloadKenshi, "rd-depot-dl");
        workerThread = t;            // tracked so cancel() can interrupt the blocking download
        t.start();
    }

    /** PICS product info of an app (plus the given packages). Bounded so it can't hang. */
    private List<PICSProductInfoCallback> queryAppInfo(List<PICSRequest> pkgReqs, int appId) throws Exception {
        SteamApps apps = steamClient.getHandler(SteamApps.class);

        // Access token for the base app's product info (owned, but Steam usually wants the token).
        long appToken = 0L;
        try {
            PICSTokensCallback tk = apps.picsGetAccessTokens(
                    Collections.singletonList(appId), Collections.<Integer>emptyList())
                    .toFuture().get(30, TimeUnit.SECONDS);
            Long t = tk.getAppTokens().get(appId);
            if (t != null) appToken = t;
        } catch (Throwable ignored) { /* try without a token */ }

        List<PICSRequest> appReqs = Collections.singletonList(new PICSRequest(appId, appToken));
        AsyncJobMultiple.ResultSet<PICSProductInfoCallback> rs =
                apps.picsGetProductInfo(appReqs, pkgReqs).toFuture().get(60, TimeUnit.SECONDS);
        return rs.getResults();
    }

    /** The manifest a depot ("depots/&lt;id&gt;" of the app info) has on a branch, 0 if none. */
    private static long manifestOnBranch(KeyValue depot, String branch) {
        KeyValue m = depot.get("manifests").get(branch);
        String gid = m.get("gid").asString();          // current layout: manifests/<branch>/gid
        if (gid == null || gid.isEmpty()) gid = m.asString();   // older layout: manifests/<branch> = gid
        if (gid == null || gid.isEmpty()) return 0L;
        try {
            return Long.parseUnsignedLong(gid.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /**
     * {depot, manifest, build id} of Kenshi's game files on the public branch, from the app's PICS info: the depot
     * for Windows that is not a DLC's and has a manifest there. Zeros when Steam tells nothing.
     */
    private long[] kenshiDepot() {
        try {
            for (PICSProductInfoCallback cb : queryAppInfo(Collections.<PICSRequest>emptyList(), KENSHI_APP_ID)) {
                PICSProductInfo app = cb.getApps().get(KENSHI_APP_ID);
                if (app == null) continue;
                KeyValue depots = app.getKeyValues().get("depots");
                long build = depots.get("branches").get("public").get("buildid").asLong(0L);
                for (KeyValue depot : depots.getChildren()) {
                    int id;
                    try { id = Integer.parseInt(depot.getName()); }
                    catch (NumberFormatException e) { continue; }
                    if (depot.get("dlcappid").asInteger(0) > 0) continue;
                    String os = depot.get("config").get("oslist").asString();
                    if (os != null && !os.isEmpty() && !os.contains("windows")) continue;
                    long gid = manifestOnBranch(depot, "public");
                    if (gid == 0L) continue;
                    Log.i(TAG, "Kenshi: depot " + id + ", manifest " + Long.toUnsignedString(gid) + ", build " + build);
                    return new long[] { id, gid, build };
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "PICS lookup for Kenshi failed", t);
        }
        return new long[] { 0L, 0L, 0L };
    }

    /**
     * Kenshi from Steam straight into a new instance: the depot downloads into a work folder in the app's storage
     * (resumable per file), which then becomes the instance folder by a rename. No zip on the way: packing and
     * unpacking 12 GB would take as long as the download and need twice the space; a zip copy is optional
     * (backupZip).
     */
    private void downloadKenshi() {
        downloadInProgress = true;
        downloadAttempts++;
        lastError = null;
        long[] found = kenshiDepot();
        if (found[1] == 0L) {
            finish("Cannot download Kenshi: Steam did not list its game files (is Kenshi in this account?).");
            return;
        }
        int depot = (int) found[0];
        long gid = found[1];
        AppStorage storage = AppStorage.requireSingleton();
        File work = new File(new File(storage.getHomePath(), "game_download"), "Kenshi_" + Long.toUnsignedString(gid));
        if (downloadAttempts == 1 && new File(work, SteamDepotFetcher.doneListName(depot, gid)).exists())
            progress("Found partial download — resuming where it stopped…");
        progress("[attempt " + downloadAttempts + "] Kenshi, depot " + depot + ", manifest " + Long.toUnsignedString(gid));
        try {
            // Chunk by chunk with a few MB of memory, not DepotDownloader: that one buffers the depot and ran a
            // 5 GB game out of memory in Zomdroid; Kenshi is 12 GB.
            new SteamDepotFetcher(steamClient, KENSHI_APP_ID, depot, gid, work, new SteamDepotFetcher.Progress() {
                @Override public void message(String m) { progress(m); }
                @Override public void percent(int pct) { if (listener != null) listener.onPercent(pct); }
            }, () -> running && !cancelled).run();
            if (cancelled || !running) return;
            downloadCompleted = true;
            installKenshi(work, depot, gid);
        } catch (Throwable t) {
            if (cancelled) return;
            Log.e(TAG, "Kenshi download attempt failed", t);
            lastError = t;
            progress("attempt " + downloadAttempts + " failed: " + describe(t));
            if (downloadAttempts >= MAX_DOWNLOAD_ATTEMPTS) {
                done("download FAILED after " + downloadAttempts + " attempts: " + describe(t));
                running = false;
                try { steamUser.logOff(); } catch (Throwable ignored) {}
            }
        } finally {
            downloadInProgress = false;
        }
    }

    /**
     * The downloaded files become a new instance: the name asked before the download, or the first free default
     * ("Kenshi", "Kenshi2", ...) when none was given or an instance took that name meanwhile.
     */
    private void installKenshi(File work, int depot, long gid) {
        if (!new File(work, "data/gamedata.base").isFile()) {
            finish("Download failed: no Kenshi game files in it.");
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        new File(work, SteamDepotFetcher.doneListName(depot, gid)).delete();
        String name = instanceName != null && !AppStorage.requireSingleton().getInstanceDir(instanceName).exists()
                ? instanceName : AppStorage.freeDefaultInstanceName();
        File dir = AppStorage.requireSingleton().getInstanceDir(name);
        dir.getParentFile().mkdirs();
        if (!work.renameTo(dir)) {
            finish("Downloaded, but the files could not become instance " + name + " (" + work + ").");
            return;
        }
        com.kenshidroid.game.GameInstanceManager.requireSingleton().reload();
        String installed = "Kenshi is installed as instance \"" + name + "\".";
        if (backupZip) {
            File zip = InstanceBackup.target("steam_" + Long.toUnsignedString(gid));
            try {
                progress(installed + " Packing a copy into " + zip.getAbsolutePath() + " ...");
                InstanceBackup.pack(RimDroidApplication.APP, dir, zip, new InstanceBackup.Progress() {
                    @Override public void message(String m) { progress(m); }
                    @Override public void percent(int pct) { if (listener != null) listener.onPercent(pct); }
                    @Override public boolean cancelled() { return cancelled; }
                });
                installed += " A copy is in " + zip.getAbsolutePath() + ".";
            } catch (Throwable t) {
                Log.w(TAG, "backup zip failed", t);
                installed += " The zip copy was not made: " + t.getMessage();
            }
        }
        finish(installed);
    }

    /** Terminal step of the download: report, sign off. */
    private void finish(String message) {
        downloadInProgress = false;
        downloadCompleted = true;
        done(message);
        running = false;
        try { steamUser.logOff(); } catch (Throwable ignored) {}
    }

    /** Exception class + message + first useful cause/frame — getMessage() alone is often null. */
    private static String describe(Throwable t) {
        if (t == null) return "null";
        StringBuilder sb = new StringBuilder(t.getClass().getSimpleName());
        if (t.getMessage() != null) sb.append(": ").append(t.getMessage());
        Throwable c = t.getCause();
        if (c != null && c != t) {
            sb.append("  <- ").append(c.getClass().getSimpleName());
            if (c.getMessage() != null) sb.append(": ").append(c.getMessage());
        }
        StackTraceElement[] st = t.getStackTrace();
        if (st != null && st.length > 0) sb.append("  @ ").append(st[0]);
        return sb.toString();
    }

    /** Approves via Steam Mobile push when possible; otherwise asks the UI for a Steam Guard code. */
    private class PushAuthenticator implements IAuthenticator {
        @Override
        public CompletableFuture<Boolean> acceptDeviceConfirmation() {
            Log.i(TAG, "acceptDeviceConfirmation -> true (Steam Mobile approval push)");
            return CompletableFuture.completedFuture(Boolean.TRUE);
        }
        @Override
        public CompletableFuture<String> getDeviceCode(boolean previousCodeWasIncorrect) {
            return listener != null
                    ? listener.requestSteamGuardCode(previousCodeWasIncorrect, null)
                    : CompletableFuture.completedFuture("");
        }
        @Override
        public CompletableFuture<String> getEmailCode(String email, boolean previousCodeWasIncorrect) {
            return listener != null
                    ? listener.requestSteamGuardCode(previousCodeWasIncorrect, email)
                    : CompletableFuture.completedFuture("");
        }
    }
}
