package app.treatlist.ru.argus.intelligence

import java.io.File

/**
 * Kotlin-обёртка над нативным движком llama.cpp.
 */
class LlamaCppEngine {

    fun getBackendInfo(): String {
        return nativeBackendInfo()
    }

    /**
     * Загружает GGUF и создаёт контекст модели.
     * Возвращает сообщение о результате.
     */
    fun loadModel(
        modelFile: File,
        contextSize: Int = 2048,
        threads: Int = 4
    ): String {
        require(modelFile.isFile) {
            "Файл модели не найден: ${modelFile.absolutePath}"
        }
        require(modelFile.length() > 0L) {
            "Файл модели пуст"
        }
        require(contextSize > 0) {
            "Размер контекста должен быть положительным"
        }
        require(threads > 0) {
            "Количество потоков должно быть положительным"
        }

        return nativeLoadModel(
            modelFile.absolutePath,
            contextSize,
            threads
        )
    }

    fun isModelLoaded(): Boolean {
        return nativeIsModelLoaded()
    }

    fun unloadModel() {
        nativeUnloadModel()
    }

    private external fun nativeBackendInfo(): String

    private external fun nativeLoadModel(
        modelPath: String,
        contextSize: Int,
        threads: Int
    ): String

    private external fun nativeIsModelLoaded(): Boolean

    private external fun nativeUnloadModel()

    companion object {
        init {
            System.loadLibrary("argus_jni")
        }
    }
}
