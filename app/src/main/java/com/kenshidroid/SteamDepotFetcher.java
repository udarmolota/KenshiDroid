package com.kenshidroid;

import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import in.dragonbra.javasteam.enums.EDepotFileFlag;
import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.steam.cdn.Client;
import in.dragonbra.javasteam.steam.cdn.Server;
import in.dragonbra.javasteam.steam.handlers.steamapps.SteamApps;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.DepotKeyCallback;
import in.dragonbra.javasteam.steam.handlers.steamcontent.CDNAuthToken;
import in.dragonbra.javasteam.steam.handlers.steamcontent.SteamContent;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.types.ChunkData;
import in.dragonbra.javasteam.types.DepotManifest;
import in.dragonbra.javasteam.types.FileData;
import kotlinx.coroutines.Deferred;
import kotlinx.coroutines.GlobalScope;

/**
 * Downloads one Steam depot into a folder with little memory: one chunk buffer (about 1 MB) per worker, written at
 * its offset straight away. JavaSteam's DepotDownloader instead opens every file of the depot up front and buffers
 * chunks in parallel, which ran Zomdroid out of its app heap on a 5 GB game; Kenshi is 12 GB. Ported from
 * Zomdroid's SteamGameDownloader (MIT, same author), the download part only: the login stays in SteamDownloadSpike.
 *
 * <p>A free worker first takes a chunk of a file already open, and only with none left opens the next file, so the
 * big files get all the connections and few files are open at once. Resume is per file: a file's path goes into
 * the completion list in the folder only once all its chunks are written; a file already on disk with the
 * manifest's size and SHA-1 is kept without downloading.
 */
final class SteamDepotFetcher {
    private static final String TAG = "KenshiDroid/DepotFetch";
    private static final int WORKERS = 12;
    private static final int CHUNK_TRIES = 30;

    interface Progress {
        void message(String m);

        void percent(int pct);
    }

    private final SteamClient steamClient;
    private final int appId;
    private final int depot;
    private final long gid;
    private final File outDir;
    private final Progress progress;
    private final BooleanSupplier alive;
    private volatile CdnServers cdnServers;

    SteamDepotFetcher(SteamClient steamClient, int appId, int depot, long gid, File outDir,
                      Progress progress, BooleanSupplier alive) {
        this.steamClient = steamClient;
        this.appId = appId;
        this.depot = depot;
        this.gid = gid;
        this.outDir = outDir;
        this.progress = progress;
        this.alive = alive;
    }

    /** The name of the completion list inside the download folder; delete it once the folder is final. */
    static String doneListName(int depot, long gid) {
        return ".kenshidroid_complete_" + depot + "_" + Long.toUnsignedString(gid);
    }

