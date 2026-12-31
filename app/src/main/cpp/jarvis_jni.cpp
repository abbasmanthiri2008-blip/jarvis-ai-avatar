#include <jni.h>
#include <string>
#include <vector>
#include <mutex>
#include <atomic>
#include <algorithm>
#include "llama.cpp/include/llama.h"

static llama_model * g_model = nullptr;
static llama_context * g_ctx = nullptr;
static const llama_vocab * g_vocab = nullptr;
static std::mutex g_mutex;
static std::atomic<bool> g_cancel{false};
static bool g_backend_ready = false;

static void release_model() {
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    g_vocab = nullptr;
}

static jbyteArray to_jbyte_array(JNIEnv * env, const std::string & s) {
    const jsize len = static_cast<jsize>(s.size());
    jbyteArray arr = env->NewByteArray(len);
    if (!arr) return nullptr;
    if (len > 0) {
        env->SetByteArrayRegion(arr, 0, len, reinterpret_cast<const jbyte *>(s.data()));
    }
    return arr;
}

static bool fill_batch_tokens(
        llama_batch_ext * batch,
        const llama_token * tokens,
        int32_t n_tokens,
        llama_pos pos_0,
        bool output_last) {
    if (!batch || !tokens || n_tokens <= 0) return false;
    llama_batch_ext_clear(batch);
    int32_t last_idx = -1;
    for (int32_t i = 0; i < n_tokens; ++i) {
        const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (idx < 0) return false;
        const llama_pos pos = pos_0 + i;
        if (!llama_batch_ext_set_pos(batch, idx, &pos)) return false;
        last_idx = idx;
    }
    if (output_last && last_idx >= 0) {
        if (!llama_batch_ext_set_output_logits(batch, last_idx, true)) return false;
    }
    return true;
}

extern "C"
JNIEXPORT void JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeCancel(JNIEnv *, jobject) {
    g_cancel.store(true);
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeLoad(
        JNIEnv * env, jobject,
        jstring j_path, jint context_size, jint threads) {
    g_cancel.store(true);
    std::lock_guard<std::mutex> lock(g_mutex);
    g_cancel.store(false);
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
    model_params.n_gpu_layers = 0;
    g_model = llama_model_load_from_file(path.c_str(), model_params);
    if (!g_model) return JNI_FALSE;

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = static_cast<uint32_t>(std::clamp(context_size, 1024, 4096));
    ctx_params.n_batch = 512;
    ctx_params.n_ubatch = 256;
    const int32_t clamped_threads = std::clamp(threads, 2, 6);
    ctx_params.n_threads = clamped_threads;
    ctx_params.n_threads_batch = clamped_threads;
    g_ctx = llama_init_from_model(g_model, ctx_params);
    if (!g_ctx) {
        release_model();
        return JNI_FALSE;
    }
    g_vocab = llama_model_get_vocab(g_model);
    return g_vocab ? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT jbyteArray JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeGenerateBytes(
        JNIEnv * env, jobject, jbyteArray j_prompt_utf8, jint max_tokens) {
    g_cancel.store(false);
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx || !g_vocab) {
        return to_jbyte_array(env, "ERROR: Local model is not loaded.");
    }
    if (!j_prompt_utf8) {
        return to_jbyte_array(env, "ERROR: prompt unavailable.");
    }

    const jsize p_len = env->GetArrayLength(j_prompt_utf8);
    if (p_len <= 0) {
        return to_jbyte_array(env, "ERROR: prompt is empty.");
    }
    std::string prompt(static_cast<size_t>(p_len), '\0');
    env->GetByteArrayRegion(j_prompt_utf8, 0, p_len, reinterpret_cast<jbyte *>(prompt.data()));

    if (auto * mem = llama_get_memory(g_ctx)) {
        llama_memory_clear(mem, true);
    }

    int32_t token_count = llama_tokenize(
        g_vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
        nullptr, 0, false, true);
    if (token_count >= 0) {
        return to_jbyte_array(env, "ERROR: unexpected tokenizer result.");
    }
    token_count = -token_count;

    const int32_t n_ctx = static_cast<int32_t>(llama_n_ctx(g_ctx));
    const int32_t n_batch = static_cast<int32_t>(llama_n_batch(g_ctx));
    if (token_count <= 0 || token_count >= n_ctx - 16) {
        return to_jbyte_array(
            env,
            "ERROR: prompt too long (" + std::to_string(token_count) +
            " tokens, max " + std::to_string(n_ctx - 16) + "). Clear chat or increase context.");
    }

    std::vector<llama_token> tokens(static_cast<size_t>(token_count));
    int32_t actual = llama_tokenize(
        g_vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
        tokens.data(), token_count, false, true);
    if (actual <= 0) {
        return to_jbyte_array(env, "ERROR: tokenization failed.");
    }
    if (actual > token_count) actual = token_count;

    llama_batch_ext * batch = llama_batch_ext_init(g_ctx);
    if (!batch) {
        return to_jbyte_array(env, "ERROR: could not allocate llama batch.");
    }

    const int32_t chunk_size = std::max<int32_t>(1, std::min<int32_t>(256, n_batch));
    llama_pos n_pos = 0;
    for (int32_t offset = 0; offset < actual; offset += chunk_size) {
        if (g_cancel.load()) {
            llama_batch_ext_free(batch);
            return to_jbyte_array(env, "ERROR: Generation stopped.");
        }
        const int32_t n = std::min(chunk_size, actual - offset);
        const bool is_last_chunk = (offset + n == actual);
        if (!fill_batch_tokens(batch, tokens.data() + offset, n, n_pos, is_last_chunk)) {
            llama_batch_ext_free(batch);
            return to_jbyte_array(
                env,
                "ERROR: failed building prompt batch (offset=" + std::to_string(offset) +
                ", n=" + std::to_string(n) + ", total=" + std::to_string(actual) + ").");
        }
        const int32_t rc = llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (rc != 0) {
            llama_batch_ext_free(batch);
            return to_jbyte_array(
                env,
                "ERROR: prompt evaluation failed (rc=" + std::to_string(rc) +
                ", tokens=" + std::to_string(actual) +
                ", pos=" + std::to_string(n_pos) +
                ", n_ctx=" + std::to_string(n_ctx) +
                ", n_batch=" + std::to_string(n_batch) + ").");
        }
        n_pos += n;
    }

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * sampler = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(16));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.85f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.25f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string output;
    const int limit = std::clamp(max_tokens, 16, 256);
    for (int i = 0; i < limit; ++i) {
        if (g_cancel.load()) break;
        if (n_pos >= n_ctx - 2) break;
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

        // Fast Iron Man early-exit: once we have a complete sentence after 20+ tokens on newline, stop cleanly
        if (i >= 24 && output.find('\n') != std::string::npos &&
            (output.find('.') != std::string::npos || output.find('!') != std::string::npos || output.find('?') != std::string::npos)) {
            break;
        }

        llama_token next = token;
        if (!fill_batch_tokens(batch, &next, 1, n_pos, true)) break;
        if (llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) break;
        n_pos += 1;
    }

    llama_sampler_free(sampler);
    llama_batch_ext_free(batch);
    if (output.empty() && g_cancel.load()) {
        return to_jbyte_array(env, "ERROR: Generation stopped.");
    }
    return to_jbyte_array(env, output);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeUnload(JNIEnv *, jobject) {
    g_cancel.store(true);
    std::lock_guard<std::mutex> lock(g_mutex);
    release_model();
}
