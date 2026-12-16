// BC -> ETC2/EAC block re-encoding for GPUs without BC (see vulkan_wrapper.c, "BC on GPUs without it").
#ifndef RIMDROID_BCTRANSCODE_H
#define RIMDROID_BCTRANSCODE_H
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// One copy region's blocks in an upload buffer: rows of bw blocks, rowPitch bytes apart; slices of bh
// rows, slicePitch bytes apart. Re-encoded in place: the target format has the same block size.
typedef struct {
    uint8_t* data;
    uint32_t bw, bh, rowPitch, slices, slicePitch;
    int format;   // the VkFormat the engine asked for (a BC one)
} RdBcRegion;

// Re-encodes every region, spread over the CPU's cores when there is enough work. Returns the number of
// blocks done; regions in a format without an encoder here are left as they are.
uint64_t rd_bc_transcode(const RdBcRegion* regions, uint32_t count);

// The disk cache's work so far (see bctranscode.cpp, "Disk cache"): regions found there and their bytes,
// regions written and their bytes, time spent hashing, reading and writing, regions evicted.
typedef struct {
    uint64_t hits, hitBytes, writes, writeBytes, ioNanos, evicted;
    int enabled;
} RdBcCacheStats;
void rd_bc_cache_stats(RdBcCacheStats* out);

#ifdef __cplusplus
}
#endif
#endif