    /** Downloads the whole depot. Throws on failure; returns quietly when cancelled (check alive afterwards). */
    void run() throws Throwable {
        byte[] depotKey = depotKey();
        if (depotKey == null) throw new IOException("No depot key (is the game in this account?)");
        if (!outDir.isDirectory() && !outDir.mkdirs()) throw new IOException("Cannot create " + outDir);

        SteamContent content = steamClient.getHandler(SteamContent.class);
        Client cdn = new Client(steamClient);
        CdnServers pool = CdnServers.fetch(content);
        List<Server> servers = pool.list;
        if (servers.isEmpty()) throw new IOException("Steam gave no download servers");
        cdnServers = pool;

        long requestCode = await(content.getManifestRequestCode(depot, appId, gid, "public", null, GlobalScope.INSTANCE), 30000);
        Map<String, String> tokens = new HashMap<>();
        DepotManifest manifest = null;
        Exception manifestErr = null;
        int firstServer = 0;
        for (int i = 0; i < servers.size() && manifest == null; i++) {
            Server s = servers.get(i);
            try {
                manifest = cdn.downloadManifestFuture(depot, gid, requestCode, s, depotKey, null,
                        token(content, s, tokens)).get(120, TimeUnit.SECONDS);
                firstServer = i;
            } catch (Exception e) {
                manifestErr = e;
                Log.w(TAG, "manifest via " + s.getHost() + " failed: " + e);
            }
        }
        if (manifest == null) throw new IOException("Manifest download failed: " + manifestErr);

        List<FileData> files = manifest.getFiles();
        long totalBytes = 0;
        for (FileData f : files) if (!f.getFlags().contains(EDepotFileFlag.Directory)) totalBytes += f.getTotalSize();
        progress.message("Manifest OK: " + files.size() + " files, " + (totalBytes >> 20) + " MB. Downloading...");

        File doneList = new File(outDir, doneListName(depot, gid));
        Set<String> doneSet = loadDone(doneList);
        if (!doneSet.isEmpty()) progress.message("Resuming: " + doneSet.size() + " files already downloaded.");

        AtomicLong doneBytes = new AtomicLong();
        List<FileData> pending = new ArrayList<>();
        for (FileData f : files) {
            String rel = relative(f.getFileName());
            if (rel == null) continue;
            File out = new File(outDir, rel);
            if (f.getFlags().contains(EDepotFileFlag.Directory)) {
                out.mkdirs();
                continue;
            }
            if (doneSet.contains(rel) && out.isFile() && out.length() == f.getTotalSize()) {
                doneBytes.addAndGet(f.getTotalSize());
                continue;
            }
            pending.add(f);
        }

        final long total = totalBytes;
        final AtomicInteger serverCursor = new AtomicInteger(firstServer);
        final AtomicInteger lastPct = new AtomicInteger(-1);
        final AtomicLong lastEmit = new AtomicLong();
        final AtomicReference<Throwable> firstError = new AtomicReference<>();
        final ConcurrentLinkedQueue<FileData> queue = new ConcurrentLinkedQueue<>(pending);
        final ConcurrentLinkedQueue<ChunkJob> chunks = new ConcurrentLinkedQueue<>();
        final Set<OpenFile> open = ConcurrentHashMap.newKeySet();
        final AtomicInteger opening = new AtomicInteger();
        final CountDownLatch latch = new CountDownLatch(WORKERS);
        final List<Thread> threads = new ArrayList<>();
        final Fetch fetch = new Fetch(cdn, content, servers, depotKey, tokens, serverCursor, doneBytes, total,
                lastPct, lastEmit, doneList, open);

        for (int w = 0; w < WORKERS; w++) {
            Thread t = new Thread(() -> {
                try {
                    while (alive.getAsBoolean() && firstError.get() == null) {
                        ChunkJob job = chunks.poll();
                        if (job != null) {
                            fetch.chunk(job);
                            continue;
                        }
                        // Counted before the poll: a file being opened still brings chunks.
                        opening.incrementAndGet();
                        FileData f = queue.poll();
                        if (f != null) {
                            try {
                                openFile(f, chunks, open, doneList, doneBytes, total, lastPct, lastEmit);
                            } finally {
                                opening.decrementAndGet();
                            }
                            continue;
                        }
                        if (opening.decrementAndGet() == 0 && chunks.isEmpty()) return;
                        Thread.sleep(20);
                    }
                } catch (InterruptedException cancelled) {
                    // alive says so.
                } catch (Throwable e) {
                    firstError.compareAndSet(null, e);
                } finally {
                    latch.countDown();
                }
            }, "kd-depot-" + w);
            t.setDaemon(true);
            threads.add(t);
            t.start();
        }

        try {
            latch.await();
        } catch (InterruptedException cancelled) {
            for (Thread t : threads) t.interrupt();
            // The folder is not given up while workers still write into it.
            while (true) {
                try {
                    latch.await();
                    break;
                } catch (InterruptedException ignored) {
                    // cancellation is already recorded
                }
            }
        }
        for (OpenFile o : open) o.close();
        Throwable err = firstError.get();
        if (err != null) throw err;
    }

    private byte[] depotKey() {
        try {
            DepotKeyCallback dk = steamClient.getHandler(SteamApps.class).getDepotDecryptionKey(depot, appId)
                    .toFuture().get(30, TimeUnit.SECONDS);
            if (dk.getResult() == EResult.OK && dk.getDepotKey() != null && dk.getDepotKey().length == 32)
                return dk.getDepotKey();
            Log.w(TAG, "depot key result=" + dk.getResult());
        } catch (Throwable t) {
            Log.e(TAG, "depot key failed", t);
        }
        return null;
    }

