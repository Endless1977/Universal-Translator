// JNI bridge to llama.cpp: load a small instruct model (GGUF) and generate text,
// with progress callbacks so the UI can show the text as it is written.
#include <jni.h>
#include <atomic>
#include <cstring>
#include <string>
#include <vector>
#include "llama.h"

#ifdef __ANDROID__
#include <android/log.h>
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "UTLlama", __VA_ARGS__)
#else
#include <cstdio>
#define LOGI(...) (fprintf(stderr, __VA_ARGS__), fprintf(stderr, "\n"))
#endif

namespace {

struct Llm {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    std::atomic<bool> cancel{false};
};

jbyteArray toBytes(JNIEnv *env, const std::string &s) {
    jbyteArray arr = env->NewByteArray((jsize) s.size());
    env->SetByteArrayRegion(arr, 0, (jsize) s.size(), reinterpret_cast<const jbyte *>(s.data()));
    return arr;
}

std::string fromJ(JNIEnv *env, jbyteArray a) {
    const jsize n = env->GetArrayLength(a);
    std::string s(n, '\0');
    env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

std::string applyTemplate(const Llm *l, const std::string &system, const std::string &user) {
    const char *tmpl = llama_model_chat_template(l->model, nullptr);
    llama_chat_message msgs[2] = {{"system", system.c_str()}, {"user", user.c_str()}};
    if (tmpl) {
        std::vector<char> buf(system.size() * 2 + user.size() * 2 + 1024);
        int32_t n = llama_chat_apply_template(tmpl, msgs, 2, true, buf.data(), (int32_t) buf.size());
        if (n > (int32_t) buf.size()) {
            buf.resize(n + 1);
            n = llama_chat_apply_template(tmpl, msgs, 2, true, buf.data(), (int32_t) buf.size());
        }
        if (n > 0) return std::string(buf.data(), n);
    }
    // fallback: ChatML (Qwen and many others)
    return "<|im_start|>system\n" + system + "<|im_end|>\n<|im_start|>user\n" + user +
           "<|im_end|>\n<|im_start|>assistant\n";
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_nl_endless_translator_LlmLib_nativeLoad(JNIEnv *env, jobject, jstring jpath, jint nCtx, jint threads) {
    static bool backend = false;
    if (!backend) { llama_backend_init(); backend = true; }
    const char *path = env->GetStringUTFChars(jpath, nullptr);
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    llama_model *model = llama_model_load_from_file(path, mp);
    env->ReleaseStringUTFChars(jpath, path);
    if (!model) return 0;
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = (uint32_t) nCtx;
    cp.n_batch = (uint32_t) nCtx;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    llama_context *ctx = llama_init_from_model(model, cp);
    if (!ctx) { llama_model_free(model); return 0; }
    auto *l = new Llm();
    l->model = model;
    l->ctx = ctx;
    l->vocab = llama_model_get_vocab(model);
    LOGI("model loaded, n_ctx=%u", llama_n_ctx(ctx));
    return reinterpret_cast<jlong>(l);
}

JNIEXPORT void JNICALL
Java_nl_endless_translator_LlmLib_nativeFree(JNIEnv *, jobject, jlong h) {
    auto *l = reinterpret_cast<Llm *>(h);
    if (!l) return;
    llama_free(l->ctx);
    llama_model_free(l->model);
    delete l;
}

JNIEXPORT void JNICALL
Java_nl_endless_translator_LlmLib_nativeCancel(JNIEnv *, jobject, jlong h) {
    auto *l = reinterpret_cast<Llm *>(h);
    if (l) l->cancel = true;
}

/**
 * Generates an answer. `progress` (may be null) gets onProgress(byte[] textSoFar) every few
 * tokens; when it returns false generation stops. Returns the UTF-8 text, or "ERR:..." on error.
 */
JNIEXPORT jbyteArray JNICALL
Java_nl_endless_translator_LlmLib_nativeGenerate(JNIEnv *env, jobject, jlong h, jbyteArray jsystem,
                                                 jbyteArray juser, jint maxTokens, jfloat temperature,
                                                 jobject progress) {
    auto *l = reinterpret_cast<Llm *>(h);
    if (!l) return toBytes(env, "ERR:model not loaded");
    l->cancel = false;

    const std::string prompt = applyTemplate(l, fromJ(env, jsystem), fromJ(env, juser));
    const int32_t nCtx = (int32_t) llama_n_ctx(l->ctx);

    int32_t n = -llama_tokenize(l->vocab, prompt.c_str(), (int32_t) prompt.size(), nullptr, 0, true, true);
    if (n <= 0) return toBytes(env, "ERR:tokenize failed");
    std::vector<llama_token> toks(n);
    if (llama_tokenize(l->vocab, prompt.c_str(), (int32_t) prompt.size(), toks.data(), n, true, true) < 0)
        return toBytes(env, "ERR:tokenize failed");
    if (n + 16 >= nCtx) return toBytes(env, "ERR:text too long for the model");
    const int32_t budget = std::min<int32_t>(maxTokens, nCtx - n - 8);

    llama_memory_clear(llama_get_memory(l->ctx), true);

    llama_sampler *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(l->vocab), 64, 1.08f, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(1234));

    jmethodID onProgress = nullptr;
    if (progress) {
        jclass cls = env->GetObjectClass(progress);
        onProgress = env->GetMethodID(cls, "onProgress", "([B)Z");
    }

    std::string out;
    llama_batch batch = llama_batch_get_one(toks.data(), n);
    if (llama_decode(l->ctx, batch) != 0) { llama_sampler_free(smpl); return toBytes(env, "ERR:decode failed"); }

    char piece[256];
    llama_token tok;
    for (int i = 0; i < budget && !l->cancel; i++) {
        tok = llama_sampler_sample(smpl, l->ctx, -1);
        if (llama_vocab_is_eog(l->vocab, tok)) break;
        int32_t len = llama_token_to_piece(l->vocab, tok, piece, sizeof(piece), 0, false);
        if (len > 0) out.append(piece, len);
        if (onProgress && (i % 4 == 3)) {
            jbyteArray arr = toBytes(env, out);
            jboolean go = env->CallBooleanMethod(progress, onProgress, arr);
            env->DeleteLocalRef(arr);
            if (env->ExceptionCheck()) { env->ExceptionClear(); break; }
            if (!go) break;
        }
        batch = llama_batch_get_one(&tok, 1);
        if (llama_decode(l->ctx, batch) != 0) break;
    }
    llama_sampler_free(smpl);
    return toBytes(env, out);
}

} // extern "C"
