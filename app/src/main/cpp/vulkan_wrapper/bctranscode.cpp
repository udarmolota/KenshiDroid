// BC blocks decoded with bcdec and encoded again with etcpak, one 4x4 block at a time, in place: BC7,
// BC3 and BC2 become ETC2 RGBA8 (16 bytes), BC1 ETC2 RGB8 (8), BC1 with alpha ETC2 RGB8A1 (8), BC4 EAC R11 (8),
// BC5 EAC RG11 (16).
// etcpak takes pixels as BGRA words (its own PNG loader reads them so), and its EAC encoders take the
// channels from the red and green bytes of those words.
#include "bctranscode.h"

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include <dirent.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

#include <vulkan/vulkan.h>

#define BCDEC_IMPLEMENTATION
#define BCDEC_STATIC
#include "../texcache/etcpak/bcdec.h"
#include "../texcache/etcpak/ProcessRGB.hpp"

namespace {

enum Kind { NONE, RGB8, RGB8A1, RGBA8, R11, RG11 };

Kind kindOf(int format, int* bc) {
    switch (format) {
        case VK_FORMAT_BC1_RGB_UNORM_BLOCK: case VK_FORMAT_BC1_RGB_SRGB_BLOCK: *bc = 1; return RGB8;
        case VK_FORMAT_BC1_RGBA_UNORM_BLOCK: case VK_FORMAT_BC1_RGBA_SRGB_BLOCK: *bc = 1; return RGB8A1;
        case VK_FORMAT_BC2_UNORM_BLOCK: case VK_FORMAT_BC2_SRGB_BLOCK: *bc = 2; return RGBA8;
        case VK_FORMAT_BC3_UNORM_BLOCK: case VK_FORMAT_BC3_SRGB_BLOCK: *bc = 3; return RGBA8;
        case VK_FORMAT_BC7_UNORM_BLOCK: case VK_FORMAT_BC7_SRGB_BLOCK: *bc = 7; return RGBA8;
        case VK_FORMAT_BC4_UNORM_BLOCK: *bc = 4; return R11;
        case VK_FORMAT_BC5_UNORM_BLOCK: *bc = 5; return RG11;
        default: return NONE;
    }
}

// ---- ETC2 RGB8A1 (punch-through alpha) ----------------------------------------------------------------------
// etcpak has no encoder for it, and BC1 with alpha cut out as ETC2 RGB8 turned every cut-out texel black (grass,
// bushes and twigs as black blots on Mali, 2026-12-16). The block is ETC1's differential mode with its "diff" bit
// read as "opaque": 1 decodes as ETC2 RGB8 does, so etcpak's block is kept when it chose a mode other than the
// individual one (which RGB8A1 lacks); 0 makes pixel index 2 transparent black and index 0's modifier zero. Such
// blocks, and opaque ones etcpak put in the individual mode, get a differential block made here: the subblocks'
// average colours (of opaque texels) as bases, the best of the 8 modifier tables, both flips tried.

const int kEtcModifiers[8][2] = { {2, 8}, {5, 17}, {9, 29}, {13, 42}, {18, 60}, {24, 80}, {33, 106}, {47, 183} };

inline int clamp255(int v) { return v < 0 ? 0 : v > 255 ? 255 : v; }
inline int expand5(int c) { return (c << 3) | (c >> 2); }

// rgba: 16 texels row by row (x + 4y), 4 bytes each. Writes the 8-byte block (big-endian bit order).
void encodeEtc2A1(const uint8_t* rgba, bool opaque, uint8_t* out) {
    uint64_t bestBits = 0;
    long bestErr = -1;
    for (int flip = 0; flip < 2; flip++) {
        int base5[2][3];
        for (int sb = 0; sb < 2; sb++) {
            int sum[3] = {0, 0, 0}, n = 0;
            for (int i = 0; i < 16; i++) {
                int x = i & 3, y = i >> 2;
                if ((flip ? y >> 1 : x >> 1) != sb || rgba[4 * i + 3] < 128) continue;
                for (int c = 0; c < 3; c++) sum[c] += rgba[4 * i + c];
                n++;
            }
            for (int c = 0; c < 3; c++) base5[sb][c] = n ? (sum[c] / n * 31 + 127) / 255 : -1;
        }
        for (int c = 0; c < 3; c++) {   // a subblock with no opaque texel takes the other's colour
            if (base5[0][c] < 0) base5[0][c] = base5[1][c] < 0 ? 0 : base5[1][c];
            if (base5[1][c] < 0) base5[1][c] = base5[0][c];
            int lo = base5[0][c] - 4 < 0 ? 0 : base5[0][c] - 4, hi = base5[0][c] + 3 > 31 ? 31 : base5[0][c] + 3;
            base5[1][c] = base5[1][c] < lo ? lo : base5[1][c] > hi ? hi : base5[1][c];
        }
        long err = 0;
        int tables[2];
        uint32_t msb = 0, lsb = 0;
        for (int sb = 0; sb < 2; sb++) {
            int base[3] = { expand5(base5[sb][0]), expand5(base5[sb][1]), expand5(base5[sb][2]) };
            long tErrBest = -1;
            uint32_t tMsb = 0, tLsb = 0;
            int tBest = 0;
            for (int t = 0; t < 8; t++) {
                int mod[4] = { kEtcModifiers[t][0], kEtcModifiers[t][1], -kEtcModifiers[t][0], -kEtcModifiers[t][1] };
                if (!opaque) mod[0] = 0;
                long tErr = 0;
                uint32_t m = 0, l = 0;
                for (int i = 0; i < 16; i++) {
                    int x = i & 3, y = i >> 2;
                    if ((flip ? y >> 1 : x >> 1) != sb) continue;
                    int bit = x * 4 + y, idx = 0;
                    if (!opaque && rgba[4 * i + 3] < 128) {
                        idx = 2;
                    } else {
                        long best = -1;
                        for (int k = 0; k < 4; k++) {
                            if (!opaque && k == 2) continue;
                            long e = 0;
                            for (int c = 0; c < 3; c++) {
                                int d = clamp255(base[c] + mod[k]) - rgba[4 * i + c];
                                e += d * d;
                            }
                            if (best < 0 || e < best) { best = e; idx = k; }
                        }
                        tErr += best;
                    }
                    m |= (uint32_t)(idx >> 1) << bit;
                    l |= (uint32_t)(idx & 1) << bit;
                }
                if (tErrBest < 0 || tErr < tErrBest) { tErrBest = tErr; tBest = t; tMsb = m; tLsb = l; }
            }
            err += tErrBest;
            tables[sb] = tBest;
            msb |= tMsb;
            lsb |= tLsb;
        }
        if (bestErr >= 0 && err >= bestErr) continue;
        bestErr = err;
        uint64_t b = 0;
        for (int c = 0; c < 3; c++) {
            int d = base5[1][c] - base5[0][c];
            b |= (uint64_t)base5[0][c] << (59 - 8 * c);
            b |= (uint64_t)(d & 7) << (56 - 8 * c);
        }
        b |= (uint64_t)tables[0] << 37 | (uint64_t)tables[1] << 34;
        b |= (uint64_t)(opaque ? 1 : 0) << 33 | (uint64_t)flip << 32;
        b |= (uint64_t)(msb & 0xFFFF) << 16 | (lsb & 0xFFFF);
        bestBits = b;
    }
    for (int i = 0; i < 8; i++) out[i] = (uint8_t)(bestBits >> (56 - 8 * i));
}

void block(Kind kind, int bc, uint8_t* blk) {
    uint32_t px[16];
    if (kind == R11) {
        uint8_t r[16];
        bcdec_bc4(blk, r, 4);
        for (int i = 0; i < 16; i++) px[i] = (uint32_t)r[i] << 16;
        CompressEacR(px, (uint64_t*)blk, 1, 4);
        return;
    }
    if (kind == RG11) {
        uint8_t rg[32];
        bcdec_bc5(blk, rg, 8);
        for (int i = 0; i < 16; i++) px[i] = (uint32_t)rg[2 * i] << 16 | (uint32_t)rg[2 * i + 1] << 8;
        CompressEacRg(px, (uint64_t*)blk, 1, 4);
        return;
    }
    uint8_t rgba[64];
    switch (bc) {
        case 1: bcdec_bc1(blk, rgba, 16); break;
        case 2: bcdec_bc2(blk, rgba, 16); break;
        case 3: bcdec_bc3(blk, rgba, 16); break;
        default: bcdec_bc7(blk, rgba, 16); break;
    }
    for (int i = 0; i < 16; i++) {
        const uint8_t* p = rgba + 4 * i;
        px[i] = (uint32_t)p[2] | (uint32_t)p[1] << 8 | (uint32_t)p[0] << 16 | (uint32_t)p[3] << 24;
    }
    if (kind == RGB8A1) {
        bool opaque = true;
        for (int i = 0; i < 16; i++) if (rgba[4 * i + 3] < 128) opaque = false;
        if (opaque) {
            uint8_t etc[8];
            CompressEtc2Rgb(px, (uint64_t*)etc, 1, 4, true);
            if (etc[3] & 2) { std::copy(etc, etc + 8, blk); return; }   // not the individual mode: valid as RGB8A1
        }
        encodeEtc2A1(rgba, opaque, blk);
        return;
    }
    if (kind == RGBA8) CompressEtc2Rgba(px, (uint64_t*)blk, 1, 4, true);
    else CompressEtc2Rgb(px, (uint64_t*)blk, 1, 4, true);
}

// A row of blocks: the unit of work the threads share.
struct Row { uint8_t* data; uint32_t blocks, blockBytes; Kind kind; int bc; };

void rows(const RdBcRegion* regions, uint32_t count, std::vector<Row>& out) {
    for (uint32_t i = 0; i < count; i++) {
        const RdBcRegion& r = regions[i];
        int bc = 0;
        Kind kind = kindOf(r.format, &bc);
        if (kind == NONE) continue;
        uint32_t bytes = (kind == RGB8 || kind == RGB8A1 || kind == R11) ? 8 : 16;
        for (uint32_t s = 0; s < r.slices; s++)
            for (uint32_t y = 0; y < r.bh; y++)
                out.push_back({ r.data + (size_t)s * r.slicePitch + (size_t)y * r.rowPitch, r.bw, bytes, kind, bc });
    }
}

}  // namespace