    /** A file being written: open until its last chunk is in. */
    private static final class OpenFile {
        final String rel;
        final RandomAccessFile raf;
        final AtomicInteger chunksLeft;

        OpenFile(String rel, RandomAccessFile raf, int chunks) {
            this.rel = rel;
            this.raf = raf;
            this.chunksLeft = new AtomicInteger(chunks);
        }

        void close() {
            try { raf.close(); } catch (Exception ignored) { }
        }
    }

    private static final class ChunkJob {
        final OpenFile file;
        final ChunkData chunk;

        ChunkJob(OpenFile file, ChunkData chunk) {
            this.file = file;
            this.chunk = chunk;
        }
    }

    /** Keeps the file if the phone already has this version of it, otherwise queues its chunks. */
    private void openFile(FileData f, ConcurrentLinkedQueue<ChunkJob> chunks, Set<OpenFile> open, File doneList,
                          AtomicLong doneBytes, long total, AtomicInteger lastPct, AtomicLong lastEmit) throws IOException {
        String rel = relative(f.getFileName());
        if (rel == null) return;
        File out = new File(outDir, rel);
        File parent = out.getParentFile();
        if (parent != null) parent.mkdirs();
        if (sameFile(out, f)) {
            appendDone(doneList, rel);
            emit(doneBytes.addAndGet(f.getTotalSize()), total, lastPct, lastEmit);
            return;
        }
        RandomAccessFile raf = new RandomAccessFile(out, "rw");
        raf.setLength(f.getTotalSize());
        List<ChunkData> list = f.getChunks();
        if (list.isEmpty()) {
            try { raf.close(); } catch (Exception ignored) { }
            appendDone(doneList, rel);
            return;
        }
        OpenFile o = new OpenFile(rel, raf, list.size());
        open.add(o);
        for (ChunkData c : list) chunks.add(new ChunkJob(o, c));
    }

    /** What every worker shares for fetching chunks. */
    private final class Fetch {
        final Client cdn;
        final SteamContent content;
        final List<Server> servers;
        final byte[] depotKey;
        final Map<String, String> tokens;
        final AtomicInteger serverCursor;
        final AtomicLong doneBytes;
        final long total;
        final AtomicInteger lastPct;
        final AtomicLong lastEmit;
        final File doneList;
        final Set<OpenFile> open;

        Fetch(Client cdn, SteamContent content, List<Server> servers, byte[] depotKey, Map<String, String> tokens,
              AtomicInteger serverCursor, AtomicLong doneBytes, long total, AtomicInteger lastPct, AtomicLong lastEmit,
              File doneList, Set<OpenFile> open) {
            this.cdn = cdn;
            this.content = content;
            this.servers = servers;
            this.depotKey = depotKey;
            this.tokens = tokens;
            this.serverCursor = serverCursor;
            this.doneBytes = doneBytes;
            this.total = total;
            this.lastPct = lastPct;
            this.lastEmit = lastEmit;
            this.doneList = doneList;
            this.open = open;
        }

