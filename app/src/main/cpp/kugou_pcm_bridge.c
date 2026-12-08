#include <jni.h>
#include <math.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

// ABI recovered from unmodified Kugou 20.9.2 arm64 libraries (libeffect0.so,
// libviper4android.so, libvipercreativecore.so, on-demand libkgdtslib.so) and
// wrapper classes in libkugouplayer.so. Vendor binaries are never patched.

typedef struct PcmByteQueue {
    uint8_t *data;
    size_t head;
    size_t len;
    size_t cap;
} PcmByteQueue;

typedef struct DtsCaps {
    const int32_t *rates;
    int32_t num_rates;
    const int32_t *chs;
    int32_t num_chs;
} DtsCaps;

typedef struct DtsErrorBuf {
    int32_t code;
    char msg[1024];
} DtsErrorBuf;

typedef struct LiyinPlusErr {
    int32_t code;
    char msg[256];
} LiyinPlusErr;

typedef struct LiyinPlusIirParams {
    int32_t preamp;
    int32_t eq[10];
} LiyinPlusIirParams;

static void queue_free(PcmByteQueue *q) {
    free(q->data);
    q->data = NULL;
    q->head = 0;
    q->len = 0;
    q->cap = 0;
}

static int queue_reserve(PcmByteQueue *q, size_t need) {
    if (q->head > 0 && q->head + q->len + need > q->cap) {
        if (q->len > 0) memmove(q->data, q->data + q->head, q->len);
        q->head = 0;
    }
    if (q->head + q->len + need <= q->cap) return 1;
    size_t required = q->len + need;
    size_t new_cap = q->cap ? q->cap : 16384;
    while (new_cap < required) {
        if (new_cap > (size_t)128 * 1024 * 1024) return 0;
        new_cap *= 2;
    }
    uint8_t *buf = (uint8_t *)realloc(q->data, new_cap);
    if (!buf) return 0;
    q->data = buf;
    q->cap = new_cap;
    return 1;
}

static int queue_push(PcmByteQueue *q, const void *src, size_t bytes) {
    if (bytes == 0) return 1;
    if (!queue_reserve(q, bytes)) return 0;
    memcpy(q->data + q->head + q->len, src, bytes);
    q->len += bytes;
    return 1;
}

static size_t queue_pop(PcmByteQueue *q, void *dst, size_t max_bytes) {
    size_t take = q->len < max_bytes ? q->len : max_bytes;
    if (take == 0) return 0;
    memcpy(dst, q->data + q->head, take);
    q->head += take;
    q->len -= take;
    if (q->len == 0) q->head = 0;
    return take;
}

static void destroy_ieffect(void *h) {
    if (!h) return;
    void **vt = *(void ***)h;
    ((void (*)(void *))vt[0])(h);
}

static void v4a_cmd1(void *h, uint32_t param, int32_t val) {
    void **vt = *(void ***)h;
    uint32_t pkt[3] = {param, 4u, (uint32_t)val};
    ((int (*)(void *, uint32_t, uint32_t, void *, uint32_t *, void *))vt[3])(h, 2u, 12u, pkt, NULL, NULL);
}

static void v4a_cmd2(void *h, uint32_t param, int32_t v1, int32_t v2) {
    void **vt = *(void ***)h;
    uint32_t pkt[4] = {param, 8u, (uint32_t)v1, (uint32_t)v2};
    ((int (*)(void *, uint32_t, uint32_t, void *, uint32_t *, void *))vt[3])(h, 2u, 16u, pkt, NULL, NULL);
}

static int v4a_cmd_str(void *h, uint32_t param, const char *str, int32_t len) {
    if (!h || !str || len <= 0) return 0;
    uint32_t buf_size = 0;
    if (len + 4 <= 0x100) {
        buf_size = 0x100u;
    } else if (len + 4 <= 0x400) {
        buf_size = 0x400u;
    } else if (len + 4 <= 0x2000) {
        buf_size = 0x2000u;
    } else {
        return 0;
    }
    uint32_t total = buf_size + 8u;
    uint8_t *pkt = (uint8_t *)calloc(1, total);
    if (!pkt) return 0;
    uint32_t *hdr = (uint32_t *)pkt;
    hdr[0] = param;
    hdr[1] = buf_size;
    hdr[2] = (uint32_t)len;
    memcpy(pkt + 12, str, (size_t)len);
    void **vt = *(void ***)h;
    ((int (*)(void *, uint32_t, uint32_t, void *, uint32_t *, void *))vt[3])(h, 2u, total, pkt, NULL, NULL);
    free(pkt);
    return 1;
}

typedef struct KugouSession {
    int sample_rate;
    int input_channels;
    int proc_channels;

    void *eq10;
    void *surround_pre;
    void *bass;
    void *virtualizer;
    void *v4a;
    void *viper3d;
    void *surround_post3d;
    void *atoms;
    void *vinyl;
    void *isolate;
    void *ar_factory;
    void *ar_session;

    void **cc_tbl;
    void *cc_handle;

    void **dts_tbl;
    void *dts_handle;
    int dts_block_frames;
    float *dts_in_f32;
    float *dts_out_f32;

    void **liyin_plus_tbl;
    void *liyin_plus_handle;
    float *liyin_plus_in_f32;
    int16_t *liyin_plus_out_buf;
    size_t liyin_plus_out_cap_bytes;
    int32_t liyin_plus_fade_frames;
    int liyin_plus_drained;

    // ViPER3D orbit state
    float v3d_center;
    float v3d_speed;
    float v3d_dist;
    uint64_t v3d_chunks;
    int v3d_interval;

    // Fixed-block accumulator (0 if unused; max 4096 frames stereo int16)
    int block_frames;
    int16_t *block_buf;
    int block_filled;

    // Reusable scratch buffers
    int16_t *work_buf;
    size_t work_cap_bytes;
    float *atoms_tmp;       // 2048 * 2 floats when atoms active
    int16_t *isolate_tmp;   // 8192 * 2 int16 when isolate active
    int isolate_chunk_cap;  // 8192
    int isolate_drained;

    PcmByteQueue out_queue;
} KugouSession;

