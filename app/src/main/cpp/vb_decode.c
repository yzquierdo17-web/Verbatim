// Decodes the best audio stream of any file FFmpeg can open into 16-bit interleaved PCM
// (mono or stereo, resampled only when the source rate is above the given caps).
#include "vb_decode.h"

#include <stdio.h>
#include <string.h>
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/error.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>

static void set_err(char *err, size_t len, const char *what, int code) {
    char buf[AV_ERROR_MAX_STRING_SIZE] = {0};
    if (code) av_strerror(code, buf, sizeof buf);
    snprintf(err, len, "%s%s%s", what, code ? ": " : "", buf);
}

typedef struct {
    SwrContext *swr;
    int in_rate, in_fmt;
    AVChannelLayout in_layout;
    int out_rate, out_ch;
    uint8_t *buf;
    int buf_samples;
    FILE *fo;
    int64_t frames;
} Out;

static int out_setup(Out *o, const AVFrame *f, char *err, size_t errlen) {
    AVChannelLayout in = {0};
    if (f->ch_layout.order == AV_CHANNEL_ORDER_UNSPEC || f->ch_layout.nb_channels <= 0)
        av_channel_layout_default(&in, f->ch_layout.nb_channels > 0 ? f->ch_layout.nb_channels : 1);
    else
        av_channel_layout_copy(&in, &f->ch_layout);
    AVChannelLayout outl = {0};
    av_channel_layout_default(&outl, o->out_ch);
    swr_free(&o->swr);
    int ret = swr_alloc_set_opts2(&o->swr, &outl, AV_SAMPLE_FMT_S16, o->out_rate, &in, f->format, f->sample_rate, 0, NULL);
    if (ret >= 0) ret = swr_init(o->swr);
    av_channel_layout_uninit(&outl);
    if (ret < 0) { av_channel_layout_uninit(&in); set_err(err, errlen, "Can't convert this audio", ret); return ret; }
    av_channel_layout_uninit(&o->in_layout);
    o->in_layout = in;
    o->in_rate = f->sample_rate;
    o->in_fmt = f->format;
    return 0;
}

static int out_write(Out *o, const uint8_t **data, int samples) {
    int need = swr_get_out_samples(o->swr, samples) + 32;
    if (need > o->buf_samples) {
        av_freep(&o->buf);
        if (av_samples_alloc(&o->buf, NULL, o->out_ch, need, AV_SAMPLE_FMT_S16, 0) < 0) return AVERROR(ENOMEM);
        o->buf_samples = need;
    }
    int n = swr_convert(o->swr, &o->buf, o->buf_samples, data, samples);
    if (n < 0) return n;
    if (n > 0) {
        if (fwrite(o->buf, 2 * o->out_ch, n, o->fo) != (size_t) n) return AVERROR(EIO);
        o->frames += n;
    }
    return 0;
}

static int drain(AVCodecContext *dec, AVFrame *frm, Out *o, char *err, size_t errlen) {
    for (;;) {
        int ret = avcodec_receive_frame(dec, frm);
        if (ret == AVERROR(EAGAIN) || ret == AVERROR_EOF) return 0;
        if (ret < 0) return 0; // a damaged frame: skip it and keep going
        if (!o->swr || frm->sample_rate != o->in_rate || frm->format != o->in_fmt ||
            av_channel_layout_compare(&frm->ch_layout, &o->in_layout) != 0) {
            if (o->swr) out_write(o, NULL, 0); // flush what the old converter holds
            if ((ret = out_setup(o, frm, err, errlen)) < 0) { av_frame_unref(frm); return ret; }
        }
        ret = out_write(o, (const uint8_t **) frm->extended_data, frm->nb_samples);
        av_frame_unref(frm);
        if (ret < 0) { set_err(err, errlen, "Couldn't write audio", ret); return ret; }
    }
}

