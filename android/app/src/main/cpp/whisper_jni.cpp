// JNI bridge to whisper.cpp: language detection restricted to the languages the
// user expects (e.g. only Dutch vs English) + transcription in that language.
#include <jni.h>
#include <string>
#include <vector>
#include <cstring>
#include <cctype>
#include "whisper.h"

#ifdef __ANDROID__
#include <android/log.h>
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "UTWhisper", __VA_ARGS__)
#else
#include <cstdio>
#define LOGI(...) (fprintf(stderr, __VA_ARGS__), fprintf(stderr, "\n"))
#endif

extern "C" {

JNIEXPORT jlong JNICALL
Java_nl_endless_translator_WhisperLib_nativeInit(JNIEnv *env, jobject, jstring jpath) {
    const char *path = env->GetStringUTFChars(jpath, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    whisper_context *ctx = whisper_init_from_file_with_params(path, cp);
    env->ReleaseStringUTFChars(jpath, path);
    return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT void JNICALL
Java_nl_endless_translator_WhisperLib_nativeFree(JNIEnv *, jobject, jlong handle) {
    if (handle) whisper_free(reinterpret_cast<whisper_context *>(handle));
}

/**
 * Returns "<lang>\n<probability>\n<text>" or "ERR\n0\n<message>".
 * candidates: whisper language codes ("nl", "en", ...). With one candidate no detection is done.
 */
JNIEXPORT jstring JNICALL
Java_nl_endless_translator_WhisperLib_nativeTranscribe(JNIEnv *env, jobject, jlong handle,
                                                        jfloatArray jpcm, jobjectArray jcands,
                                                        jint threads) {
    auto *ctx = reinterpret_cast<whisper_context *>(handle);
    if (!ctx) return env->NewStringUTF("ERR\n0\nmodel not loaded");

    const jsize n = env->GetArrayLength(jpcm);
    std::vector<float> pcm(n);
    env->GetFloatArrayRegion(jpcm, 0, n, pcm.data());
    if (pcm.size() < 16000) pcm.resize(16000, 0.0f);   // at least 1 second

    std::vector<std::string> cands;
    const jsize nc = env->GetArrayLength(jcands);
    for (jsize i = 0; i < nc; i++) {
        auto js = (jstring) env->GetObjectArrayElement(jcands, i);
        const char *c = env->GetStringUTFChars(js, nullptr);
        if (whisper_lang_id(c) >= 0) cands.emplace_back(c);
        env->ReleaseStringUTFChars(js, c);
        env->DeleteLocalRef(js);
    }

    std::string lang = cands.empty() ? "auto" : cands[0];
    float prob = 1.0f;
    if (cands.size() > 1) {
        if (whisper_pcm_to_mel(ctx, pcm.data(), (int) pcm.size(), threads) != 0) {
            return env->NewStringUTF("ERR\n0\nmel failed");
        }
        std::vector<float> probs(whisper_lang_max_id() + 1, 0.0f);
        if (whisper_lang_auto_detect(ctx, 0, threads, probs.data()) < 0) {
            return env->NewStringUTF("ERR\n0\nlanguage detection failed");
        }
        float best = -1.0f, total = 0.0f;
        for (auto &c : cands) {
            float p = probs[whisper_lang_id(c.c_str())];
            total += p;
            if (p > best) { best = p; lang = c; }
        }
        prob = total > 0 ? best / total : 0.0f;
        LOGI("lang %s (%.2f among candidates)", lang.c_str(), prob);
    }

    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.print_realtime = false;
    p.print_progress = false;
    p.print_timestamps = false;
    p.print_special = false;
    p.translate = false;
    p.no_context = true;
    p.no_timestamps = true;
    p.single_segment = false;
    p.suppress_blank = true;
    p.suppress_nst = true;
    p.n_threads = threads;
    p.language = lang.c_str();
    p.detect_language = false;

    if (whisper_full(ctx, p, pcm.data(), (int) pcm.size()) != 0) {
        return env->NewStringUTF("ERR\n0\ntranscription failed");
    }

    std::string text;
    const int ns = whisper_full_n_segments(ctx);
    for (int i = 0; i < ns; i++) {
        if (whisper_full_get_segment_no_speech_prob(ctx, i) > 0.6f) continue;
        text += whisper_full_get_segment_text(ctx, i);
    }
    // trim
    size_t a = text.find_first_not_of(" \t\n\r");
    size_t b = text.find_last_not_of(" \t\n\r");
    text = (a == std::string::npos) ? "" : text.substr(a, b - a + 1);

    std::string out = lang + "\n" + std::to_string(prob) + "\n" + text;
    // Whisper output is UTF-8; NewStringUTF wants modified UTF-8 (fine for BMP text).
    return env->NewStringUTF(out.c_str());
}

} // extern "C"