static int ensure_work_buf(KugouSession *s, size_t need_bytes) {
    if (need_bytes <= s->work_cap_bytes) return 1;
    void *p = realloc(s->work_buf, need_bytes);
    if (!p) return 0;
    s->work_buf = (int16_t *)p;
    s->work_cap_bytes = need_bytes;
    return 1;
}

static int ensure_liyin_plus_out_buf(KugouSession *s, size_t need_bytes) {
    if (need_bytes <= s->liyin_plus_out_cap_bytes) return 1;
    void *p = realloc(s->liyin_plus_out_buf, need_bytes);
    if (!p) return 0;
    s->liyin_plus_out_buf = (int16_t *)p;
    s->liyin_plus_out_cap_bytes = need_bytes;
    return 1;
}

static void viper3d_advance(KugouSession *s) {
    void **vt = *(void ***)s->viper3d;
    s->v3d_center += s->v3d_speed * -2.5f;
    if (s->v3d_center < -180.0f) s->v3d_center += 360.0f;
    float azim_l = s->v3d_center - 17.0f;
    if (azim_l < -180.0f) azim_l += 360.0f;
    float azim_r = s->v3d_center + 17.0f;
    float orbit = (s->v3d_center <= 0.0f) ? s->v3d_center : (s->v3d_center - 360.0f);
    float elev = -20.0f;
    if (orbit >= -180.0f && orbit <= 0.0f) {
        elev = (orbit < -90.0f) ? -30.0f : -20.0f;
    } else if (orbit >= -360.0f && orbit < -180.0f) {
        elev = (orbit < -270.0f) ? -20.0f : -30.0f;
    }
    float rad = orbit * 3.14f / 180.0f;
    float c = cosf(rad), sn = sinf(rad);
    float d = sqrtf(62500.0f * c * c + 19600.0f * sn * sn) * s->v3d_dist / 100.0f;
    ((void (*)(void *, float, float, float, float, float, float))vt[4])(
        s->viper3d, elev, azim_l, d, elev, azim_r, d);
}

static void destroy_session_struct(KugouSession *s) {
    if (!s) return;
    destroy_ieffect(s->eq10);
    destroy_ieffect(s->surround_pre);
    destroy_ieffect(s->bass);
    destroy_ieffect(s->virtualizer);
    destroy_ieffect(s->v4a);
    destroy_ieffect(s->viper3d);
    destroy_ieffect(s->surround_post3d);
    destroy_ieffect(s->atoms);
    destroy_ieffect(s->vinyl);
    destroy_ieffect(s->isolate);
    if (s->ar_factory) {
        void **fvt = *(void ***)s->ar_factory;
        if (s->ar_session) ((void (*)(void *, void *))fvt[4])(s->ar_factory, s->ar_session);
        ((void (*)(void *))fvt[0])(s->ar_factory);
    }
    if (s->cc_handle && s->cc_tbl) {
        ((void (*)(void *))s->cc_tbl[0x20 / 8])(s->cc_handle);
    }
    if (s->dts_handle && s->dts_tbl) {
        ((void (*)(void *))s->dts_tbl[0x20 / 8])(s->dts_handle);
    }
    if (s->liyin_plus_handle && s->liyin_plus_tbl) {
        ((void (*)(void *, void *))s->liyin_plus_tbl[0x08 / 8])(s->liyin_plus_handle, NULL);
    }
    free(s->liyin_plus_in_f32);
    free(s->liyin_plus_out_buf);
    free(s->dts_in_f32);
    free(s->dts_out_f32);
    free(s->block_buf);
    free(s->work_buf);
    free(s->atoms_tmp);
    free(s->isolate_tmp);
    queue_free(&s->out_queue);
    free(s);
}

static void run_surround_inplace_ch(void *h, int16_t *pcm, int frames, int ch, int rate) {
    void **vt = *(void ***)h;
    int max_chunk = (rate / 10 / 128) * 128;
    if (max_chunk < 128) max_chunk = 128;
    int pos = 0;
    while (pos < frames) {
        int take = frames - pos;
        if (take > max_chunk) take = max_chunk;
        ((void (*)(void *, int16_t *, int))vt[11])(h, pcm + pos * ch, take);
        pos += take;
    }
}

static void run_pre_stages(KugouSession *s, int16_t *pcm, int frames) {
    if (s->eq10) {
        void **vt = *(void ***)s->eq10;
        ((void (*)(void *, int, int, void *, int))vt[3])(
            s->eq10, s->proc_channels, 16, pcm, frames * s->proc_channels * 2);
    }
    if (s->surround_pre) {
        run_surround_inplace_ch(s->surround_pre, pcm, frames, s->proc_channels, s->sample_rate);
    }
    if (s->bass) {
        void **vt = *(void ***)s->bass;
        int max_chunk = s->sample_rate / 10;
        if (max_chunk < 256) max_chunk = 256;
        int pos = 0;
        while (pos < frames) {
            int take = frames - pos;
            if (take > max_chunk) take = max_chunk;
            ((void (*)(void *, int16_t *, int))vt[9])(s->bass, pcm + pos * s->proc_channels, take);
            pos += take;
        }
    }
    if (s->virtualizer) {
        void **vt = *(void ***)s->virtualizer;
        int pos = 0;
        while (pos < frames) {
            int take = frames - pos;
            if (take > 4096) take = 4096;
            ((void (*)(void *, int16_t *, int))vt[11])(s->virtualizer, pcm + pos * s->proc_channels, take);
            pos += take;
        }
    }
    if (s->vinyl) {
        void **vt = *(void ***)s->vinyl;
        int pos = 0;
        while (pos < frames) {
            int take = frames - pos;
            if (take > 1024) take = 1024;
            ((void (*)(void *, int16_t *, int))vt[12])(s->vinyl, pcm + pos * s->proc_channels, take);
            pos += take;
        }
    }
}

