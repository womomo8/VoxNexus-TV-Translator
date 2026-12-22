#include <jni.h>
#include <string>
#include <mutex>
#include <shared_mutex>
#include "voxnexus-mt.h"

static voxnexus_mt_context* g_ctx = nullptr;
static std::shared_mutex g_mutex;

static std::string jstr(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* p = env->GetStringUTFChars(s, nullptr);
    std::string out = p ? p : "";
    if (p) env->ReleaseStringUTFChars(s, p);
    return out;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_womomo8_voxtranslator_MainActivity_nativeLoad(
    JNIEnv* env, jclass, jstring path) {

    std::unique_lock<std::shared_mutex> lock(g_mutex);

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
        const char* err = voxnexus_mt_last_error();
        std::string message = err ? err : "未知模型加载错误";
        return env->NewStringUTF(message.c_str());
    }

    return env->NewStringUTF("OK");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_womomo8_voxtranslator_MainActivity_nativeTranslate(
    JNIEnv* env, jclass, jstring input) {

    std::shared_lock<std::shared_mutex> lock(g_mutex);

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

        out += "\n\n引擎耗时：" +
            std::to_string((int)result.t_total_ms) +
            " ms；输入 token：" +
            std::to_string(result.n_input_tokens) +
            "；输出 token：" +
            std::to_string(result.n_output_tokens);

        if (result.truncated) {
            out += "\n提示：已达到测试版输出长度上限。";
        }
    } else {
        const char* err = voxnexus_mt_last_error();
        out = "翻译失败，错误代码：" +
            std::to_string((int)status);

        if (status == VOXNEXUS_MT_ERROR_CANCELLED) {
            out += "\n翻译已取消。";
        } else if (status == VOXNEXUS_MT_ERROR_INFERENCE) {
            out += "\n推理失败，可能是内存不足或底层计算错误。";
        }

        if (err && *err) {
            out += "\n引擎信息：" + std::string(err);
        }
    }

    voxnexus_mt_result_free(&result);

    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_womomo8_voxtranslator_MainActivity_nativeCancel(
    JNIEnv*, jclass) {

    // 共享锁不会阻止正在翻译的线程持有共享锁。
    // 因此可以在另一个线程通知引擎取消。
    std::shared_lock<std::shared_mutex> lock(g_mutex);

    if (g_ctx) {
        voxnexus_mt_cancel(g_ctx);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_womomo8_voxtranslator_MainActivity_nativeClose(
    JNIEnv*, jclass) {

    // 独占锁会等待翻译和取消操作结束，再释放模型。
    std::unique_lock<std::shared_mutex> lock(g_mutex);

    if (g_ctx) {
        voxnexus_mt_free(g_ctx);
        g_ctx = nullptr;
    }
}
