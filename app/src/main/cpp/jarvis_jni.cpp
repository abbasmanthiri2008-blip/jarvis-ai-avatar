#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <mutex>
#include <atomic>
#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <exception>
#include <unistd.h>
#include "llama.cpp/include/llama.h"

#define JARVIS_LOG_TAG "JARVIS_AI_DEBUG"
#define JLOGI(...) __android_log_print(ANDROID_LOG_INFO,  JARVIS_LOG_TAG, __VA_ARGS__)
#define JLOGW(...) __android_log_print(ANDROID_LOG_WARN,  JARVIS_LOG_TAG, __VA_ARGS__)
#define JLOGE(...) __android_log_print(ANDROID_LOG_ERROR, JARVIS_LOG_TAG, __VA_ARGS__)

static llama_model * g_model = nullptr;
static llama_context * g_ctx = nullptr;
static const llama_vocab * g_vocab = nullptr;
static std::mutex g_mutex;
static std::mutex g_err_mutex;
static std::atomic<bool> g_cancel{false};
static bool g_backend_ready = false;
static bool g_gpu_active = false;
static bool g_kv_q8_active = false;
static int32_t g_active_threads = 0;
static std::string g_last_error;

static void set_last_error(const std::string & err) {
    std::lock_guard<std::mutex> lock(g_err_mutex);
    g_last_error = err;
}

static std::string get_last_error() {
    std::lock_guard<std::mutex> lock(g_err_mutex);
    return g_last_error;
}

static void jarvis_llama_log_cb(ggml_log_level level, const char * text, void *) {
    if (!text) return;
    if (level == GGML_LOG_LEVEL_ERROR) {
        JLOGE("llama.cpp: %s", text);
    } else if (level == GGML_LOG_LEVEL_WARN) {
        JLOGW("llama.cpp: %s", text);
    }
}

static bool jarvis_abort_cb(void * data) {
    return static_cast<std::atomic<bool> *>(data)->load(std::memory_order_relaxed);
}

static bool validate_gguf_header(const std::string & path, std::string & error_out) {
    FILE * f = std::fopen(path.c_str(), "rb");
    if (!f) {
        error_out = "GGUF file cannot be opened (missing or permission denied).";
        return false;
    }
    char magic[4] = {0, 0, 0, 0};
    const size_t n = std::fread(magic, 1, 4, f);
    std::fseek(f, 0, SEEK_END);
    const long size = std::ftell(f);
    std::fclose(f);
    if (size < 24) {
        error_out = "GGUF file is empty or truncated.";
        return false;
    }
    if (n != 4 || std::memcmp(magic, "GGUF", 4) != 0) {
        error_out = "Invalid GGUF file header (expected 'GGUF' magic bytes).";
        return false;
    }
    return true;
}