// ---- Disk cache (2026-12-16) -------------------------------------------------------------------------------
// Re-encoding is paid again on every launch, in the middle of play (2 GB in 22 s on a Snapdragon 8 Elite
// forced into it, slower on a Mali phone). Zomdroid's ETC2 cache (ng-gl4es zomdroid_etc2.c) showed the way,
// and this follows it: a region is looked up by a 64-bit hash of its BC blocks (with the format, the size
// and the encoder's version in the seed), one file per region, written atomically (a temporary file, then a
// rename), checked on reading; anything wrong is a silent miss and a fresh encode. Its field lessons:
//  - small regions skip the disk: a file per 32x32 mip costs more in I/O than its encode (Zomdroid's
//    sessions spent 8.5 s of I/O against 0.26 s of encoding before it did so);
//  - the hash runs in eight lanes, at memory speed;
//  - the cap must clear the working set, or the cache evicts what it is about to read: 3 GB here, as
//    Kenshi's world at High textures re-encoded 2 GB in one session. The oldest files go first; a hit
//    makes a file young again at most once a day (a metadata write per hit would cost more).
// On when KENSHIDROID_BC_CACHE_DIR names a folder (ClrActivity sets it); KENSHIDROID_BC_CACHE_MB caps it.

namespace {

// Bumped whenever an encoder here changes its output: every key changes, old files are never read again
// and age out under the cap.
const uint64_t kEncoderVersion = 1;
const uint32_t kMagic = 0x4b444232u;   // "KDB2"
const uint64_t kMinBlocks = 256;       // a 64x64 texel region or smaller is encoded, not cached

std::mutex g_cacheMu;
std::string g_cacheDir;
int g_cacheState = -1;                 // -1 not set up yet, 0 off, 1 on
long long g_cacheTotal = -1;           // bytes in the folder, -1 = not measured yet
RdBcCacheStats g_stats;

long long cacheCap() {
    const char* e = getenv("KENSHIDROID_BC_CACHE_MB");
    long long mb = e ? atoll(e) : 3072;
    return std::max(256LL, mb) << 20;
}

bool cacheOn() {
    std::lock_guard<std::mutex> lock(g_cacheMu);
    if (g_cacheState < 0) {
        const char* e = getenv("KENSHIDROID_BC_CACHE_DIR");
        g_cacheState = 0;
        if (e && e[0] && (mkdir(e, 0700) == 0 || errno == EEXIST)) {
            g_cacheDir = e;
            g_cacheState = 1;
        }
        g_stats.enabled = g_cacheState;
    }
    return g_cacheState == 1;
}

uint64_t nowNs() {
    timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (uint64_t)t.tv_sec * 1000000000ULL + (uint64_t)t.tv_nsec;
}

// Zomdroid's eight-lane xor-multiply-shift, over a row at a time.
uint64_t hashBytes(const uint8_t* p, size_t n, uint64_t seed) {
    enum { L = 8 };
    uint64_t lane[L];
    for (int l = 0; l < L; l++) lane[l] = (seed ^ 0x9e3779b97f4a7c15ULL) + (uint64_t)l * 0x9e3779b97f4a7c15ULL;
    size_t i = 0;
    for (; i + 8 * L <= n; i += 8 * L)
        for (int l = 0; l < L; l++) {
            uint64_t k;
            memcpy(&k, p + i + 8 * l, 8);
            lane[l] ^= k;
            lane[l] *= 0xff51afd7ed558ccdULL;
            lane[l] ^= lane[l] >> 29;
        }
    uint64_t h = 0;
    for (int l = 0; l < L; l++) {
        h ^= lane[l];
        h *= 0xff51afd7ed558ccdULL;
        h ^= h >> 29;
    }
    for (; i < n; i++) {
        h ^= p[i];
        h *= 0x100000001b3ULL;
    }
    return h ^ (h >> 32);
}

uint32_t blockBytesOf(Kind kind) { return (kind == RGB8 || kind == RGB8A1 || kind == R11) ? 8 : 16; }

uint64_t regionKey(const RdBcRegion& r, uint32_t bytes) {
    uint64_t h = kEncoderVersion * 0x9e3779b97f4a7c15ULL ^ (uint64_t)r.format << 40 ^ (uint64_t)r.bw << 20 ^
                 (uint64_t)r.bh ^ (uint64_t)r.slices << 56;
    size_t rowBytes = (size_t)r.bw * bytes;
    for (uint32_t s = 0; s < r.slices; s++)
        for (uint32_t y = 0; y < r.bh; y++) {
            h ^= hashBytes(r.data + (size_t)s * r.slicePitch + (size_t)y * r.rowPitch, rowBytes, h);
            h *= 0xff51afd7ed558ccdULL;
            h ^= h >> 31;
        }
    return h;
}

struct Header { uint32_t magic, format, bw, bh, slices, bytes; };

std::string pathOf(uint64_t key) {
    char name[32];
    snprintf(name, sizeof name, "/%016llx.kd2", (unsigned long long)key);
    return g_cacheDir + name;
}

// The cached blocks of a region into its place in the upload buffer. False = a miss.
bool cacheRead(const RdBcRegion& r, uint32_t bytes, uint64_t key, std::vector<uint8_t>& buf) {
    std::string path = pathOf(key);
    FILE* f = fopen(path.c_str(), "rb");
    if (!f) return false;
    Header h;
    size_t rowBytes = (size_t)r.bw * bytes, size = rowBytes * r.bh * r.slices;
    bool ok = fread(&h, sizeof h, 1, f) == 1 && h.magic == kMagic && h.format == (uint32_t)r.format && h.bw == r.bw &&
              h.bh == r.bh && h.slices == r.slices && h.bytes == bytes;
    if (ok) {
        buf.resize(size);
        ok = fread(buf.data(), 1, size, f) == size;
    }
    struct stat st;
    bool stale = ok && fstat(fileno(f), &st) == 0 && time(nullptr) - st.st_mtime > 86400;
    fclose(f);
    if (!ok) return false;
    if (stale) utimensat(AT_FDCWD, path.c_str(), nullptr, 0);
    const uint8_t* src = buf.data();
    for (uint32_t s = 0; s < r.slices; s++)
        for (uint32_t y = 0; y < r.bh; y++, src += rowBytes)
            memcpy(r.data + (size_t)s * r.slicePitch + (size_t)y * r.rowPitch, src, rowBytes);
    return true;
}

struct Entry { long long mtime, size; std::string name; };

// Under g_cacheMu: measures the folder and, over the cap, deletes the oldest files down to 15/16 of it.
void scanEvict() {
    DIR* d = opendir(g_cacheDir.c_str());
    if (!d) return;
    std::vector<Entry> v;
    long long total = 0;
    while (dirent* de = readdir(d)) {
        std::string name = de->d_name;
        if (name.size() < 5 || name.compare(name.size() - 4, 4, ".kd2") != 0) continue;
        struct stat st;
        if (stat((g_cacheDir + "/" + name).c_str(), &st) != 0) continue;
        v.push_back({ (long long)st.st_mtime, (long long)st.st_size, name });
        total += st.st_size;
    }
    closedir(d);
    long long cap = cacheCap();
    if (total > cap) {
        std::sort(v.begin(), v.end(), [](const Entry& a, const Entry& b) { return a.mtime < b.mtime; });
        long long floor = cap / 16 * 15;
        for (const Entry& e : v) {
            if (total <= floor) break;
            if (remove((g_cacheDir + "/" + e.name).c_str()) == 0) {
                total -= e.size;
                g_stats.evicted++;
            }
        }
    }
    g_cacheTotal = total;
}

// A freshly encoded region to its file.
void cacheWrite(const RdBcRegion& r, uint32_t bytes, uint64_t key) {
    size_t rowBytes = (size_t)r.bw * bytes, size = rowBytes * r.bh * r.slices;
    std::string path = pathOf(key);
    char suffix[48];
    snprintf(suffix, sizeof suffix, ".%d.%llx.tmp", (int)gettid(), (unsigned long long)nowNs());
    std::string tmp = path + suffix;
    FILE* o = fopen(tmp.c_str(), "wb");
    if (!o) return;
    Header h = { kMagic, (uint32_t)r.format, r.bw, r.bh, r.slices, bytes };
    bool ok = fwrite(&h, sizeof h, 1, o) == 1;
    for (uint32_t s = 0; ok && s < r.slices; s++)
        for (uint32_t y = 0; ok && y < r.bh; y++)
            ok = fwrite(r.data + (size_t)s * r.slicePitch + (size_t)y * r.rowPitch, 1, rowBytes, o) == rowBytes;
    ok = fclose(o) == 0 && ok;
    if (!ok || rename(tmp.c_str(), path.c_str()) != 0) {
        remove(tmp.c_str());
        return;
    }
    std::lock_guard<std::mutex> lock(g_cacheMu);
    g_stats.writes++;
    g_stats.writeBytes += size;
    if (g_cacheTotal < 0) scanEvict();
    else if ((g_cacheTotal += (long long)(sizeof h + size)) > cacheCap()) scanEvict();
}

uint64_t transcodeNow(const RdBcRegion* regions, uint32_t count) {
    std::vector<Row> work;
    rows(regions, count, work);
    uint64_t total = 0;
    for (const Row& w : work) total += w.blocks;
    if (total == 0) return 0;
    auto run = [&work](std::atomic<size_t>* next) {
        for (size_t i; (i = next->fetch_add(1)) < work.size();) {
            const Row& w = work[i];
            for (uint32_t b = 0; b < w.blocks; b++) block(w.kind, w.bc, w.data + (size_t)b * w.blockBytes);
        }
    };
    std::atomic<size_t> next{0};
    // Small uploads (a few icons) on the calling thread; a texture's worth spread over the cores.
    unsigned threads = total < 4096 ? 1 : std::max(1u, std::min(8u, std::thread::hardware_concurrency()));
    std::vector<std::thread> pool;
    for (unsigned t = 1; t < threads; t++) pool.emplace_back(run, &next);
    run(&next);
    for (std::thread& t : pool) t.join();
    return total;
}

}  // namespace