static int run_stream_stages(KugouSession *s, int16_t *pcm, int frames) {
    if (s->cc_handle && s->cc_tbl) {
        int (*proc_s16)(void *, int16_t *, int16_t *, int) =
            (int (*)(void *, int16_t *, int16_t *, int))s->cc_tbl[0x58 / 8];
        int pos = 0;
        while (pos < frames) {
            int take = frames - pos;
            if (take > 1024) take = 1024;
            int ret = proc_s16(s->cc_handle, pcm + pos * 2, pcm + pos * 2, take);
            if (ret < 0) return 0;
            pos += take;
        }
    }
    if (s->isolate) {
        void **vt = *(void ***)s->isolate;
        int pos = 0;
        while (pos < frames) {
            int take = frames - pos;
            if (take > s->isolate_chunk_cap) take = s->isolate_chunk_cap;
            int out_frames = ((int (*)(void *, const int16_t *, int16_t *, int, float, float, float))vt[7])(
                s->isolate, pcm + pos * 2, s->isolate_tmp, take, 0.25f, 0.75f, 3.0f);
            if (out_frames < 0) return 0;
            if (out_frames > 0 && out_frames <= s->isolate_chunk_cap + 1024) {
                if (!queue_push(&s->out_queue, s->isolate_tmp, (size_t)out_frames * 2 * sizeof(int16_t))) return 0;
            }
            pos += take;
        }
        return 1;
    }
    return 1;
}

static int push_liyin_plus_output(KugouSession *s, const float *out_f32, int32_t out_frames) {
    if (!out_f32 || out_frames <= 0) return 1;
    if ((size_t)out_frames > (size_t)64 * 1024 * 1024) return 0;
    size_t out_ch = (s->input_channels == 1) ? 1u : 2u;
    size_t need_bytes = (size_t)out_frames * out_ch * sizeof(int16_t);
    if (!ensure_liyin_plus_out_buf(s, need_bytes)) return 0;
    int16_t *out_s16 = s->liyin_plus_out_buf;

    int32_t n = s->liyin_plus_fade_frames;
    for (int32_t i = 0; i < out_frames; i++) {
        float gain = 1.0f;
        if (n < 16384) {
            n++;
            float t = (float)n * (1.0f / 16384.0f);
            gain = t * t * (3.0f - 2.0f * t);
        }
        float l = out_f32[i * 2] * gain;
        float r = out_f32[i * 2 + 1] * gain;
        if (s->input_channels == 1) {
            float m = 0.5f * (l + r) * 32768.0f;
            if (m > 32767.0f) m = 32767.0f;
            else if (m < -32768.0f) m = -32768.0f;
            out_s16[i] = (int16_t)lrintf(m);
        } else {
            float lf = l * 32768.0f;
            float rf = r * 32768.0f;
            if (lf > 32767.0f) lf = 32767.0f;
            else if (lf < -32768.0f) lf = -32768.0f;
            if (rf > 32767.0f) rf = 32767.0f;
            else if (rf < -32768.0f) rf = -32768.0f;
            out_s16[i * 2] = (int16_t)lrintf(lf);
            out_s16[i * 2 + 1] = (int16_t)lrintf(rf);
        }
    }
    s->liyin_plus_fade_frames = n;
    return queue_push(&s->out_queue, out_s16, need_bytes);
}

static int process_exact_block(KugouSession *s, int16_t *block, int valid_frames) {
    if (s->liyin_plus_handle && s->liyin_plus_tbl) {
        const float scale_in = 1.0f / 32768.0f;
        for (int i = 0; i < 1024 * 2; i++) {
            s->liyin_plus_in_f32[i] = (float)block[i] * scale_in;
        }
        float *out_f32 = NULL;
        int32_t out_frames = 0;
        LiyinPlusErr err;
        memset(&err, 0, sizeof(err));
        ((void (*)(void *, const float *, int32_t, float **, int32_t *, LiyinPlusErr *))
            s->liyin_plus_tbl[0x60 / 8])(
            s->liyin_plus_handle, s->liyin_plus_in_f32, 1024, &out_f32, &out_frames, &err);
        int ok = (err.code == 0);
        if (ok && out_f32 && out_frames > 0) {
            ok = push_liyin_plus_output(s, out_f32, out_frames);
        }
        if (out_f32) {
            ((void (*)(void *, float *))s->liyin_plus_tbl[0x70 / 8])(s->liyin_plus_handle, out_f32);
        }
        return ok;
    }
    if (s->v4a) {
        void **vt = *(void ***)s->v4a;
        ((void (*)(void *, int16_t *, int))vt[4])(s->v4a, block, 4096);
    }
    if (s->viper3d) {
        void **vt = *(void ***)s->viper3d;
        ((int (*)(void *, int16_t *, int16_t *))vt[5])(s->viper3d, block, block);
        if (++s->v3d_chunks % (uint64_t)s->v3d_interval == 0) {
            viper3d_advance(s);
        }
    }
    if (s->surround_post3d && valid_frames > 0) {
        run_surround_inplace_ch(s->surround_post3d, block, valid_frames, 2, s->sample_rate);
    }
    if (s->atoms) {
        void **vt = *(void ***)s->atoms;
        ((void (*)(void *, int16_t *, float *))vt[10])(s->atoms, block, s->atoms_tmp);
        ((void (*)(void *, float *, float *))vt[12])(s->atoms, s->atoms_tmp, s->atoms_tmp);
        ((void (*)(void *, float *, int16_t *))vt[11])(s->atoms, s->atoms_tmp, block);
    }
    if (s->ar_session) {
        void **svt = *(void ***)s->ar_session;
        ((void (*)(void *, int16_t *, int16_t *))svt[10])(s->ar_session, block, block);
    }
    if (s->dts_handle && s->dts_tbl) {
        int total_samples = s->dts_block_frames * 2;
        const float scale_in = 1.0f / 32768.0f;
        for (int i = 0; i < total_samples; i++) {
            s->dts_in_f32[i] = (float)block[i] * scale_in;
        }
        DtsErrorBuf err;
        memset(&err, 0, sizeof(err));
        ((void (*)(void *, const float *, float *, void *))s->dts_tbl[0x48 / 8])(
            s->dts_handle, s->dts_in_f32, s->dts_out_f32, &err);
        if (err.code != 0) return 0;
        for (int i = 0; i < total_samples; i++) {
            float v = s->dts_out_f32[i] * 32768.0f;
            if (v > 32767.0f) v = 32767.0f;
            else if (v < -32768.0f) v = -32768.0f;
            block[i] = (int16_t)lrintf(v);
        }
    }
    if (valid_frames <= 0) return 1;
    if (s->input_channels == 1 && s->proc_channels == 2) {
        for (int i = 0; i < valid_frames; i++) {
            int32_t avg = ((int32_t)block[i * 2] + (int32_t)block[i * 2 + 1]) / 2;
            block[i] = (int16_t)avg;
        }
        return queue_push(&s->out_queue, block, (size_t)valid_frames * sizeof(int16_t));
    }
    return queue_push(&s->out_queue, block, (size_t)valid_frames * (size_t)s->proc_channels * sizeof(int16_t));
}