static void release_model() {
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    g_vocab = nullptr;
    g_gpu_active = false;
    g_kv_q8_active = false;
    g_active_threads = 0;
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

// Match official llama.cpp Android guidance: reserve headroom for OS & UI threads
// to prevent efficiency-core stalls and severe thermal throttling on big.LITTLE SoCs.
static int32_t compute_safe_threads(jint requested) {
    const long online = sysconf(_SC_NPROCESSORS_ONLN);
    const int32_t hw_cap = (online > 2) ? static_cast<int32_t>(std::min<long>(4, online - 2)) : 2;
    if (requested <= 0) return hw_cap;
    return std::clamp(static_cast<int32_t>(requested), 2, hw_cap);
}

static llama_context * init_optimized_context(
        llama_model * model,
        uint32_t n_ctx,
        int32_t n_threads,
        bool & used_q8_kv) {
    // Match PocketPal AI / llama.rn mobile CPU defaults: F16 KV + AUTO Flash Attention.
    // Benchmarked 4x faster context init (158ms vs 641ms) and faster prompt eval on Dolphin 3.0 3B CPU.
    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = n_ctx;
    ctx_params.n_batch = 512;
    ctx_params.n_ubatch = 512;
    ctx_params.n_threads = n_threads;
    ctx_params.n_threads_batch = n_threads;
    ctx_params.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
    ctx_params.abort_callback = jarvis_abort_cb;
    ctx_params.abort_callback_data = &g_cancel;

    llama_context * ctx = llama_init_from_model(model, ctx_params);
    if (ctx) {
        used_q8_kv = false;
        return ctx;
    }

    // Fallback: explicit Q8_0 KV + FlashAttn if F16 KV exceeds tight device RAM
    JLOGW("F16 KV + AutoFA context init failed, retrying Q8_0 KV + FlashAttn");
    llama_context_params fallback = llama_context_default_params();
    fallback.n_ctx = n_ctx;
    fallback.n_batch = 512;
    fallback.n_ubatch = 512;
    fallback.n_threads = n_threads;
    fallback.n_threads_batch = n_threads;
    fallback.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;
    fallback.type_k = GGML_TYPE_Q8_0;
    fallback.type_v = GGML_TYPE_Q8_0;
    fallback.abort_callback = jarvis_abort_cb;
    fallback.abort_callback_data = &g_cancel;
    used_q8_kv = true;
    return llama_init_from_model(model, fallback);
}

static llama_model * load_model_with_fallbacks(const std::string & path, bool & gpu_used) {
    const bool gpu_available = llama_supports_gpu_offload();
    llama_model_params mp = llama_model_default_params();
    mp.load_mode = LLAMA_LOAD_MODE_MMAP;
    mp.n_gpu_layers = gpu_available ? -1 : 0;

    llama_model * model = llama_model_load_from_file(path.c_str(), mp);
    if (model) {
        gpu_used = gpu_available;
        return model;
    }

    if (gpu_available) {
        JLOGW("GPU offload model load failed; retrying CPU mmap");
        mp.n_gpu_layers = 0;
        model = llama_model_load_from_file(path.c_str(), mp);
        if (model) {
            gpu_used = false;
            return model;
        }
    }

    // Final fallback: non-mmap load for Android filesystems that reject mmap on large files
    JLOGW("mmap model load failed; retrying LLAMA_LOAD_MODE_NONE on CPU");
    mp.load_mode = LLAMA_LOAD_MODE_NONE;
    mp.n_gpu_layers = 0;
    model = llama_model_load_from_file(path.c_str(), mp);
    gpu_used = false;
    return model;
}

static void notify_first_token(JNIEnv * env, jobject thiz) {
    if (!env || !thiz) return;
    jclass cls = env->GetObjectClass(thiz);
    if (!cls) return;
    jmethodID mid = env->GetMethodID(cls, "onNativeFirstToken", "()V");
    if (mid) {
        env->CallVoidMethod(thiz, mid);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
    } else if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }
    env->DeleteLocalRef(cls);
}

static void notify_token(JNIEnv * env, jobject thiz, jmethodID mid, const char * data, size_t len) {
    if (!env || !thiz || !mid || !data || len == 0) return;
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(len));
    if (!arr) return;
    env->SetByteArrayRegion(arr, 0, static_cast<jsize>(len), reinterpret_cast<const jbyte *>(data));
    env->CallVoidMethod(thiz, mid, arr);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }
    env->DeleteLocalRef(arr);
}

static bool is_special_stop_piece(const std::string & s) {
    return s == "<|im_end|>" ||
           s == "<|im_start|>" ||
           s == "<|eot_id|>" ||
           s == "<end_of_turn>" ||
           s == "<start_of_turn>" ||
           s == "<|endoftext|>" ||
           s == "<|end_of_text|>" ||
           s == "<|end|>" ||
           s == "<|user|>" ||
           s == "<｜end▁of▁sentence｜>" ||
           s == "<｜User｜>" ||
           s == "</s>";
}

