// BC blocks decoded with bcdec and encoded again with etcpak, one 4x4 block at a time, in place: BC7,
// BC3 and BC2 become ETC2 RGBA8 (16 bytes), BC1 ETC2 RGB8 (8), BC1 with alpha ETC2 RGB8A1 (8), BC4 EAC R11 (8),
// BC5 EAC RG11 (16).
// etcpak takes pixels as BGRA words (its own PNG loader reads them so), and its EAC encoders take the
// channels from the red and green bytes of those words.
#include "bctranscode.h"

#include <algorithm>
#include <atomic>
#include <thread>
#include <vector>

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

extern "C" uint64_t rd_bc_transcode(const RdBcRegion* regions, uint32_t count) {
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
