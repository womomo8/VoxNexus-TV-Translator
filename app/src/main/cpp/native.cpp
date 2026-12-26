#include <jni.h>

#include <algorithm>
#include <chrono>
#include <cstddef>
#include <string>

#include <mutex>
#include <shared_mutex>

#include "voxnexus-mt.h"

static voxnexus_mt_context* g_ctx = nullptr;
static std::shared_mutex g_mutex;

using SteadyClock = std::chrono::steady_clock;

static double elapsed_ms(SteadyClock::time_point start) {
    return std::chrono::duration<double, std::milli>(
        SteadyClock::now() - start
    ).count();
}

static std::string jstr(JNIEnv* env, jstring s) {
    if (!s) return {};

    const char* p = env->GetStringUTFChars(s, nullptr);

    std::string out = p ? p : "";

    if (p) {
        env->ReleaseStringUTFChars(s, p);
    }

    return out;
}

// Count UTF-8 characters, not bytes.
static size_t utf8_character_count(const std::string& text) {
    size_t count = 0;

    for (unsigned char c : text) {
        if ((c & 0xC0) != 0x80) {
            ++count;
        }
    }

    return count;
}

struct ProgressData {
    JNIEnv* env = nullptr;
    jobject target = nullptr;
    jmethodID method = nullptr;

    bool java_error = false;

    SteadyClock::time_point started;

    int callback_count = 0;

    double first_callback_ms = 0.0;
    double last_callback_ms = 0.0;

    std::string last_partial;
};