extern "C"
JNIEXPORT void JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeCancel(JNIEnv *, jobject) {
    g_cancel.store(true, std::memory_order_relaxed);
    JLOGI("nativeCancel requested — abort_callback signalled");
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeLastError(JNIEnv * env, jobject) {
    const std::string err = get_last_error();
    return env->NewStringUTF(err.c_str());
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeSupportsGpuOffload(JNIEnv *, jobject) {
    return llama_supports_gpu_offload() ? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeAccelerationInfo(JNIEnv * env, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    const bool has_gpu_backend = llama_supports_gpu_offload();
    std::string info;
    if (g_model) {
        info = g_gpu_active ? "GPU Offload Active (all layers)" : "CPU ARM64 NEON + Llamafile";
        if (!g_gpu_active && !has_gpu_backend) {
            info += " • GPU backend off in <100MB APK";
        }
        info += g_kv_q8_active ? " • KV Q8_0 + FlashAttn" : " • KV F16 + AutoFA";
        info += " • " + std::to_string(g_active_threads) + "T cap";
    } else {
        info = has_gpu_backend
            ? "GPU Offload Ready (Vulkan backend compiled)"
            : "CPU ARM64 NEON + Llamafile (GPU off in <100MB APK)";
    }
    return env->NewStringUTF(info.c_str());
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeLoad(
        JNIEnv * env, jobject,
        jstring j_path, jint context_size, jint threads) {
    try {
        g_cancel.store(true, std::memory_order_relaxed);
        std::lock_guard<std::mutex> lock(g_mutex);
        g_cancel.store(false, std::memory_order_relaxed);
        set_last_error("");

        if (!j_path) {
            set_last_error("Model path is null.");
            JLOGE("nativeLoad failed: null path");
            return JNI_FALSE;
        }
        const char * path_chars = env->GetStringUTFChars(j_path, nullptr);
        if (!path_chars) {
            set_last_error("Failed to read model path string.");
            return JNI_FALSE;
        }
        std::string path(path_chars);
        env->ReleaseStringUTFChars(j_path, path_chars);

        JLOGI("Model loading started: path=%s ctx=%d threads=%d", path.c_str(), context_size, threads);
        const auto t0 = std::chrono::steady_clock::now();

        std::string header_err;
        if (!validate_gguf_header(path, header_err)) {
            set_last_error(header_err);
            JLOGE("GGUF validation failed: %s", header_err.c_str());
            return JNI_FALSE;
        }

        release_model();
        if (!g_backend_ready) {
            llama_log_set(jarvis_llama_log_cb, nullptr);
            llama_backend_init();
            g_backend_ready = true;
            JLOGI("llama_backend_init completed (gpu_support=%d)", llama_supports_gpu_offload() ? 1 : 0);
        }

        bool gpu_used = false;
        g_model = load_model_with_fallbacks(path, gpu_used);
        if (!g_model) {
            set_last_error("llama.cpp could not load GGUF model (corrupt, unsupported arch, or low RAM).");
            JLOGE("llama_model_load_from_file returned null for %s", path.c_str());
            return JNI_FALSE;
        }

        const uint32_t n_ctx = static_cast<uint32_t>(std::clamp(context_size, 1024, 4096));
        const int32_t safe_threads = compute_safe_threads(threads);
        bool used_q8 = false;
        g_ctx = init_optimized_context(g_model, n_ctx, safe_threads, used_q8);
        if (!g_ctx && gpu_used) {
            JLOGW("GPU context init failed; retrying full CPU path");
            llama_model_free(g_model);
            llama_model_params mp = llama_model_default_params();
            mp.load_mode = LLAMA_LOAD_MODE_MMAP;
            mp.n_gpu_layers = 0;
            g_model = llama_model_load_from_file(path.c_str(), mp);
            gpu_used = false;
            if (g_model) {
                g_ctx = init_optimized_context(g_model, n_ctx, safe_threads, used_q8);
            }
        }
        if (!g_ctx) {
            release_model();
            set_last_error("Could not allocate llama context (likely out of RAM for n_ctx=" + std::to_string(n_ctx) + ").");
            JLOGE("llama_init_from_model returned null (n_ctx=%u, threads=%d)", n_ctx, safe_threads);
            return JNI_FALSE;
        }

        g_vocab = llama_model_get_vocab(g_model);
        if (!g_vocab) {
            release_model();
            set_last_error("Model vocabulary unavailable.");
            JLOGE("llama_model_get_vocab returned null");
            return JNI_FALSE;
        }

        g_gpu_active = gpu_used;
        g_kv_q8_active = used_q8;
        g_active_threads = safe_threads;

        const auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - t0).count();
        JLOGI("Model loading completed in %lldms (gpu=%d q8_kv=%d threads=%d n_ctx=%u)",
              static_cast<long long>(ms), gpu_used ? 1 : 0, used_q8 ? 1 : 0, safe_threads, n_ctx);
        return JNI_TRUE;
    } catch (const std::exception & e) {
        release_model();
        set_last_error(std::string("Native load exception: ") + e.what());
        JLOGE("nativeLoad exception: %s", e.what());
        return JNI_FALSE;
    } catch (...) {
        release_model();
        set_last_error("Unknown native exception while loading GGUF model.");
        JLOGE("nativeLoad unknown exception");
        return JNI_FALSE;
    }
}

extern "C"
JNIEXPORT jbyteArray JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeGenerateBytes(
        JNIEnv * env, jobject thiz, jbyteArray j_prompt_utf8, jint max_tokens) {
    try {
        g_cancel.store(false, std::memory_order_relaxed);
        std::lock_guard<std::mutex> lock(g_mutex);
        set_last_error("");

        if (!g_model || !g_ctx || !g_vocab) {
            set_last_error("Local model is not loaded.");
            return to_jbyte_array(env, "ERROR: AI model not installed. Please download or import a GGUF model.");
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

        const auto t_start = std::chrono::steady_clock::now();
        JLOGI("Inference started (prompt_bytes=%d, max_tokens=%d)", static_cast<int>(p_len), max_tokens);

        if (auto * mem = llama_get_memory(g_ctx)) {
            llama_memory_clear(mem, true);
        }
        // Re-ensure abort callback points at g_cancel before every evaluation
        llama_set_abort_callback(g_ctx, jarvis_abort_cb, &g_cancel);

        int32_t token_count = llama_tokenize(
            g_vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
            nullptr, 0, false, true);
        if (token_count >= 0) {
            return to_jbyte_array(env, "ERROR: unexpected tokenizer result (" + std::to_string(token_count) + ").");
        }
        token_count = -token_count;

        const int32_t n_ctx = static_cast<int32_t>(llama_n_ctx(g_ctx));
        const int32_t n_batch = static_cast<int32_t>(llama_n_batch(g_ctx));
        if (token_count <= 0 || token_count >= n_ctx - 16) {
            JLOGE("Prompt too long: %d tokens (n_ctx=%d)", token_count, n_ctx);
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
            return to_jbyte_array(env, "ERROR: tokenization failed (rc=" + std::to_string(actual) + ").");
        }
        if (actual > token_count) actual = token_count;

        llama_batch_ext * batch = llama_batch_ext_init(g_ctx);
        if (!batch) {
            return to_jbyte_array(env, "ERROR: could not allocate llama batch.");
        }

        const int32_t chunk_size = std::max<int32_t>(1, std::min<int32_t>(256, n_batch));
        llama_pos n_pos = 0;
        for (int32_t offset = 0; offset < actual; offset += chunk_size) {
            if (g_cancel.load(std::memory_order_relaxed)) {
                llama_batch_ext_free(batch);
                JLOGI("Inference cancelled during prompt eval");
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
            if (g_cancel.load(std::memory_order_relaxed)) {
                llama_batch_ext_free(batch);
                JLOGI("Inference aborted mid-prompt-eval");
                return to_jbyte_array(env, "ERROR: Generation stopped.");
            }
            if (rc != 0) {
                llama_batch_ext_free(batch);
                JLOGE("prompt evaluation failed rc=%d tokens=%d pos=%d n_ctx=%d n_batch=%d",
                      rc, actual, n_pos, n_ctx, n_batch);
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
        // Baseline settings: repeat_penalty=1.1, top_k=40, top_p=0.9, temp=0.6
        llama_sampler_chain_add(sampler, llama_sampler_init_penalties(llama_vocab_n_tokens(g_vocab), 64, 1.10f, 0.0f, 0.0f));
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.90f, 1));
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.60f));
        const uint32_t seed = static_cast<uint32_t>(
            std::chrono::steady_clock::now().time_since_epoch().count() & 0xFFFFFFFFu);
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(seed));
        JLOGI("Sampler config: temp=0.60 top_p=0.90 top_k=40 repeat_penalty=1.10 max_tokens=%d seed=%u", max_tokens, seed);

        jclass thiz_cls = thiz ? env->GetObjectClass(thiz) : nullptr;
        jmethodID token_mid = thiz_cls ? env->GetMethodID(thiz_cls, "onNativeToken", "([B)V") : nullptr;
        if (!token_mid && env->ExceptionCheck()) env->ExceptionClear();

        std::string output;
        const int limit = std::clamp(max_tokens, 16, 512);
        int generated_tokens = 0;
        bool first_token_logged = false;
        bool decode_error = false;
        const char * stop_reason = "max_tokens";
        const auto t_gen_start = std::chrono::steady_clock::now();
        const auto pp_ms = std::chrono::duration_cast<std::chrono::milliseconds>(t_gen_start - t_start).count();
        JLOGI("Prompt eval completed in %lldms (tokens=%d)", static_cast<long long>(pp_ms), actual);

        for (int i = 0; i < limit; ++i) {
            if (g_cancel.load(std::memory_order_relaxed)) { stop_reason = "cancelled"; break; }
            if (n_pos >= n_ctx - 2) { stop_reason = "ctx_full"; break; }
            const llama_token token = llama_sampler_sample(sampler, g_ctx, -1);
            if (token == LLAMA_TOKEN_NULL) {
                decode_error = true;
                stop_reason = "null_token";
                JLOGE("llama_sampler_sample returned LLAMA_TOKEN_NULL at step %d", i);
                break;
            }
            if (!first_token_logged) {
                const auto ttf_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
                    std::chrono::steady_clock::now() - t_start).count();
                JLOGI("First token generated (ttf=%lldms, token_id=%d)", static_cast<long long>(ttf_ms), token);
                first_token_logged = true;
                notify_first_token(env, thiz);
            }

            // Check special token text explicitly so ChatML <|im_end|> / <|eot_id|> / <end_of_turn>
            // always terminate immediately even if a GGUF omits an EOG flag.
            char sp_buf[64];
            const int32_t sp_n = llama_token_to_piece(g_vocab, token, sp_buf, sizeof(sp_buf), 0, true);
            if (sp_n > 0 && is_special_stop_piece(std::string(sp_buf, static_cast<size_t>(sp_n)))) {
                stop_reason = "stop_tag";
                break;
            }
            if (llama_vocab_is_eog(g_vocab, token)) { stop_reason = "eog"; break; }

            char piece[512];
            int32_t n = llama_token_to_piece(g_vocab, token, piece,
                                             static_cast<int32_t>(sizeof(piece)), 0, false);
            if (n < 0) {
                std::vector<char> larger(static_cast<size_t>(-n) + 1);
                n = llama_token_to_piece(g_vocab, token, larger.data(),
                                         static_cast<int32_t>(larger.size()), 0, false);
                if (n > 0) {
                    output.append(larger.data(), static_cast<size_t>(n));
                    notify_token(env, thiz, token_mid, larger.data(), static_cast<size_t>(n));
                }
            } else if (n > 0) {
                output.append(piece, static_cast<size_t>(n));
                notify_token(env, thiz, token_mid, piece, static_cast<size_t>(n));
            }
            generated_tokens++;

            llama_token next = token;
            if (!fill_batch_tokens(batch, &next, 1, n_pos, true)) {
                decode_error = true;
                stop_reason = "batch_error";
                break;
            }
            const int32_t step_rc = llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
            if (step_rc != 0) {
                if (!g_cancel.load(std::memory_order_relaxed)) {
                    decode_error = true;
                    stop_reason = "decode_error";
                    JLOGE("llama_process decode step failed rc=%d at pos=%d", step_rc, n_pos);
                } else {
                    stop_reason = "cancelled";
                }
                break;
            }
            n_pos += 1;
        }

        if (thiz_cls) env->DeleteLocalRef(thiz_cls);
        llama_sampler_free(sampler);
        llama_batch_ext_free(batch);

        const auto total_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - t_start).count();
        const auto tg_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - t_gen_start).count();
        const double tps = (tg_ms > 0) ? (generated_tokens * 1000.0 / tg_ms) : 0.0;
        JLOGI("Generation completed in %lldms (pp=%lldms, tg=%lldms, tokens=%d, %.1f tok/s, stop=%s, bytes=%zu)",
              static_cast<long long>(total_ms), static_cast<long long>(pp_ms), static_cast<long long>(tg_ms),
              generated_tokens, tps, stop_reason, output.size());

        if (output.empty()) {
            if (g_cancel.load(std::memory_order_relaxed)) {
                return to_jbyte_array(env, "ERROR: Generation stopped.");
            }
            if (decode_error) {
                return to_jbyte_array(env, "ERROR: Native decode failed during generation.");
            }
            return to_jbyte_array(env, "ERROR: Model returned an empty response.");
        }
        return to_jbyte_array(env, output);
    } catch (const std::exception & e) {
        set_last_error(std::string("Native generate exception: ") + e.what());
        JLOGE("nativeGenerateBytes exception: %s", e.what());
        return to_jbyte_array(env, std::string("ERROR: Native generation error: ") + e.what());
    } catch (...) {
        set_last_error("Unknown native exception during generation.");
        JLOGE("nativeGenerateBytes unknown exception");
        return to_jbyte_array(env, "ERROR: Unknown native generation error.");
    }
}

extern "C"
JNIEXPORT void JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeResetContext(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_ctx) {
        if (auto * mem = llama_get_memory(g_ctx)) {
            llama_memory_clear(mem, true);
            JLOGI("KV context memory cleared for new chat");
        }
    }
}

extern "C"
JNIEXPORT void JNICALL
Java_com_kvt_jarvis_ai_LlamaEngine_nativeUnload(JNIEnv *, jobject) {
    g_cancel.store(true, std::memory_order_relaxed);
    std::lock_guard<std::mutex> lock(g_mutex);
    release_model();
    set_last_error("");
    JLOGI("Model unloaded cleanly");
}
