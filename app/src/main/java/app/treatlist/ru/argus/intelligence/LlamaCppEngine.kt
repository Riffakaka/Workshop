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

    /**
     * Генерирует ответ локальной языковой моделью.
     *
     * maxTokens ограничивает длину ответа.
     */
    fun generate(
        prompt: String,
        maxTokens: Int = 128
    ): String {
        return generateDetailed(prompt, maxTokens).text
    }

    /**
     * Генерирует ответ и возвращает измеренные показатели производительности.
     */
    fun generateDetailed(
        prompt: String,
        maxTokens: Int = 128
    ): ArgusGenerationResult {
        require(prompt.isNotBlank()) {
            "Запрос не должен быть пустым"
        }

        require(maxTokens in 1..512) {
            "Лимит генерации должен быть от 1 до 512 токенов"
        }

        check(nativeIsModelLoaded()) {
            "Сначала загрузите языковую модель"
        }

        val chatPrompt = buildString {
            append("<|im_start|>system\n")
            append(
                "Ты — локальная языковая модель, работающая в составе " +
                    "интеллектуальной системы АРГУС. " +
                    "Отвечай на русском языке. " +
                    "Различай факты и предположения. " +
                    "Если не знаешь ответа, прямо сообщи об этом. " +
                    "Не выводи внутренние рассуждения."
            )
            append("<|im_end|>\n")

            append("<|im_start|>user\n")
            append(prompt)
            append(" /no_think")
            append("\n<|im_end|>\n")

            append("<|im_start|>assistant\n")
        }

        val startedAt = System.nanoTime()
        val rawResult = nativeGenerate(chatPrompt, maxTokens)
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L

        val marker = "\u001EARGUS_METRICS|"
        val markerIndex = rawResult.lastIndexOf(marker)

        // Ошибки JNI пока возвращаются обычной строкой без блока метрик.
        if (markerIndex < 0) {
            return ArgusGenerationResult(
                text = rawResult,
                durationMs = elapsedMs
            )
        }

        val fields = rawResult
            .substring(markerIndex + marker.length)
            .removeSuffix("\u001E")
            .split('|')

        check(fields.size == 6) {
            "Некорректный блок метрик нативной генерации"
        }

        val promptTokens = fields[0].toIntOrNull()
            ?: error("Некорректное количество входных токенов")

        val generatedTokens = fields[1].toIntOrNull()
            ?: error("Некорректное количество выходных токенов")

        val tokenizationMs = fields[2].toLongOrNull()
            ?: error("Некорректное время токенизации")

        val promptProcessingMs = fields[3].toLongOrNull()
            ?: error("Некорректное время обработки входа")

        val generationMs = fields[4].toLongOrNull()
            ?: error("Некорректное время генерации")

        val totalMs = fields[5].toLongOrNull()
            ?: error("Некорректное общее время")

        return ArgusGenerationResult(
            text = rawResult.substring(0, markerIndex).removeSuffix("\n"),
            promptTokens = promptTokens,
            generatedTokens = generatedTokens,
            durationMs = totalMs,
            tokenizationDurationMs = tokenizationMs,
            promptProcessingDurationMs = promptProcessingMs,
            generationDurationMs = generationMs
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

    private external fun nativeGenerate(
        prompt: String,
        maxTokens: Int
    ): String

    private external fun nativeIsModelLoaded(): Boolean

    private external fun nativeUnloadModel()

    companion object {
        init {
            System.loadLibrary("argus_jni")
        }
    }
}
