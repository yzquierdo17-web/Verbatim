#pragma once
#include <stddef.h>
#include <stdint.h>

typedef struct {
    int rate;            // output sample rate
    int channels;        // output channels (1 or 2)
    int source_channels;
    int source_rate;
    int lossless;        // 1 if the source codec is lossless
    int64_t frames;      // frames written
    char codec[96];      // e.g. "Windows Media Audio 2"
} VbInfo;

typedef void (*vb_progress_fn)(void *ctx, float fraction);

// Returns 0 on success, or a negative FFmpeg error with a readable message in err.
int vb_decode(const char *in_path, const char *out_path, int max_lossy_rate, int max_lossless_rate,
              VbInfo *info, char *err, size_t errlen, vb_progress_fn progress, void *pctx);

const char *vb_ffmpeg_version(void);
