#include <jni.h>
#include <string>
#include <vector>
#include <mutex>
#include <algorithm>
#include "llama.cpp/include/llama.h"

static llama_model * g_model = nullptr;
static llama_context * g_ctx = nullptr;
static const llama_vocab * g_vocab = nullptr;
static std::mutex g_mutex;
static bool g_backend_ready = false;

static void release_model() {
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    g_vocab = nullptr;
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeLoad(
        JNIEnv * env, jobject,
        jstring j_path, jint context_size, jint threads) {
    std::lock_guard<std::mutex> lock(g_mutex);
    const char * path_chars = env->GetStringUTFChars(j_path, nullptr);
    if (!path_chars) return JNI_FALSE;
    std::string path(path_chars);
    env->ReleaseStringUTFChars(j_path, path_chars);

    release_model();
    if (!g_backend_ready) {
        llama_backend_init();
        g_backend_ready = true;
    }

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0; // CPU-first, stable baseline for this phone.
    g_model = llama_model_load_from_file(path.c_str(), model_params);
    if (!g_model) return JNI_FALSE;

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = static_cast<uint32_t>(std::clamp(context_size, 1024, 4096));
    ctx_params.n_batch = 256;
    ctx_params.n_ubatch = 128;
    ctx_params.n_threads = std::clamp(threads, 2, 6);
    ctx_params.n_threads_batch = std::clamp(threads, 2, 6);
    g_ctx = llama_init_from_model(g_model, ctx_params);
    if (!g_ctx) {
        release_model();
        return JNI_FALSE;
    }
    g_vocab = llama_model_get_vocab(g_model);
    return g_vocab ? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeGenerate(
        JNIEnv * env, jobject, jstring j_prompt, jint max_tokens) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx || !g_vocab) {
        return env->NewStringUTF("ERROR: Gemma model is not loaded.");
    }

    const char * prompt_chars = env->GetStringUTFChars(j_prompt, nullptr);
    if (!prompt_chars) return env->NewStringUTF("ERROR: prompt unavailable.");
    std::string prompt(prompt_chars);
    env->ReleaseStringUTFChars(j_prompt, prompt_chars);

    llama_memory_clear(llama_get_memory(g_ctx), true);

    // First call obtains required token count (negative on insufficient capacity).
    int32_t token_count = llama_tokenize(
        g_vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
        nullptr, 0, false, true);
    if (token_count >= 0) {
        return env->NewStringUTF("ERROR: unexpected tokenizer result.");
    }
    token_count = -token_count;
    if (token_count <= 0 || token_count >= static_cast<int32_t>(llama_n_ctx(g_ctx)) - 8) {
        return env->NewStringUTF("ERROR: prompt too long for the configured context.");
    }

    std::vector<llama_token> tokens(static_cast<size_t>(token_count));
    const int32_t actual = llama_tokenize(
        g_vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
        tokens.data(), token_count, false, true);
    if (actual < 0) return env->NewStringUTF("ERROR: tokenization failed.");

    llama_batch prompt_batch = llama_batch_get_one(tokens.data(), actual);
    if (llama_decode(g_ctx, prompt_batch) != 0) {
        return env->NewStringUTF("ERROR: prompt evaluation failed.");
    }

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * sampler = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.90f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.70f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string output;
    const int limit = std::clamp(max_tokens, 16, 384);
    for (int i = 0; i < limit; ++i) {
        const llama_token token = llama_sampler_sample(sampler, g_ctx, -1);
        if (llama_vocab_is_eog(g_vocab, token)) break;

        char piece[512];
        int32_t n = llama_token_to_piece(g_vocab, token, piece,
                                         static_cast<int32_t>(sizeof(piece)), 0, false);
        if (n < 0) {
            std::vector<char> larger(static_cast<size_t>(-n) + 1);
            n = llama_token_to_piece(g_vocab, token, larger.data(),
                                     static_cast<int32_t>(larger.size()), 0, false);
            if (n > 0) output.append(larger.data(), static_cast<size_t>(n));
        } else if (n > 0) {
            output.append(piece, static_cast<size_t>(n));
        }

        llama_token next = token;
        llama_batch batch = llama_batch_get_one(&next, 1);
        if (llama_decode(g_ctx, batch) != 0) break;
    }

    llama_sampler_free(sampler);
    return env->NewStringUTF(output.c_str());
}

extern "C"
JNIEXPORT void JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeUnload(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    release_model();
}
