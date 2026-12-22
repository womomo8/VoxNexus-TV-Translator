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

struct ProgressData {
    JNIEnv* env;
    jobject target;
    jmethodID method;
    bool java_error = false;
};

static bool progress_callback(const char* partial, void* user_data) {
    auto* data = static_cast<ProgressData*>(user_data);
    if (!data || !data->env || !data->target || !data->method || !partial) {
        return false;
    }

    jstring value = data->env->NewStringUTF(partial);
    if (!value || data->env->ExceptionCheck()) {
        if (data->env->ExceptionCheck()) data->env->ExceptionClear();
        data->java_error = true;
        return false;
    }

    data->env->CallVoidMethod(data->target, data->method, value);
    data->env->DeleteLocalRef(value);

    if (data->env->ExceptionCheck()) {
        data->env->ExceptionClear();
        data->java_error = true;
        return false;
    }
    return true;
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
    JNIEnv* env, jclass, jstring input, jobject callback_target) {

    std::shared_lock<std::shared_mutex> lock(g_mutex);

    if (!g_ctx) {
        return env->NewStringUTF("错误：请先导入并加载模型");
    }

    if (!callback_target) {
        return env->NewStringUTF("错误：翻译进度回调对象为空");
    }

    jclass target_class = env->GetObjectClass(callback_target);
    if (!target_class || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return env->NewStringUTF("错误：无法取得进度回调类");
    }

    jmethodID callback_method = env->GetMethodID(
        target_class, "onNativeProgress", "(Ljava/lang/String;)V"
    );
    env->DeleteLocalRef(target_class);

    if (!callback_method || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return env->NewStringUTF("错误：找不到 onNativeProgress 回调方法");
    }

    auto text = jstr(env, input);
    voxnexus_mt_result result{};
    ProgressData progress{env, callback_target, callback_method, false};

    auto status = voxnexus_mt_translate_stream(
        g_ctx, text.c_str(), "en", "zh-Hans",
        progress_callback, &progress, &result
    );

    std::string out;

    if (status == VOXNEXUS_MT_OK && result.text) {
        out = result.text;
        out += "\n\n引擎耗时明细：";
        out += "\n输入处理/编码：" + std::to_string((int)result.t_encode_ms) + " ms";
        out += "\n首个译文 token：" + std::to_string((int)result.t_first_token_ms) + " ms";
        out += "\n后续生成：" + std::to_string((int)result.t_decode_ms) + " ms";
        out += "\n引擎总耗时：" + std::to_string((int)result.t_total_ms) + " ms";
        out += "\n输入 token：" + std::to_string(result.n_input_tokens);
        out += "\n输出 token：" + std::to_string(result.n_output_tokens);

        if (result.truncated) {
            out += "\n提示：已达到测试版输出长度上限。";
        }
    } else {
        const char* err = voxnexus_mt_last_error();
        out = "翻译失败，错误代码：" + std::to_string((int)status);

        if (status == VOXNEXUS_MT_ERROR_CANCELLED) {
            out += "\n翻译已取消。";
        } else if (status == VOXNEXUS_MT_ERROR_INFERENCE) {
            out += "\n推理失败，可能是内存不足或底层计算错误。";
        }

        if (progress.java_error) {
            out += "\n进度回调发生 Java 异常，已停止回调。";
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

    std::shared_lock<std::shared_mutex> lock(g_mutex);
    if (g_ctx) voxnexus_mt_cancel(g_ctx);
}

extern "C" JNIEXPORT void JNICALL
Java_com_womomo8_voxtranslator_MainActivity_nativeClose(
    JNIEnv*, jclass) {

    std::unique_lock<std::shared_mutex> lock(g_mutex);
    if (g_ctx) {
        voxnexus_mt_free(g_ctx);
        g_ctx = nullptr;
    }
}
