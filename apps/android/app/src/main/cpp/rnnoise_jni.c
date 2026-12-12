#include <jni.h>
#include <math.h>
#include <stdint.h>
#include <stdlib.h>
#include "rnnoise.h"

enum { FRAME_SAMPLES = 480, FRAME_BYTES = 960 };
typedef struct {
    DenoiseState *state;
    float frame[FRAME_SAMPLES];
} BroTalkNoise;

JNIEXPORT jlong JNICALL
Java_com_fakeabid11_brotalk_RnNoiseNative_create(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    BroTalkNoise *noise = calloc(1, sizeof(*noise));
    if (!noise) return 0;
    // Upstream rnnoise_create() does not check malloc before initializing.
    noise->state = calloc(1, (size_t)rnnoise_get_size());
    if (!noise->state) { free(noise); return 0; }
    rnnoise_init(noise->state);
    // RNNoise lazily initializes shared FFT tables on the first frame. Warm it up
    // on the owner thread, before the real-time recorder callback starts.
    rnnoise_process_frame(noise->state, noise->frame, noise->frame);
    rnnoise_init(noise->state);
    return (jlong)(intptr_t)noise;
}

JNIEXPORT jboolean JNICALL
Java_com_fakeabid11_brotalk_RnNoiseNative_process(JNIEnv *env, jobject self, jlong handle,
                                               jobject buffer, jint bytes_read) {
    (void)self;
    BroTalkNoise *noise = (BroTalkNoise *)(intptr_t)handle;
    if (!noise || bytes_read != FRAME_BYTES ||
        (*env)->GetDirectBufferCapacity(env, buffer) < FRAME_BYTES) return JNI_FALSE;
    uint8_t *pcm = (*env)->GetDirectBufferAddress(env, buffer);
    if (!pcm) return JNI_FALSE;
    for (int i = 0; i < FRAME_SAMPLES; ++i) {
        const uint16_t bits = (uint16_t)pcm[2*i] | ((uint16_t)pcm[2*i+1] << 8);
        noise->frame[i] = bits < 32768 ? (float)bits : (float)((int)bits - 65536);
    }
    rnnoise_process_frame(noise->state, noise->frame, noise->frame);
    // Never publish NaN/overflow or a partially converted frame on a DSP fault.
    for (int i = 0; i < FRAME_SAMPLES; ++i) if (!isfinite(noise->frame[i])) return JNI_FALSE;
    for (int i = 0; i < FRAME_SAMPLES; ++i) {
        const float clamped = fmaxf(-32768.f, fminf(32767.f, noise->frame[i]));
        const int16_t sample = (int16_t)lrintf(clamped);
        const uint16_t bits = (uint16_t)sample;
        pcm[2*i] = (uint8_t)(bits & 255);
        pcm[2*i+1] = (uint8_t)(bits >> 8);
    }
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_fakeabid11_brotalk_RnNoiseNative_reset(JNIEnv *env, jobject self, jlong handle) {
    (void)env; (void)self;
    BroTalkNoise *noise = (BroTalkNoise *)(intptr_t)handle;
    if (noise) rnnoise_init(noise->state);
}

JNIEXPORT void JNICALL
Java_com_fakeabid11_brotalk_RnNoiseNative_destroy(JNIEnv *env, jobject self, jlong handle) {
    (void)env; (void)self;
    BroTalkNoise *noise = (BroTalkNoise *)(intptr_t)handle;
    if (!noise) return;
    rnnoise_destroy(noise->state);
    free(noise);
}