        /** One chunk, written at its offset; Steam's busy edge servers are retried with backoff, round-robin. */
        void chunk(ChunkJob job) throws Exception {
            ChunkData chunk = job.chunk;
            byte[] dest = new byte[Math.max(chunk.getCompressedLength(), chunk.getUncompressedLength())];
            int written = -1;
            Exception err = null;
            for (int t = 0; t < CHUNK_TRIES && written < 0; t++) {
                if (!alive.getAsBoolean()) return;
                Server s = servers.get(Math.floorMod(serverCursor.getAndIncrement(), servers.size()));
                try {
                    written = cdn.downloadDepotChunkFuture(depot, chunk, s, dest, depotKey, null,
                            token(content, s, tokens)).get(120, TimeUnit.SECONDS);
                } catch (Exception e) {
                    err = e;
                    Log.w(TAG, "chunk via " + s.getHost() + " failed (try " + (t + 1) + "): " + e);
                    long now = System.currentTimeMillis();
                    long prev = lastEmit.get();
                    if (now - prev > 1500 && lastEmit.compareAndSet(prev, now))
                        progress.message("Steam servers busy, retrying... (" + (doneBytes.get() >> 20) + " / " + (total >> 20) + " MB)");
                    CdnServers pool = cdnServers;
                    if (t == 9 && pool != null && pool.widen())
                        progress.message("Steam servers near you are busy, trying other regions...");
                    Thread.sleep(Math.min(10000L, 500L * (1L << Math.min(t, 4))));
                }
            }
            if (written < 0) throw err != null ? err : new IOException("chunk download failed");
            java.nio.ByteBuffer buf = java.nio.ByteBuffer.wrap(dest, 0, written);
            long pos = chunk.getOffset();
            while (buf.hasRemaining()) pos += job.file.raf.getChannel().write(buf, pos);
            emit(doneBytes.addAndGet(written), total, lastPct, lastEmit);
            if (job.file.chunksLeft.decrementAndGet() == 0) {
                job.file.close();
                open.remove(job.file);
                if (alive.getAsBoolean()) appendDone(doneList, job.file.rel);
            }
        }
    }

    private boolean sameFile(File file, FileData f) {
        byte[] want = f.getFileHash();
        if (want == null || want.length == 0 || f.getTotalSize() == 0 || !file.isFile() || file.length() != f.getTotalSize())
            return false;
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            java.security.MessageDigest sha1 = java.security.MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[256 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) {
                if (!alive.getAsBoolean()) return false;
                sha1.update(buf, 0, n);
            }
            return java.util.Arrays.equals(sha1.digest(), want);
        } catch (Exception e) {
            return false;
        }
    }

    private void emit(long done, long total, AtomicInteger lastPct, AtomicLong lastEmit) {
        long now = System.currentTimeMillis();
        int pct = total > 0 ? (int) (done * 100 / total) : 0;
        long prev = lastEmit.get();
        if (pct != lastPct.get() && now - prev > 500 && lastEmit.compareAndSet(prev, now)) {
            lastPct.set(pct);
            progress.message(pct + "%  (" + (done >> 20) + " / " + (total >> 20) + " MB)");
            progress.percent(pct);
        }
    }

    private String token(SteamContent content, Server s, Map<String, String> cache) {
        String host = s.getHost() != null ? s.getHost() : s.getVHost();
        if (host == null) return null;
        // One request per host for all workers; a null token is a real answer, so no ConcurrentHashMap.
        synchronized (cache) {
            if (cache.containsKey(host)) return cache.get(host);
            String token = null;
            try {
                CDNAuthToken tok = await(content.getCDNAuthToken(appId, depot, host, GlobalScope.INSTANCE), 15000);
                if (tok != null && tok.getResult() == EResult.OK) token = tok.getToken();
            } catch (Throwable ignored) {
            }
            cache.put(host, token);
            return token;
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T await(Deferred<T> d, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!d.isCompleted()) {
            if (System.currentTimeMillis() > deadline) throw new TimeoutException("deferred timed out");
            Thread.sleep(40);
        }
        return (T) d.getCompleted();
    }

    private static Set<String> loadDone(File f) {
        Set<String> s = new HashSet<>();
        if (!f.isFile()) return s;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            for (String line; (line = r.readLine()) != null; ) {
                line = line.trim();
                if (!line.isEmpty()) s.add(line);
            }
        } catch (Exception ignored) {
        }
        return s;
    }

    private static synchronized void appendDone(File f, String rel) {
        try (FileWriter w = new FileWriter(f, true)) {
            w.write(rel);
            w.write('\n');
        } catch (Exception ignored) {
        }
    }

    /** The manifest's Windows path as a safe relative path, or null. */
    private static String relative(String name) {
        if (name == null) return null;
        String rel = name.replace('\\', '/');
        while (rel.startsWith("/")) rel = rel.substring(1);
        if (rel.isEmpty() || rel.contains("../")) return null;
        return rel;
    }
}