int vb_decode(const char *in_path, const char *out_path, int max_lossy_rate, int max_lossless_rate,
              VbInfo *info, char *err, size_t errlen, vb_progress_fn progress, void *pctx) {
    AVFormatContext *fmt = NULL;
    AVCodecContext *dec = NULL;
    AVPacket *pkt = NULL;
    AVFrame *frm = NULL;
    Out o;
    memset(&o, 0, sizeof o);
    int ret;
    memset(info, 0, sizeof *info);
    err[0] = 0;
    av_log_set_level(AV_LOG_QUIET);

    if ((ret = avformat_open_input(&fmt, in_path, NULL, NULL)) < 0) { set_err(err, errlen, "Not a recognised media file", ret); goto end; }
    if ((ret = avformat_find_stream_info(fmt, NULL)) < 0) { set_err(err, errlen, "Couldn't read the file", ret); goto end; }
    const AVCodec *codec = NULL;
    int si = av_find_best_stream(fmt, AVMEDIA_TYPE_AUDIO, -1, -1, &codec, 0);
    if (si < 0) {
        ret = si;
        set_err(err, errlen, si == AVERROR_DECODER_NOT_FOUND ? "This audio codec isn't supported" : "No audio in this file", 0);
        goto end;
    }
    for (unsigned i = 0; i < fmt->nb_streams; i++) if ((int) i != si) fmt->streams[i]->discard = AVDISCARD_ALL;
    AVStream *st = fmt->streams[si];

    dec = avcodec_alloc_context3(codec);
    if (!dec) { ret = AVERROR(ENOMEM); set_err(err, errlen, "Out of memory", 0); goto end; }
    if ((ret = avcodec_parameters_to_context(dec, st->codecpar)) < 0) { set_err(err, errlen, "Couldn't read the audio settings", ret); goto end; }
    dec->pkt_timebase = st->time_base;
    if ((ret = avcodec_open2(dec, codec, NULL)) < 0) { set_err(err, errlen, "Couldn't open the audio decoder", ret); goto end; }
    const AVCodecDescriptor *desc = avcodec_descriptor_get(dec->codec_id);
    // DTS flags both lossy and lossless (core vs. DTS-HD MA): count it as lossy. WavPack also
    // flags both for its rare hybrid mode, but nearly every WavPack file is lossless.
    int lossless = desc && (desc->props & AV_CODEC_PROP_LOSSLESS) &&
        (!(desc->props & AV_CODEC_PROP_LOSSY) || dec->codec_id == AV_CODEC_ID_WAVPACK);
    int src_ch = dec->ch_layout.nb_channels > 0 ? dec->ch_layout.nb_channels : 1;
    int src_rate = dec->sample_rate;
    if (src_rate <= 0) { ret = AVERROR_INVALIDDATA; set_err(err, errlen, "Unknown sample rate", 0); goto end; }
    int cap = lossless ? max_lossless_rate : max_lossy_rate;
    o.out_rate = (cap > 0 && src_rate > cap) ? cap : src_rate;
    o.out_ch = src_ch >= 2 ? 2 : 1;

    o.fo = fopen(out_path, "wb");
    if (!o.fo) { ret = AVERROR(EIO); set_err(err, errlen, "Couldn't create the output file", 0); goto end; }
    pkt = av_packet_alloc();
    frm = av_frame_alloc();
    if (!pkt || !frm) { ret = AVERROR(ENOMEM); set_err(err, errlen, "Out of memory", 0); goto end; }

    int64_t start = st->start_time != AV_NOPTS_VALUE ? st->start_time : 0;
    int64_t dur = st->duration > 0 ? st->duration
        : (fmt->duration > 0 ? av_rescale_q(fmt->duration, AV_TIME_BASE_Q, st->time_base) : 0);
    int last_pct = -1;
    while ((ret = av_read_frame(fmt, pkt)) >= 0) {
        if (pkt->stream_index == si) {
            ret = avcodec_send_packet(dec, pkt);
            if (ret < 0 && ret != AVERROR(EAGAIN) && ret != AVERROR_INVALIDDATA) {
                set_err(err, errlen, "Decoding failed", ret);
                goto end;
            }
            if ((ret = drain(dec, frm, &o, err, errlen)) < 0) goto end;
            if (progress && dur > 0 && pkt->pts != AV_NOPTS_VALUE) {
                int pct = (int) (1000 * (pkt->pts - start) / dur);
                if (pct > last_pct && pct <= 1000) { last_pct = pct; progress(pctx, pct / 1000.0f); }
            }
        }
        av_packet_unref(pkt);
    }
    avcodec_send_packet(dec, NULL);
    if ((ret = drain(dec, frm, &o, err, errlen)) < 0) goto end;
    if (o.swr && (ret = out_write(&o, NULL, 0)) < 0) { set_err(err, errlen, "Couldn't write audio", ret); goto end; }
    if (o.frames <= 0) { ret = AVERROR_INVALIDDATA; set_err(err, errlen, "No audio could be decoded", 0); goto end; }

    ret = 0;
    info->rate = o.out_rate;
    info->channels = o.out_ch;
    info->source_channels = src_ch;
    info->source_rate = src_rate;
    info->lossless = lossless;
    info->frames = o.frames;
    snprintf(info->codec, sizeof info->codec, "%s", desc && desc->long_name ? desc->long_name : codec->name);
    if (progress) progress(pctx, 1.0f);

end:
    if (o.fo && fclose(o.fo) != 0 && ret >= 0) { ret = AVERROR(EIO); set_err(err, errlen, "Couldn't finish the output file", 0); }
    swr_free(&o.swr);
    av_channel_layout_uninit(&o.in_layout);
    av_freep(&o.buf);
    av_frame_free(&frm);
    av_packet_free(&pkt);
    avcodec_free_context(&dec);
    avformat_close_input(&fmt);
    return ret;
}

const char *vb_ffmpeg_version(void) { return av_version_info(); }
