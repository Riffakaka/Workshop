package app.treatlist.ru.argus.intelligence

/**
 * Kotlin-обёртка над нативным движком llama.cpp.
 *
 * На этом этапе проверяет загрузку JNI-библиотеки
 * и связь Kotlin с нативным backend.
 */
class LlamaCppEngine {

    /**
     * Получает сведения о нативном backend.
     */
    fun getBackendInfo(): String {
        return nativeBackendInfo()
    }

    /**
     * Реализация находится в argus_jni.cpp.
     */
    private external fun nativeBackendInfo(): String

    companion object {
        init {
            System.loadLibrary("argus_jni")
        }
    }
}
