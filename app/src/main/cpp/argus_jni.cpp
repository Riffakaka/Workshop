#include <jni.h>
#include <llama.h>

/**
 * Возвращает сведения о собранном backend llama.cpp.
 *
 * Это первый тест JNI-связи между Kotlin и нативным движком.
 */
extern "C"
JNIEXPORT jstring JNICALL
Java_app_treatlist_ru_argus_intelligence_LlamaCppEngine_nativeBackendInfo(
        JNIEnv* env,
        jobject /* thiz */
) {
    llama_backend_init();

    const char* info = llama_print_system_info();

    return env->NewStringUTF(info != nullptr ? info : "llama.cpp backend unavailable");
}