static int queue_downmixed_if_needed(KugouSession *s, const int16_t *pcm, int frames) {
    if (frames <= 0 || s->isolate) return 1;
    if (s->input_channels == 1 && s->proc_channels == 2) {
        if (!ensure_work_buf(s, (size_t)frames * sizeof(int16_t))) return 0;
        for (int i = 0; i < frames; i++) {
            int32_t avg = ((int32_t)pcm[i * 2] + (int32_t)pcm[i * 2 + 1]) / 2;
            s->work_buf[i] = (int16_t)avg;
        }
        return queue_push(&s->out_queue, s->work_buf, (size_t)frames * sizeof(int16_t));
    }
    return queue_push(&s->out_queue, pcm, (size_t)frames * (size_t)s->proc_channels * sizeof(int16_t));
}

static void downmix_queued_tail(KugouSession *s, size_t prev_len) {
    if (s->input_channels != 1 || s->proc_channels != 2) return;
    if (s->out_queue.len <= prev_len) return;
    size_t start_offset = s->out_queue.head + prev_len;
    size_t added_bytes = s->out_queue.len - prev_len;
    size_t frames = added_bytes / (2 * sizeof(int16_t));
    int16_t *base = (int16_t *)(s->out_queue.data + start_offset);
    for (size_t i = 0; i < frames; i++) {
        int32_t avg = ((int32_t)base[i * 2] + (int32_t)base[i * 2 + 1]) / 2;
        base[i] = (int16_t)avg;
    }
    s->out_queue.len -= frames * sizeof(int16_t);
}

JNIEXPORT void JNICALL Java_io_github_currencortex_music_core_media_KugouPcmBridge_releaseRawHandle(
    JNIEnv *env, jobject self, jlong handle, jboolean isArFactory) {
    (void)env; (void)self; (void)isArFactory;
    destroy_ieffect((void *)(uintptr_t)handle);
}

