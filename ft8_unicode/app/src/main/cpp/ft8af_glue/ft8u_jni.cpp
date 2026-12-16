#include <jni.h>

#include <cstdio>
#include <cstring>
#include <string>

#include "ft8u.h"

namespace {

constexpr int kMaxFrames = FT8U_MAX_FRAMES;

bool copy_in(JNIEnv* env, jbyteArray arr, jbyte* buf, size_t n)
{
    if (!arr || env->GetArrayLength(arr) < static_cast<jsize>(n)) return false;
    env->GetByteArrayRegion(arr, 0, static_cast<jsize>(n), buf);
    return true;
}

} // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_radio_bi3bju_ft8_1unicode_ft8u_Ft8uNative_pack(JNIEnv* env, jobject /*thiz*/,
        jbyteArray utf8, jbyteArray framesOut, jbyteArray f2Out)
{
    if (!utf8 || !framesOut || !f2Out) return FT8U_ERR_ARG;
    const jsize n = env->GetArrayLength(utf8);
    if (n <= 0) return FT8U_ERR_EMPTY;
    if (env->GetArrayLength(framesOut) < kMaxFrames * FT8U_FRAME_BYTES) return FT8U_ERR_ARG;
    if (env->GetArrayLength(f2Out) < kMaxFrames) return FT8U_ERR_ARG;

    jbyte* in = env->GetByteArrayElements(utf8, nullptr);
    if (!in) return FT8U_ERR_ARG;

    uint8_t frames[kMaxFrames][FT8U_FRAME_BYTES];
    uint8_t f2[kMaxFrames];
    std::memset(frames, 0, sizeof(frames));
    std::memset(f2, 0, sizeof(f2));

    int rc = ft8u_pack(reinterpret_cast<const uint8_t*>(in), static_cast<int>(n), frames, f2);
    env->ReleaseByteArrayElements(utf8, in, JNI_ABORT);

    if (rc > 0) {
        env->SetByteArrayRegion(framesOut, 0, kMaxFrames * FT8U_FRAME_BYTES,
                                reinterpret_cast<const jbyte*>(frames));
        env->SetByteArrayRegion(f2Out, 0, kMaxFrames,
                                reinterpret_cast<const jbyte*>(f2));
    }
    return rc;
}

JNIEXPORT jbyteArray JNICALL
Java_radio_bi3bju_ft8_1unicode_ft8u_Ft8uNative_frameBits(JNIEnv* env, jobject /*thiz*/,
        jbyteArray frames, jbyteArray f2, jint idx)
{
    if (!frames || !f2) return nullptr;
    if (env->GetArrayLength(frames) < kMaxFrames * FT8U_FRAME_BYTES) return nullptr;
    if (env->GetArrayLength(f2) < kMaxFrames) return nullptr;
    if (idx < 1 || idx > kMaxFrames) return nullptr;

    jbyte* fr = env->GetByteArrayElements(frames, nullptr);
    jbyte* f2b = env->GetByteArrayElements(f2, nullptr);
    if (!fr || !f2b) {
        if (fr) env->ReleaseByteArrayElements(frames, fr, JNI_ABORT);
        if (f2b) env->ReleaseByteArrayElements(f2, f2b, JNI_ABORT);
        return nullptr;
    }

    uint8_t fbuf[kMaxFrames][FT8U_FRAME_BYTES];
    uint8_t f2v[kMaxFrames];
    std::memcpy(fbuf, fr, sizeof(fbuf));
    std::memcpy(f2v, f2b, sizeof(f2v));
    env->ReleaseByteArrayElements(frames, fr, JNI_ABORT);
    env->ReleaseByteArrayElements(f2, f2b, JNI_ABORT);

    uint8_t c77[77];
    ft8u_frame_bits(fbuf, f2v, static_cast<int>(idx), c77);

    jbyteArray out = env->NewByteArray(77);
    if (!out) return nullptr;
    env->SetByteArrayRegion(out, 0, 77, reinterpret_cast<const jbyte*>(c77));
    return out;
}