extern "C" uint64_t rd_bc_transcode(const RdBcRegion* regions, uint32_t count) {
    if (!cacheOn()) return transcodeNow(regions, count);
    uint64_t t0 = nowNs(), total = 0, hitBytes = 0, hits = 0;
    std::vector<RdBcRegion> misses;
    std::vector<uint64_t> keys;
    std::vector<uint8_t> buf;
    for (uint32_t i = 0; i < count; i++) {
        const RdBcRegion& r = regions[i];
        int bc = 0;
        Kind kind = kindOf(r.format, &bc);
        if (kind == NONE) continue;
        uint32_t bytes = blockBytesOf(kind);
        uint64_t blocks = (uint64_t)r.bw * r.bh * r.slices;
        if (blocks <= kMinBlocks) { misses.push_back(r); keys.push_back(0); continue; }
        uint64_t key = regionKey(r, bytes);
        if (cacheRead(r, bytes, key, buf)) {
            hits++;
            hitBytes += blocks * bytes;
            total += blocks;
        } else {
            misses.push_back(r);
            keys.push_back(key);
        }
    }
    uint64_t t1 = nowNs();
    total += transcodeNow(misses.data(), (uint32_t)misses.size());
    uint64_t t2 = nowNs();
    for (size_t i = 0; i < misses.size(); i++) {
        if (!keys[i]) continue;
        int bc = 0;
        cacheWrite(misses[i], blockBytesOf(kindOf(misses[i].format, &bc)), keys[i]);
    }
    uint64_t t3 = nowNs();
    std::lock_guard<std::mutex> lock(g_cacheMu);
    g_stats.hits += hits;
    g_stats.hitBytes += hitBytes;
    g_stats.ioNanos += (t1 - t0) + (t3 - t2);
    return total;
}

extern "C" void rd_bc_cache_stats(RdBcCacheStats* out) {
    std::lock_guard<std::mutex> lock(g_cacheMu);
    *out = g_stats;
}