JNIEXPORT jlong JNICALL Java_io_github_currencortex_music_core_media_KugouPcmBridge_createSession(
    JNIEnv *env, jobject self,
    jint sampleRate, jint inputChannels, jint procChannels,
    jlong eq10Handle, jintArray eqGains,
    jlong surroundPreHandle, jint surroundEnable, jfloat surroundVal, jint volEnable, jfloat volRatio, jfloat volMaxGain,
    jlong bassHandle, jint dynamicBassEnable, jint clearVoiceEnable,
    jlong virtualizerHandle,
    jlong v4aHandle, jintArray vpfCommands, jstring v4aIrsPath,
    jlong viper3dHandle, jlong surroundPost3dHandle,
    jlong atomsHandle, jint atomsSpeakerMode,
    jlong vinylHandle, jfloat vinylStyle, jfloat vinylYear, jfloat vinylDiscYear, jfloat vinylRpm,
    jlong isolateHandle,
    jlong arFactoryHandle, jint arRoomSize, jfloatArray arSpeakers,
    jlong ccInterfacePtr, jint ccCoreVersionPacked, jbyteArray ccCode, jbyteArray ccPipeMain,
    jlong dtsInterfacePtr, jint dtsMode, jbyteArray dtsLicense,
    jlong liyinPlusInterfacePtr, jstring liyinPlusModelPath, jstring liyinPlusMnnPath, jstring liyinPlusSAudioPath) {
    (void)self;
    KugouSession *s = (KugouSession *)calloc(1, sizeof(KugouSession));
    void *h_eq10 = (void *)(uintptr_t)eq10Handle;
    void *h_surr_pre = (void *)(uintptr_t)surroundPreHandle;
    void *h_bass = (void *)(uintptr_t)bassHandle;
    void *h_virt = (void *)(uintptr_t)virtualizerHandle;
    void *h_v4a = (void *)(uintptr_t)v4aHandle;
    void *h_v3d = (void *)(uintptr_t)viper3dHandle;
    void *h_surr_post3d = (void *)(uintptr_t)surroundPost3dHandle;
    void *h_atoms = (void *)(uintptr_t)atomsHandle;
    void *h_vinyl = (void *)(uintptr_t)vinylHandle;
    void *h_isolate = (void *)(uintptr_t)isolateHandle;
    void *h_ar = (void *)(uintptr_t)arFactoryHandle;

    if (!s || sampleRate < 8000 || sampleRate > 192000 || inputChannels < 1 || inputChannels > 2 ||
        procChannels < 1 || procChannels > 2) {
        destroy_ieffect(h_eq10); destroy_ieffect(h_surr_pre); destroy_ieffect(h_bass);
        destroy_ieffect(h_virt); destroy_ieffect(h_v4a); destroy_ieffect(h_v3d);
        destroy_ieffect(h_surr_post3d); destroy_ieffect(h_atoms); destroy_ieffect(h_vinyl);
        destroy_ieffect(h_isolate); destroy_ieffect(h_ar);
        free(s);
        return 0;
    }

    s->sample_rate = sampleRate;
    s->input_channels = inputChannels;
    s->proc_channels = procChannels;
    s->eq10 = h_eq10;
    s->surround_pre = h_surr_pre;
    s->bass = h_bass;
    s->virtualizer = h_virt;
    s->v4a = h_v4a;
    s->viper3d = h_v3d;
    s->surround_post3d = h_surr_post3d;
    s->atoms = h_atoms;
    s->vinyl = h_vinyl;
    s->isolate = h_isolate;
    s->ar_factory = h_ar;

    if (s->eq10) {
        if (!eqGains || (*env)->GetArrayLength(env, eqGains) != 10) goto fail;
        void **vt = *(void ***)s->eq10;
        uint8_t *zeros = (uint8_t *)calloc(1, 12288);
        if (!zeros) goto fail;
        ((void (*)(void *, int, int, void *, int))vt[3])(s->eq10, procChannels, 16, zeros, 12288);
        free(zeros);
        struct { int32_t enabled; int32_t reserved; int32_t gains[10]; } eq_params;
        eq_params.enabled = 1;
        eq_params.reserved = 0;
        (*env)->GetIntArrayRegion(env, eqGains, 0, 10, eq_params.gains);
        ((void (*)(void *, const void *))vt[4])(s->eq10, &eq_params);
    }

    if (s->surround_pre) {
        void **vt = *(void ***)s->surround_pre;
        ((void (*)(void *, int))vt[3])(s->surround_pre, sampleRate);
        ((void (*)(void *, int))vt[4])(s->surround_pre, procChannels);
        ((void (*)(void *, int))vt[5])(s->surround_pre, surroundEnable);
        if (surroundEnable && surroundVal > 0.0f) {
            ((void (*)(void *, float))vt[6])(s->surround_pre, surroundVal);
        }
        ((void (*)(void *, int))vt[7])(s->surround_pre, volEnable);
        ((void (*)(void *, float))vt[8])(s->surround_pre, volRatio);
        ((void (*)(void *, float))vt[9])(s->surround_pre, 1.0f);
        ((void (*)(void *, float))vt[10])(s->surround_pre, volMaxGain);
        ((void (*)(void *))vt[13])(s->surround_pre);
    }

    if (s->bass) {
        void **vt = *(void ***)s->bass;
        int ok = ((int (*)(void *, int, int))vt[3])(s->bass, sampleRate, procChannels);
        if (!ok) goto fail;
        ((void (*)(void *, int))vt[5])(s->bass, 0);
        ((void (*)(void *, float))vt[6])(s->bass, 0.0f);
        ((void (*)(void *, int))vt[7])(s->bass, 1);
        ((void (*)(void *, int))vt[4])(s->bass, dynamicBassEnable);
        ((void (*)(void *, int))vt[8])(s->bass, clearVoiceEnable);
    }

    if (s->virtualizer) {
        void **vt = *(void ***)s->virtualizer;
        int supported = ((int (*)(void *, int, int, int))vt[7])(s->virtualizer, sampleRate, procChannels, 16);
        if (!supported) goto fail;
        int ok = ((int (*)(void *, int, int, int))vt[3])(s->virtualizer, sampleRate, procChannels, 16);
        if ((ok & 1) == 0) goto fail;
    }

    if (s->vinyl) {
        if (sampleRate < 44100) goto fail;
        void **vt = *(void ***)s->vinyl;
        int ok = ((int (*)(void *, int, int, int))vt[3])(s->vinyl, sampleRate, procChannels, 1024);
        if (!ok) goto fail;
        ((void (*)(void *, float))vt[4])(s->vinyl, vinylStyle);
        ((void (*)(void *, float))vt[5])(s->vinyl, vinylYear);
        ((void (*)(void *, float))vt[6])(s->vinyl, vinylDiscYear);
        ((void (*)(void *, float))vt[7])(s->vinyl, vinylRpm);
        ((void (*)(void *, float))vt[8])(s->vinyl, 0.0f);
        ((void (*)(void *, float))vt[9])(s->vinyl, 0.0f);
        ((void (*)(void *, float))vt[10])(s->vinyl, 0.0f);
    }

    if (s->v4a) {
        if (procChannels != 2) goto fail;
        v4a_cmd1(s->v4a, 0x9002u, sampleRate);
        v4a_cmd1(s->v4a, 0x9001u, 1);
        v4a_cmd1(s->v4a, 0x9003u, 1);
        v4a_cmd1(s->v4a, 0x10001u, 1);
        v4a_cmd1(s->v4a, 0x10002u, 0);
        v4a_cmd1(s->v4a, 0x10035u, 0);

        if (vpfCommands) {
            jsize n = (*env)->GetArrayLength(env, vpfCommands);
            if (n > 0) {
                jint *cmds = (jint *)malloc((size_t)n * sizeof(jint));
                if (!cmds) goto fail;
                (*env)->GetIntArrayRegion(env, vpfCommands, 0, n, cmds);
                jsize i = 0;
                while (i < n) {
                    jint arity = cmds[i++];
                    if (arity == 1 && i + 1 < n) {
                        uint32_t param = (uint32_t)cmds[i++];
                        int32_t v1 = cmds[i++];
                        v4a_cmd1(s->v4a, param, v1);
                    } else if (arity == 2 && i + 2 < n) {
                        uint32_t param = (uint32_t)cmds[i++];
                        int32_t v1 = cmds[i++];
                        int32_t v2 = cmds[i++];
                        v4a_cmd2(s->v4a, param, v1, v2);
                    } else {
                        break;
                    }
                }
                free(cmds);
            }
        }

        if (v4aIrsPath) {
            const char *irs = (*env)->GetStringUTFChars(env, v4aIrsPath, NULL);
            if (irs) {
                size_t irs_len = strlen(irs);
                if (irs_len > 0 && irs_len + 4 <= 0x2000) {
                    v4a_cmd_str(s->v4a, 0x10003u, irs, (int32_t)irs_len);
                    v4a_cmd_str(s->v4a, 0x10036u, irs, (int32_t)irs_len);
                    v4a_cmd1(s->v4a, 0x10002u, 1);
                    v4a_cmd1(s->v4a, 0x10035u, 1);
                }
                (*env)->ReleaseStringUTFChars(env, v4aIrsPath, irs);
            }
        }
        s->block_frames = 4096;
    }

    if (s->viper3d) {
        if (procChannels != 2 || sampleRate != 44100) goto fail;
        void **vt = *(void ***)s->viper3d;
        int ok = ((int (*)(void *, int, int))vt[3])(s->viper3d, 44100, 128);
        if (!ok) goto fail;
        s->v3d_center = 0.0f;
        s->v3d_speed = 1.0f;
        s->v3d_dist = 1.0f;
        s->v3d_chunks = 0;
        s->v3d_interval = 34;
        viper3d_advance(s);
        if (s->surround_post3d) {
            void **svt = *(void ***)s->surround_post3d;
            ((void (*)(void *, int))svt[3])(s->surround_post3d, sampleRate);
            ((void (*)(void *, int))svt[4])(s->surround_post3d, 2);
            ((void (*)(void *, int))svt[5])(s->surround_post3d, 0);
            ((void (*)(void *, int))svt[7])(s->surround_post3d, 1);
            ((void (*)(void *, float))svt[8])(s->surround_post3d, 2.0f);
            ((void (*)(void *, float))svt[9])(s->surround_post3d, 1.0f);
            ((void (*)(void *, float))svt[10])(s->surround_post3d, 8.0f);
            ((void (*)(void *))svt[13])(s->surround_post3d);
        }
        s->block_frames = 128;
    }

    if (s->atoms) {
        if (procChannels != 2) goto fail;
        void **vt = *(void ***)s->atoms;
        ((void (*)(void *, float))vt[4])(s->atoms, 160.0f);
        ((void (*)(void *, float))vt[6])(s->atoms, 6.0f);
        ((void (*)(void *, float))vt[7])(s->atoms, 1.2f);
        ((void (*)(void *, float))vt[8])(s->atoms, 2.0f);
        for (int ch = 0; ch < 6; ch++) {
            float gain = (ch == 1 && !atomsSpeakerMode) ? 2.0f : 1.0f;
            ((int (*)(void *, int, int, int, float))vt[9])(s->atoms, ch, 1, 0, gain);
        }
        s->atoms_tmp = (float *)calloc(2048 * 2, sizeof(float));
        if (!s->atoms_tmp) goto fail;
        s->block_frames = 2048;
    }

    if (s->isolate) {
        if (procChannels != 2) goto fail;
        void **vt = *(void ***)s->isolate;
        ((void (*)(void *, int))vt[3])(s->isolate, sampleRate);
        ((void (*)(void *, int, int))vt[4])(s->isolate, 260, 0);
        ((void (*)(void *, float, float))vt[5])(s->isolate, 0.8f, 3.0f);
        s->isolate_chunk_cap = 8192;
        s->isolate_tmp = (int16_t *)calloc((size_t)(s->isolate_chunk_cap + 1024) * 2, sizeof(int16_t));
        if (!s->isolate_tmp) goto fail;
    }

    if (s->ar_factory) {
        void **fvt = *(void ***)s->ar_factory;
        s->ar_session = ((void *(*)(void *, int, int, int, int))fvt[3])(
            s->ar_factory, 3, sampleRate, procChannels, 1024);
        if (!s->ar_session) goto fail;
        void **svt = *(void ***)s->ar_session;
        ((void (*)(void *, float))svt[0])(s->ar_session, 1.0f);
        ((void (*)(void *, float, float, float, int))svt[1])(s->ar_session, 0.0f, 0.0f, 0.0f, arRoomSize);
        int ch_mask = ((int (*)(void *, int))fvt[6])(s->ar_factory, procChannels);
        if (arSpeakers) {
            jsize n = (*env)->GetArrayLength(env, arSpeakers);
            jfloat *sp = (jfloat *)malloc((size_t)(n > 0 ? n : 1) * sizeof(jfloat));
            if (!sp) goto fail;
            if (n > 0) (*env)->GetFloatArrayRegion(env, arSpeakers, 0, n, sp);
            for (jsize i = 0; i + 5 < n; i += 6) {
                float x = sp[i], y = sp[i + 1], z = sp[i + 2];
                int type = (int)sp[i + 3], freq = (int)sp[i + 4];
                float vol = sp[i + 5];
                if (((int (*)(void *, int, int))fvt[7])(s->ar_factory, ch_mask, type)) {
                    int sp_id = ((int (*)(void *, int, int, float, float, float, float))svt[2])(
                        s->ar_session, type, freq, x, y, z, vol);
                    ((int (*)(void *, int))fvt[5])(s->ar_factory, sp_id);
                }
            }
            free(sp);
        }
        s->block_frames = 1024;
    }

    if (ccInterfacePtr != 0) {
        if (procChannels != 2 || !ccCode || !ccPipeMain) goto fail;
        void **tbl = (void **)(uintptr_t)ccInterfacePtr;
        uint32_t max_ver = ((uint32_t (*)(void))tbl[0x10 / 8])();
        if ((uint32_t)ccCoreVersionPacked > max_ver) goto fail;

        jsize code_len = (*env)->GetArrayLength(env, ccCode);
        jsize pipe_len = (*env)->GetArrayLength(env, ccPipeMain);
        if (code_len <= 0 || pipe_len <= 0) goto fail;

        jbyte *code_bytes = (*env)->GetByteArrayElements(env, ccCode, NULL);
        jbyte *pipe_bytes = (*env)->GetByteArrayElements(env, ccPipeMain, NULL);
        int cc_err = 0;
        void *cc_h = NULL;
        if (code_bytes && pipe_bytes) {
            cc_h = ((void *(*)(const void *, int, const void *, int, uint32_t, int *))tbl[0x18 / 8])(
                pipe_bytes, (int)pipe_len, code_bytes, (int)code_len, 0xdeadbeefu, &cc_err);
        }
        if (pipe_bytes) (*env)->ReleaseByteArrayElements(env, ccPipeMain, pipe_bytes, JNI_ABORT);
        if (code_bytes) (*env)->ReleaseByteArrayElements(env, ccCode, code_bytes, JNI_ABORT);
        if (!cc_h) goto fail;

        s->cc_tbl = tbl;
        s->cc_handle = cc_h;

        int min_rate = ((int (*)(void *))tbl[0x68 / 8])(cc_h);
        int max_rate = ((int (*)(void *))tbl[0x70 / 8])(cc_h);
        if ((min_rate > 0 && sampleRate < min_rate) || (max_rate > 0 && sampleRate > max_rate)) goto fail;
        if (!((int (*)(void *, int))tbl[0x28 / 8])(cc_h, sampleRate)) goto fail;
        if (!((int (*)(void *, int))tbl[0x30 / 8])(cc_h, procChannels)) goto fail;
    }

    if (dtsInterfacePtr != 0) {
        if (procChannels != 2 || !dtsLicense) goto fail;
        void **tbl = (void **)(uintptr_t)dtsInterfacePtr;
        const DtsCaps *caps = ((const DtsCaps *(*)(void))tbl[0x08 / 8])();
        if (!caps || !caps->rates || !caps->chs || caps->num_rates <= 0 || caps->num_chs <= 0) goto fail;
        int rate_ok = 0;
        for (int i = 0; i < caps->num_rates; i++) {
            if (caps->rates[i] == sampleRate) { rate_ok = 1; break; }
        }
        int ch_ok = 0;
        for (int i = 0; i < caps->num_chs; i++) {
            if (caps->chs[i] == procChannels) { ch_ok = 1; break; }
        }
        if (!rate_ok || !ch_ok) goto fail;

        int blk = ((int (*)(void))tbl[0x10 / 8])();
        if (blk <= 0 || blk > 16384) goto fail;

        DtsErrorBuf err;
        memset(&err, 0, sizeof(err));
        void *dh = ((void *(*)(void *))tbl[0x18 / 8])(&err);
        if (!dh) goto fail;

        jsize lic_len = (*env)->GetArrayLength(env, dtsLicense);
        if (lic_len <= 0) {
            ((void (*)(void *))tbl[0x20 / 8])(dh);
            goto fail;
        }
        jbyte *lic_bytes = (*env)->GetByteArrayElements(env, dtsLicense, NULL);
        memset(&err, 0, sizeof(err));
        if (lic_bytes) {
            ((void (*)(void *, const void *, int, int, int, int, void *))tbl[0x28 / 8])(
                dh, lic_bytes, (int)lic_len, procChannels, sampleRate, dtsMode, &err);
            (*env)->ReleaseByteArrayElements(env, dtsLicense, lic_bytes, JNI_ABORT);
        } else {
            ((void (*)(void *))tbl[0x20 / 8])(dh);
            goto fail;
        }
        if (err.code != 0) {
            ((void (*)(void *))tbl[0x20 / 8])(dh);
            goto fail;
        }

        s->dts_in_f32 = (float *)calloc((size_t)blk * 2, sizeof(float));
        s->dts_out_f32 = (float *)calloc((size_t)blk * 2, sizeof(float));
        if (!s->dts_in_f32 || !s->dts_out_f32) {
            ((void (*)(void *))tbl[0x20 / 8])(dh);
            goto fail;
        }
        s->dts_tbl = tbl;
        s->dts_handle = dh;
        s->dts_block_frames = blk;
        s->block_frames = blk;
    }

    if (liyinPlusInterfacePtr != 0) {
        if (procChannels != 2 || (sampleRate != 44100 && sampleRate != 48000) ||
            !liyinPlusModelPath || !liyinPlusMnnPath || !liyinPlusSAudioPath) {
            goto fail;
        }
        void **tbl = (void **)(uintptr_t)liyinPlusInterfacePtr;
        LiyinPlusErr err;
        memset(&err, 0, sizeof(err));
        void *lh = ((void *(*)(LiyinPlusErr *))tbl[0x00 / 8])(&err);
        if (!lh || err.code != 0) goto fail;

        const char *model_c = (*env)->GetStringUTFChars(env, liyinPlusModelPath, NULL);
        const char *mnn_c = (*env)->GetStringUTFChars(env, liyinPlusMnnPath, NULL);
        const char *saudio_c = (*env)->GetStringUTFChars(env, liyinPlusSAudioPath, NULL);
        int init_ok = 0;
        if (model_c && mnn_c && saudio_c && model_c[0] && mnn_c[0] && saudio_c[0]) {
            LiyinPlusIirParams iir = {
                .preamp = 0,
                .eq = {0, 17, 17, 10, 10, 0, 10, -17, -10, 0},
            };
            memset(&err, 0, sizeof(err));
            ((void (*)(void *, int32_t, int32_t, const char *, const char *, const char *,
                const void *, const void *, const void *, const void *, const void *, const void *,
                LiyinPlusErr *))tbl[0x10 / 8])(
                lh, sampleRate, 2, model_c, mnn_c, saudio_c,
                NULL, NULL, NULL, &iir, NULL, NULL, &err);
            init_ok = (err.code == 0);
        }
        if (model_c) (*env)->ReleaseStringUTFChars(env, liyinPlusModelPath, model_c);
        if (mnn_c) (*env)->ReleaseStringUTFChars(env, liyinPlusMnnPath, mnn_c);
        if (saudio_c) (*env)->ReleaseStringUTFChars(env, liyinPlusSAudioPath, saudio_c);
        if (!init_ok) {
            ((void (*)(void *, void *))tbl[0x08 / 8])(lh, NULL);
            goto fail;
        }

        memset(&err, 0, sizeof(err));
        ((void (*)(void *, int32_t, int32_t, LiyinPlusErr *))tbl[0x58 / 8])(lh, 0, 1, &err);

        s->liyin_plus_in_f32 = (float *)calloc(1024u * 2u, sizeof(float));
        if (!s->liyin_plus_in_f32) {
            ((void (*)(void *, void *))tbl[0x08 / 8])(lh, NULL);
            goto fail;
        }
        s->liyin_plus_tbl = tbl;
        s->liyin_plus_handle = lh;
        s->liyin_plus_fade_frames = 0;
        s->liyin_plus_drained = 0;
        s->block_frames = 1024;
    }

    if (s->block_frames > 0) {
        s->block_buf = (int16_t *)calloc((size_t)s->block_frames * (size_t)procChannels, sizeof(int16_t));
        if (!s->block_buf) goto fail;
    }
    return (jlong)(uintptr_t)s;

fail:
    destroy_session_struct(s);
    return 0;
}

