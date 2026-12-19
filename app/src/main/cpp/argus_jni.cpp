#include <jni.h>
#include <llama.h>

#include <mutex>
#include <string>

namespace {

std::mutex g_model_mutex;
std::once_flag g_backend_init_flag;

llama_model * g_model = nullptr;
llama_context * g_context = nullptr;

void ensure_backend_initialized() {
    std::call_once(g_backend_init_flag, []() {
        llama_backend_init();
    });
}

void unload_model_locked() {
    if (g_context != nullptr) {
        llama_free(g_context);
        g_context = nullptr;
    }

    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
}

jstring make_string(JNIEnv * env, const std::string & value) {
    return env->NewStringUTF(value.c_str());
}

} // namespace

/**
 * Информация о CPU/backend.
 */
extern "C"
JNIEXPORT jstring JNICALL
Java_app_treatlist_ru_argus_intelligence_LlamaCppEngine_nativeBackendInfo(
        JNIEnv * env,
        jobject /* thiz */
) {
    ensure_backend_initialized();

    const char * info = llama_print_system_info();

    return env->NewStringUTF(
        info != nullptr ? info : "llama.cpp backend unavailable"
    );
}

/**
 * Загрузка GGUF и создание контекста.
 */
extern "C"
JNIEXPORT jstring JNICALL
Java_app_treatlist_ru_argus_intelligence_LlamaCppEngine_nativeLoadModel(
        JNIEnv * env,
        jobject /* thiz */,
        jstring model_path,
        jint context_size,
        jint threads
) {
    if (model_path == nullptr) {
        return make_string(env, "Ошибка: путь к модели не задан");
    }

    if (context_size <= 0 || threads <= 0) {
        return make_string(env, "Ошибка: некорректные параметры загрузки");
    }

    const char * path_chars = env->GetStringUTFChars(model_path, nullptr);

    if (path_chars == nullptr) {
        return make_string(env, "Ошибка получения пути к модели");
    }

    const std::string path(path_chars);
    env->ReleaseStringUTFChars(model_path, path_chars);

    std::lock_guard<std::mutex> lock(g_model_mutex);

    if (g_model != nullptr || g_context != nullptr) {
        return make_string(
            env,
            "Модель уже загружена. Сначала выгрузите её."
        );
    }

    ensure_backend_initialized();

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;

    llama_model * new_model =
        llama_model_load_from_file(path.c_str(), model_params);

    if (new_model == nullptr) {
        return make_string(
            env,
            "Не удалось загрузить GGUF. Проверьте файл и свободную память."
        );
    }

    llama_context_params context_params =
        llama_context_default_params();

    context_params.n_ctx = static_cast<uint32_t>(context_size);
    context_params.n_batch = 512;
    context_params.n_ubatch = 512;
    context_params.n_threads = threads;
    context_params.n_threads_batch = threads;

    llama_context * new_context =
        llama_init_from_model(new_model, context_params);

    if (new_context == nullptr) {
        llama_model_free(new_model);

        return make_string(
            env,
            "Модель прочитана, но создать контекст не удалось. "
            "Возможно, недостаточно памяти."
        );
    }

    g_model = new_model;
    g_context = new_context;

    const int vocab_size =
        llama_vocab_n_tokens(llama_model_get_vocab(g_model));

    return make_string(
        env,
        "Модель успешно загружена.\n"
        "Контекст: " + std::to_string(context_size) +
        "\nCPU-потоки: " + std::to_string(threads) +
        "\nРазмер словаря: " + std::to_string(vocab_size)
    );
}

/**
 * Проверка наличия модели и контекста.
 */
extern "C"
JNIEXPORT jboolean JNICALL
Java_app_treatlist_ru_argus_intelligence_LlamaCppEngine_nativeIsModelLoaded(
        JNIEnv * /* env */,
        jobject /* thiz */
) {
    std::lock_guard<std::mutex> lock(g_model_mutex);

    return (
        g_model != nullptr &&
        g_context != nullptr
    ) ? JNI_TRUE : JNI_FALSE;
}

/**
 * Освобождение контекста и весов.
 */
extern "C"
JNIEXPORT void JNICALL
Java_app_treatlist_ru_argus_intelligence_LlamaCppEngine_nativeUnloadModel(
        JNIEnv * /* env */,
        jobject /* thiz */
) {
    std::lock_guard<std::mutex> lock(g_model_mutex);
    unload_model_locked();
}
