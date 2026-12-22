
#include <jni.h>
#include <string>
#include <mutex>
#include "voxnexus-mt.h"

static voxnexus_mt_context* g_ctx = nullptr;
static std::mutex g_mutex;

static std::string jstr(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* p = env->GetStringUTFChars(s, nullptr);
    std::string out = p ? p : "";
    if (p) env->ReleaseStringUTFChars(s, p);
    return out;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_womomo8_voxtranslator_MainActivity_nativeLoad(JNIEnv* env, jclass, jstring path) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_ctx) {
        voxnexus_mt_free(g_ctx);
        g_ctx = nullptr;
    }

    auto p = jstr(env, path);
    auto params = voxnexus_mt_default_params();

    params.n_threads = 2;
    params.n_threads_batch = 2;
    params.max_input_tokens = 256;
    params.max_output_tokens = 96;
    params.use_mmap = true;

    auto status = voxnexus_mt_init(p.c_str(), &params, &g_ctx);

    if (status != VOXNEXUS_MT_OK) {
        return env->NewStringUTF(voxnexus_mt_last_error());
    }

    return env->NewStringUTF("OK");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_womomo8_voxtranslator_MainActivity_nativeTranslate(JNIEnv* env, jclass, jstring input) {
    std::lock_guard<std::mutex> lock(g_mutex);

    if (!g_ctx) {
        return env->NewStringUTF("错误：请先导入并加载模型");
    }

    auto text = jstr(env, input);
    voxnexus_mt_result result{};

    auto status = voxnexus_mt_translate(
        g_ctx, text.c_str(), "en", "zh-Hans", &result
    );

    std::string out;

    if (status == VOXNEXUS_MT_OK && result.text) {
        out = result.text;

        out += "\n\n耗时：" + std::to_string((int)result.t_total_ms) +
               " ms；输入token：" + std::to_string(result.n_input_tokens) +
               "；输出token：" + std::to_string(result.n_output_tokens);

        if (result.truncated) {
            out += "（已达到测试版输出上限）";
        }
    } else {
        out = std::string("翻译失败：") + voxnexus_mt_last_error();
    }

    voxnexus_mt_result_free(&result);

    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_womomo8_voxtranslator_MainActivity_nativeClose(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);

    if (g_ctx) {
        voxnexus_mt_free(g_ctx);
        g_ctx = nullptr;
    }
}