JNIEXPORT void JNICALL Java_io_github_currencortex_music_core_media_KugouPcmBridge_destroySession(
    JNIEnv *env, jobject self, jlong session) {
    (void)env; (void)self;
    destroy_session_struct((KugouSession *)(uintptr_t)session);
}

JNIEXPORT jint JNICALL Java_io_github_currencortex_music_core_media_KugouPcmBridge_process(
    JNIEnv *env, jobject self, jlong sessionHandle, jobject input, jint offset, jint length, jobject output, jint capacity) {
    (void)self;
    KugouSession *s = (KugouSession *)(uintptr_t)sessionHandle;
    if (!s || offset < 0 || length < 0 || capacity <= 0) return -1;
    uint8_t *src = (uint8_t *)(*env)->GetDirectBufferAddress(env, input);
    uint8_t *dst = (uint8_t *)(*env)->GetDirectBufferAddress(env, output);
    jlong in_cap = (*env)->GetDirectBufferCapacity(env, input);
    jlong out_cap = (*env)->GetDirectBufferCapacity(env, output);
    int in_bpf = s->input_channels * 2;
    if (!src || !dst || (jlong)offset + length > in_cap || capacity > out_cap || (length % in_bpf) != 0) return -1;

    int frames = length / in_bpf;
    if (frames > 0) {
        size_t proc_bytes = (size_t)frames * (size_t)s->proc_channels * sizeof(int16_t);
        if (!ensure_work_buf(s, proc_bytes)) return -1;
        const int16_t *in_pcm = (const int16_t *)(src + offset);
        if (s->input_channels == 1 && s->proc_channels == 2) {
            for (int i = 0; i < frames; i++) {
                int16_t v = in_pcm[i];
                s->work_buf[i * 2] = v;
                s->work_buf[i * 2 + 1] = v;
            }
        } else {
            memcpy(s->work_buf, in_pcm, proc_bytes);
        }

        run_pre_stages(s, s->work_buf, frames);

        if (s->block_frames > 0) {
            int pos = 0;
            while (pos < frames) {
                int space = s->block_frames - s->block_filled;
                int take = frames - pos;
                if (take > space) take = space;
                memcpy(s->block_buf + s->block_filled * s->proc_channels,
                    s->work_buf + pos * s->proc_channels,
                    (size_t)take * (size_t)s->proc_channels * sizeof(int16_t));
                s->block_filled += take;
                pos += take;
                if (s->block_filled == s->block_frames) {
                    if (!process_exact_block(s, s->block_buf, s->block_frames)) return -1;
                    s->block_filled = 0;
                }
            }
        } else {
            size_t prev_len = s->out_queue.len;
            if (!run_stream_stages(s, s->work_buf, frames)) return -1;
            if (s->isolate) {
                downmix_queued_tail(s, prev_len);
            } else {
                if (!queue_downmixed_if_needed(s, s->work_buf, frames)) return -1;
            }
        }
    }

    size_t max_out = (size_t)(capacity - (capacity % in_bpf));
    return (jint)queue_pop(&s->out_queue, dst, max_out);
}