static bool progress_callback(
    const char* partial,
    void* user_data
) {
    auto* data = static_cast<ProgressData*>(user_data);

    if (!data ||
        !data->env ||
        !data->target ||
        !data->method ||
        !partial) {
        return false;
    }

    const double now_ms = elapsed_ms(data->started);

    ++data->callback_count;

    if (data->callback_count == 1) {
        data->first_callback_ms = now_ms;
    }

    data->last_callback_ms = now_ms;
    data->last_partial = partial;

    jstring value = data->env->NewStringUTF(partial);

    if (!value || data->env->ExceptionCheck()) {
        if (data->env->ExceptionCheck()) {
            data->env->ExceptionClear();
        }

        data->java_error = true;
        return false;
    }

    data->env->CallVoidMethod(
        data->target,
        data->method,
        value
    );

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
    JNIEnv* env,
    jclass,
    jstring path
) {
    std::unique_lock<std::shared_mutex> lock(g_mutex);

    if (g_ctx) {
        voxnexus_mt_free(g_ctx);
        g_ctx = nullptr;
    }

    const std::string model_path = jstr(env, path);

    // Use settings suitable for the 2GB Android TV box.
    auto params = voxnexus_mt_default_params();

    params.n_threads = 0;
    params.n_threads_batch = 0;

    params.max_input_tokens = 256;
    params.max_output_tokens = 256;

    params.use_mmap = true;

    const auto status = voxnexus_mt_init(
        model_path.c_str(),
        &params,
        &g_ctx
    );

    if (status != VOXNEXUS_MT_OK) {
        const char* err = voxnexus_mt_last_error();

        std::string message =
            err ? err : "未知模型加载错误";

        return env->NewStringUTF(message.c_str());
    }

    return env->NewStringUTF("OK");
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_womomo8_voxtranslator_MainActivity_nativeGetLanguages(
    JNIEnv* env,
    jclass
) {
    std::shared_lock<std::shared_mutex> lock(g_mutex);

    jclass string_class = env->FindClass("java/lang/String");

    if (!string_class || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }

        return nullptr;
    }

    if (!g_ctx) {
        jobjectArray empty = env->NewObjectArray(
            0,
            string_class,
            nullptr
        );

        env->DeleteLocalRef(string_class);
        return empty;
    }

    const int32_t count = voxnexus_mt_n_languages(g_ctx);

    if (count <= 0) {
        jobjectArray empty = env->NewObjectArray(
            0,
            string_class,
            nullptr
        );

        env->DeleteLocalRef(string_class);
        return empty;
    }

    jobjectArray languages = env->NewObjectArray(
        count,
        string_class,
        nullptr
    );

    if (!languages) {
        env->DeleteLocalRef(string_class);
        return nullptr;
    }

    for (int32_t i = 0; i < count; ++i) {
        const char* code =
            voxnexus_mt_language_code(g_ctx, i);

        if (!code || !*code) {
            continue;
        }

        jstring value = env->NewStringUTF(code);

        if (!value || env->ExceptionCheck()) {
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
            }

            continue;
        }

        env->SetObjectArrayElement(
            languages,
            i,
            value
        );

        env->DeleteLocalRef(value);
    }

    env->DeleteLocalRef(string_class);

    return languages;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_womomo8_voxtranslator_MainActivity_nativeTranslate(
    JNIEnv* env,
    jclass,
    jstring input,
    jstring source_language,
    jstring target_language,
    jobject callback_target
) {
    std::shared_lock<std::shared_mutex> lock(g_mutex);

    if (!g_ctx) {
        return env->NewStringUTF(
            "错误：请先导入并加载模型"
        );
    }

    if (!callback_target) {
        return env->NewStringUTF(
            "错误：翻译进度回调对象为空"
        );
    }

    jclass target_class =
        env->GetObjectClass(callback_target);

    if (!target_class || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }

        return env->NewStringUTF(
            "错误：无法取得进度回调类"
        );
    }

    jmethodID callback_method = env->GetMethodID(
        target_class,
        "onNativeProgress",
        "(Ljava/lang/String;)V"
    );

    env->DeleteLocalRef(target_class);

    if (!callback_method || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }

        return env->NewStringUTF(
            "错误：找不到 onNativeProgress 回调方法"
        );
    }

    const std::string text = jstr(env, input);
    const std::string source = jstr(env, source_language);
    const std::string target = jstr(env, target_language);

    if (source.empty() || target.empty()) {
        return env->NewStringUTF(
            "错误：源语言或目标语言为空"
        );
    }

    bool source_supported = false;
    bool target_supported = false;

    const int32_t language_count =
        voxnexus_mt_n_languages(g_ctx);

    for (int32_t i = 0; i < language_count; ++i) {
        const char* code =
            voxnexus_mt_language_code(g_ctx, i);

        if (!code) {
            continue;
        }

        if (source == code) {
            source_supported = true;
        }

        if (target == code) {
            target_supported = true;
        }
    }

    if (!source_supported) {
        return env->NewStringUTF(
            "错误：当前模型不支持所选源语言"
        );
    }

    if (!target_supported) {
        return env->NewStringUTF(
            "错误：当前模型不支持所选目标语言"
        );
    }

    const auto call_started = SteadyClock::now();

    voxnexus_mt_result result{};

    ProgressData progress{
        env,
        callback_target,
        callback_method,
        false,
        call_started
    };

    // This call and last_error() remain on the same native thread.
    const auto status = voxnexus_mt_translate_stream(
        g_ctx,
        text.c_str(),
        source.c_str(),
        target.c_str(),
        progress_callback,
        &progress,
        &result
    );

    const double native_elapsed =
        elapsed_ms(call_started);

    std::string out;

    if (status == VOXNEXUS_MT_OK && result.text) {
        const std::string final_text = result.text;
        out = final_text;

        out += "\n\n========== 译文内容诊断 ==========";

        out += "\n最终译文是否为空：";
        out += final_text.empty() ? "是" : "否";

        out += "\n最终译文 UTF-8 字节数：";
        out += std::to_string(final_text.size());

        out += "\n最终译文字符数：";
        out += std::to_string(
            utf8_character_count(final_text)
        );

        out += "\n最后一次回调是否为空：";
        out += progress.last_partial.empty() ? "是" : "否";

        out += "\n最后一次回调字节数：";
        out += std::to_string(progress.last_partial.size());

        out += "\n最后一次回调字符数：";
        out += std::to_string(
            utf8_character_count(progress.last_partial)
        );

        out += "\n最终译文与最后回调是否一致：";
        out += (final_text == progress.last_partial) ? "是" : "否";

        out += "\n是否达到输出上限：";
        out += result.truncated ? "是" : "否";

        out += "\n\n========== 引擎统计 ==========";

        out += "\n输入 token 数：";
        out += std::to_string(result.n_input_tokens);

        out += "\n输出 token 数：";
        out += std::to_string(result.n_output_tokens);

        out += "\n输入处理/编码耗时：";
        out += std::to_string(
            static_cast<int>(result.t_encode_ms)
        );
        out += " ms";

        out += "\n首个输出 token 耗时：";
        out += std::to_string(
            static_cast<int>(result.t_first_token_ms)
        );
        out += " ms";

        out += "\n解码耗时：";
        out += std::to_string(
            static_cast<int>(result.t_decode_ms)
        );
        out += " ms";

        out += "\n引擎总耗时：";
        out += std::to_string(
            static_cast<int>(result.t_total_ms)
        );
        out += " ms";

        if (result.truncated) {
            out += "\n提示：已达到输出 token 上限。";
        }

    } else {
        // last_error() must be read on the same thread as the failed call.
        const char* err = voxnexus_mt_last_error();

        out = "翻译失败，错误代码：";
        out += std::to_string(static_cast<int>(status));

        if (status == VOXNEXUS_MT_ERROR_CANCELLED) {
            out += "\n官方状态：VOXNEXUS_MT_ERROR_CANCELLED";
            out += "\n说明：引擎收到取消请求，或进度回调要求停止。";

        } else if (status == VOXNEXUS_MT_ERROR_INFERENCE) {
            out += "\n官方状态：VOXNEXUS_MT_ERROR_INFERENCE";
            out += "\n说明：底层推理发生错误。";
        }

        if (progress.java_error) {
            out += "\n进度回调发生 Java 异常。";
        }

        if (err && *err) {
            out += "\n引擎错误信息：";
            out += err;
        }
    }

    // Diagnostic information is printed for BOTH success and failure.
    // The official engine fills some result fields before decoder cancellation.
    out += "\n\n========== 本次运行诊断 ==========";

    out += "\n输入 UTF-8 字符数：";
    out += std::to_string(utf8_character_count(text));

    out += "\n输入字节数：";
    out += std::to_string(text.size());

    out += "\n原生调用总耗时：";
    out += std::to_string(
        static_cast<int>(native_elapsed)
    );
    out += " ms";

    if (result.n_input_tokens > 0 || result.t_encode_ms > 0.0) {
        out += "\n阶段判断：输入分词及编码阶段已完成。";

        out += "\n输入 token 数：";
        out += std::to_string(result.n_input_tokens);

        out += "\n输入分词+编码耗时：";
        out += std::to_string(
            static_cast<int>(result.t_encode_ms)
        );
        out += " ms";

        const double estimated_decode_elapsed =
            std::max(0.0, native_elapsed - result.t_encode_ms);

        out += "\n取消前解码阶段经过时间（估算）：";
        out += std::to_string(
            static_cast<int>(estimated_decode_elapsed)
        );
        out += " ms";

    } else {
        out += "\n阶段判断：输入分词/编码阶段尚未完成，";
        out += "官方引擎没有返回编码完成统计。";

        out += "\n注意：仅凭当前官方 API，";
        out += "无法进一步区分分词和编码内部的具体位置。";
    }

    if (result.t_first_token_ms > 0.0) {
        out += "\n首个输出 token 耗时：";
        out += std::to_string(
            static_cast<int>(result.t_first_token_ms)
        );
        out += " ms";

    } else {
        out += "\n首个输出 token：尚未记录到。";
    }

    out += "\n可见译文进度回调次数：";
    out += std::to_string(progress.callback_count);

    if (progress.callback_count > 0) {
        out += "\n首次收到可见译文耗时：";
        out += std::to_string(
            static_cast<int>(progress.first_callback_ms)
        );
        out += " ms";

        out += "\n最近一次收到可见译文耗时：";
        out += std::to_string(
            static_cast<int>(progress.last_callback_ms)
        );
        out += " ms";

        out += "\n最后收到的部分译文字符数：";
        out += std::to_string(
            utf8_character_count(progress.last_partial)
        );

        out += "\n最后收到的部分译文：\n";
        out += progress.last_partial;

    } else {
        out += "\n尚未收到可见译文进度回调。";
    }

    if (status == VOXNEXUS_MT_ERROR_CANCELLED &&
        result.t_encode_ms > 0.0 &&
        result.t_first_token_ms <= 0.0) {

        out += "\n诊断提示：编码已完成，但尚未记录到首个输出 token。";
    }

    if (status == VOXNEXUS_MT_ERROR_CANCELLED &&
        result.t_first_token_ms > 0.0 &&
        progress.callback_count == 0) {

        out += "\n诊断提示：引擎记录到首个 token，";
        out += "但还没有产生可显示的完整 UTF-8 译文。";
    }

    voxnexus_mt_result_free(&result);

    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_womomo8_voxtranslator_MainActivity_nativeCancel(
    JNIEnv*,
    jclass
) {
    std::shared_lock<std::shared_mutex> lock(g_mutex);

    if (g_ctx) {
        voxnexus_mt_cancel(g_ctx);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_womomo8_voxtranslator_MainActivity_nativeClose(
    JNIEnv*,
    jclass
) {
    std::unique_lock<std::shared_mutex> lock(g_mutex);

    if (g_ctx) {
        voxnexus_mt_free(g_ctx);
        g_ctx = nullptr;
    }
}
