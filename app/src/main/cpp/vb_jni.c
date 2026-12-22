// JNI bridge for com.verbatim.recorder.audio.decode.FfmpegDecoder.
// Built without FFmpeg (VB_HAVE_FFMPEG unset) on ABIs where the libraries weren't compiled:
// the app then reports the extra decoders as unavailable instead of failing to build.
#include <jni.h>
#include <stdio.h>

#ifdef VB_HAVE_FFMPEG
#include "vb_decode.h"

typedef struct { JNIEnv *env; jobject listener; jmethodID mid; } Progress;

static void on_progress(void *ctx, float f) {
    Progress *p = ctx;
    if (p->listener) (*p->env)->CallVoidMethod(p->env, p->listener, p->mid, (jfloat) f);
}
#endif

JNIEXPORT jboolean JNICALL
Java_com_verbatim_recorder_audio_decode_FfmpegDecoder_nativeAvailable(JNIEnv *env, jclass cls) {
#ifdef VB_HAVE_FFMPEG
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_verbatim_recorder_audio_decode_FfmpegDecoder_nativeVersion(JNIEnv *env, jclass cls) {
#ifdef VB_HAVE_FFMPEG
    return (*env)->NewStringUTF(env, vb_ffmpeg_version());
#else
    return NULL;
#endif
}

// Returns "rate|channels|sourceChannels|sourceRate|lossless|frames|codec", or throws IOException.
JNIEXPORT jstring JNICALL
Java_com_verbatim_recorder_audio_decode_FfmpegDecoder_nativeDecode(JNIEnv *env, jclass cls, jstring jin, jstring jout,
                                                                    jint maxLossy, jint maxLossless, jobject listener) {
    jclass ioe = (*env)->FindClass(env, "java/io/IOException");
#ifdef VB_HAVE_FFMPEG
    const char *in = (*env)->GetStringUTFChars(env, jin, NULL);
    const char *out = (*env)->GetStringUTFChars(env, jout, NULL);
    Progress p = { env, listener, NULL };
    if (listener) {
        jclass lc = (*env)->GetObjectClass(env, listener);
        p.mid = (*env)->GetMethodID(env, lc, "onProgress", "(F)V");
        if (!p.mid) { (*env)->ExceptionClear(env); p.listener = NULL; }
    }
    VbInfo info;
    char err[256];
    int r = vb_decode(in, out, maxLossy, maxLossless, &info, err, sizeof err, on_progress, &p);
    (*env)->ReleaseStringUTFChars(env, jin, in);
    (*env)->ReleaseStringUTFChars(env, jout, out);
    if ((*env)->ExceptionCheck(env)) return NULL;
    if (r != 0) { (*env)->ThrowNew(env, ioe, err); return NULL; }
    char buf[256];
    snprintf(buf, sizeof buf, "%d|%d|%d|%d|%d|%lld|%s", info.rate, info.channels, info.source_channels, info.source_rate,
             info.lossless, (long long) info.frames, info.codec);
    return (*env)->NewStringUTF(env, buf);
#else
    (*env)->ThrowNew(env, ioe, "Extra decoders aren't included for this device");
    return NULL;
#endif
}