JNIEXPORT jint JNICALL Java_io_github_currencortex_music_core_media_KugouPcmBridge_drain(
    JNIEnv *env, jobject self, jlong sessionHandle, jobject output, jint capacity) {
    (void)self;
    KugouSession *s = (KugouSession *)(uintptr_t)sessionHandle;
    if (!s || capacity <= 0) return -1;
    uint8_t *dst = (uint8_t *)(*env)->GetDirectBufferAddress(env, output);
    jlong out_cap = (*env)->GetDirectBufferCapacity(env, output);
    int in_bpf = s->input_channels * 2;
    if (!dst || capacity > out_cap) return -1;

    if (s->block_frames > 0 && s->block_filled > 0) {
        int rem = s->block_filled;
        memset(s->block_buf + rem * s->proc_channels, 0,
            (size_t)(s->block_frames - rem) * (size_t)s->proc_channels * sizeof(int16_t));
        s->block_filled = 0;
        if (!process_exact_block(s, s->block_buf, rem)) return -1;
    }

    if (s->liyin_plus_handle && s->liyin_plus_tbl && !s->liyin_plus_drained) {
        s->liyin_plus_drained = 1;
        float *out_f32 = NULL;
        int32_t out_frames = 0;
        LiyinPlusErr err;
        memset(&err, 0, sizeof(err));
        ((void (*)(void *, float **, int32_t *, LiyinPlusErr *))s->liyin_plus_tbl[0x68 / 8])(
            s->liyin_plus_handle, &out_f32, &out_frames, &err);
        int ok = (err.code == 0);
        if (ok && out_f32 && out_frames > 0) {
            ok = push_liyin_plus_output(s, out_f32, out_frames);
        }
        if (out_f32) {
            ((void (*)(void *, float *))s->liyin_plus_tbl[0x70 / 8])(s->liyin_plus_handle, out_f32);
        }
        if (!ok) return -1;
    }

    if (s->isolate && !s->isolate_drained) {
        s->isolate_drained = 1;
        void **vt = *(void ***)s->isolate;
        int n1 = ((int (*)(void *, int))vt[9])(s->isolate, 1);
        int n2 = ((int (*)(void *, int))vt[9])(s->isolate, 2);
        if (n1 >= 0 && n2 >= 0 && n1 + n2 > 0) {
            int total = n1 + n2;
            int16_t *tail = (int16_t *)calloc((size_t)total * 2, sizeof(int16_t));
            if (!tail) return -1;
            int w1 = ((int (*)(void *, int16_t *, int))vt[10])(s->isolate, tail, 1);
            int w2 = (w1 >= 0) ? ((int (*)(void *, int16_t *, int))vt[10])(s->isolate, tail + w1 * 2, 2) : -1;
            if (w1 >= 0 && w2 >= 0 && w1 + w2 > 0) {
                size_t prev_len = s->out_queue.len;
                int ok = queue_push(&s->out_queue, tail, (size_t)(w1 + w2) * 2 * sizeof(int16_t));
                free(tail);
                if (!ok) return -1;
                downmix_queued_tail(s, prev_len);
            } else {
                free(tail);
            }
        }
    }

    size_t max_out = (size_t)(capacity - (capacity % in_bpf));
    return (jint)queue_pop(&s->out_queue, dst, max_out);
}