JNIEXPORT jint JNICALL
Java_radio_bi3bju_ft8_1unicode_ft8u_Ft8uNative_crc8(JNIEnv* env, jobject /*thiz*/, jbyteArray data)
{
    if (!data) return -1;
    const jsize n = env->GetArrayLength(data);
    jbyte* p = env->GetByteArrayElements(data, nullptr);
    if (!p) return -1;
    const int v = static_cast<int>(ft8u_crc8(reinterpret_cast<const uint8_t*>(p), static_cast<size_t>(n)));
    env->ReleaseByteArrayElements(data, p, JNI_ABORT);
    return v;
}

JNIEXPORT void JNICALL
Java_radio_bi3bju_ft8_1unicode_ft8u_Ft8uNative_rxReset(JNIEnv* /*env*/, jobject /*thiz*/)
{
    ft8u_rx_reset();
}

JNIEXPORT jint JNICALL
Java_radio_bi3bju_ft8_1unicode_ft8u_Ft8uNative_pushPayload(JNIEnv* env, jobject /*thiz*/,
        jbyteArray payload, jint slot, jint freq, jint snr, jfloat dt)
{
    if (!payload || env->GetArrayLength(payload) < 10) return 0;
    jbyte* p = env->GetByteArrayElements(payload, nullptr);
    if (!p) return 0;
    uint8_t buf[10];
    std::memcpy(buf, p, sizeof(buf));
    env->ReleaseByteArrayElements(payload, p, JNI_ABORT);
    return static_cast<jint>(ft8u_rx_push_payload(buf, static_cast<int>(slot),
                                                 static_cast<int>(freq),
                                                 static_cast<int>(snr),
                                                 static_cast<float>(dt)));
}

/*
 * Raw UTF-8 byte stream: one record per queued result, fields separated by
 * 0x01 and records terminated by 0x02. Returning bytes (not jstring) keeps
 * NewStringUTF away from noisy/invalid decodes, which aborts the VM.
 */
JNIEXPORT jbyteArray JNICALL
Java_radio_bi3bju_ft8_1unicode_ft8u_Ft8uNative_drain(JNIEnv* env, jobject /*thiz*/)
{
    ft8u_result_t results[FT8U_RX_QUEUE];
    const int n = ft8u_drain(results, FT8U_RX_QUEUE);
    if (n <= 0) return env->NewByteArray(0);

    std::string out;
    out.reserve(static_cast<size_t>(n) * 96);
    for (int i = 0; i < n; ++i) {
        char head[128];
        const int hn = std::snprintf(head, sizeof(head), "%d\x01%d\x01%d\x01%.3f\x01%d\x01",
                                     results[i].state, results[i].freq, results[i].snr,
                                     results[i].dt, results[i].slot);
        if (hn > 0) out.append(head, static_cast<size_t>(hn));
        out.append(results[i].text);
        out.push_back('\x02');
    }

    jbyteArray arr = env->NewByteArray(static_cast<jsize>(out.size()));
    if (!arr) return nullptr;
    env->SetByteArrayRegion(arr, 0, static_cast<jsize>(out.size()),
                            reinterpret_cast<const jbyte*>(out.data()));
    return arr;
}

JNIEXPORT void JNICALL
Java_radio_bi3bju_ft8_1unicode_ft8u_Ft8uNative_setLogPath(JNIEnv* env, jobject /*thiz*/, jstring path)
{
    if (!path) { ft8u_set_log_path(nullptr); return; }
    const char* p = env->GetStringUTFChars(path, nullptr);
    if (p) {
        ft8u_set_log_path(p);
        env->ReleaseStringUTFChars(path, p);
    }
}

JNIEXPORT void JNICALL
Java_radio_bi3bju_ft8_1unicode_ft8u_Ft8uNative_noteTx(JNIEnv* env, jobject /*thiz*/,
        jstring text, jint firstSlot, jint frames)
{
    if (!text) { ft8u_note_tx(nullptr, 0, 1); return; }
    const char* p = env->GetStringUTFChars(text, nullptr);
    if (p) {
        ft8u_note_tx(p, static_cast<int>(firstSlot), static_cast<int>(frames));
        env->ReleaseStringUTFChars(text, p);
    }
}

} // extern "C"
