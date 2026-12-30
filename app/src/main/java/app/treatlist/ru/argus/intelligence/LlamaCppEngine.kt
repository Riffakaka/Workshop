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
     */
    @Synchronized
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
     * Генерирует независимый ответ на один запрос.
     */
    fun generate(
        prompt: String,
        maxTokens: Int = 128
    ): String {
        return generateDetailed(prompt, maxTokens).text
    }

    /**
     * Генерация одного запроса без истории диалога.
     */
    @Synchronized
    fun generateDetailed(
        prompt: String,
        maxTokens: Int = 128
    ): ArgusGenerationResult {
        require(prompt.isNotBlank()) {
            "Запрос не должен быть пустым"
        }

        validateGenerationLimit(maxTokens)

        val messages = listOf(
            ArgusConversationMessage(
                role = ArgusConversationRole.USER,
                content = prompt.trim()
            )
        )

        return generateDetailed(messages, maxTokens)
    }

    /**
     * Генерирует ответ с учётом истории диалога.
     *
     * Старые завершённые обмены удаляются из передаваемого
     * контекста, если история не помещается в доступное окно.
     * Последнее сообщение пользователя сохраняется обязательно.
     */
    @Synchronized
    fun generateDetailed(
        messages: List<ArgusConversationMessage>,
        maxTokens: Int = 128
    ): ArgusGenerationResult {
        require(messages.isNotEmpty()) {
            "История диалога не должна быть пустой"
        }

        require(messages.last().role == ArgusConversationRole.USER) {
            "Последним сообщением должен быть запрос пользователя"
        }

        validateGenerationLimit(maxTokens)

        check(nativeIsModelLoaded()) {
            "Сначала загрузите языковую модель"
        }

        val contextSize = nativeGetContextSize()
        check(contextSize > 0) {
            "Неизвестен размер контекста загруженной модели"
        }

        require(maxTokens < contextSize) {
            "Лимит ответа превышает доступный контекст"
        }

        val retainedMessages = messages.toMutableList()

        while (true) {
            val chatPrompt = buildChatPrompt(retainedMessages)
            val promptTokens = nativeTokenCount(chatPrompt)

            check(promptTokens >= 0) {
                "Не удалось определить количество токенов запроса"
            }

            if (promptTokens + maxTokens <= contextSize) {
                return generatePromptDetailed(chatPrompt, maxTokens)
            }

            // Удаляем старейшую завершённую пару USER + ASSISTANT.
            val firstUserIndex = retainedMessages.indexOfFirst {
                it.role == ArgusConversationRole.USER
            }

            val nextMessageIndex = firstUserIndex + 1

            val hasOldExchange =
                firstUserIndex >= 0 &&
                    nextMessageIndex < retainedMessages.lastIndex &&
                    retainedMessages[nextMessageIndex].role ==
                    ArgusConversationRole.ASSISTANT

            if (!hasOldExchange) {
                error(
                    "Текущий запрос не помещается в контекст модели " +
                        "даже без старых сообщений. Уменьшите текст " +
                        "или лимит генерации."
                )
            }

            retainedMessages.removeAt(firstUserIndex)
            retainedMessages.removeAt(firstUserIndex)
        }
    }

    /**
     * Формирует ChatML-последовательность для Qwen3.
     */
    private fun buildChatPrompt(
        messages: List<ArgusConversationMessage>
    ): String {
        return buildString {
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

            for (message in messages) {
                when (message.role) {
                    ArgusConversationRole.USER -> {
                        append("<|im_start|>user\n")
                        append(message.content)
                        append(" /no_think")
                        append("\n<|im_end|>\n")
                    }

                    ArgusConversationRole.ASSISTANT -> {
                        append("<|im_start|>assistant\n")
                        append(message.content)
                        append("<|im_end|>\n")
                    }
                }
            }

            append("<|im_start|>assistant\n")
        }
    }

    /**
     * Общая проверка ограничения длины генерации.
     */
    private fun validateGenerationLimit(maxTokens: Int) {
        require(maxTokens in 1..512) {
            "Лимит генерации должен быть от 1 до 512 токенов"
        }
    }

    /**
     * Выполняет генерацию готового ChatML-запроса
     * и разбирает показатели производительности.
     */
    private fun generatePromptDetailed(
        chatPrompt: String,
        maxTokens: Int
    ): ArgusGenerationResult {
        check(nativeIsModelLoaded()) {
            "Сначала загрузите языковую модель"
        }

        val startedAt = System.nanoTime()
        val rawResult = nativeGenerate(chatPrompt, maxTokens)
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L

        val marker = "\u001EARGUS_METRICS|"
        val markerIndex = rawResult.lastIndexOf(marker)

        if (markerIndex < 0) {
            return ArgusGenerationResult(
                text = ArgusOutputSanitizer.sanitize(rawResult),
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
            text = ArgusOutputSanitizer.sanitize(
                rawResult.substring(0, markerIndex).removeSuffix("\n")
            ),
            promptTokens = promptTokens,
            generatedTokens = generatedTokens,
            durationMs = totalMs,
            tokenizationDurationMs = tokenizationMs,
            promptProcessingDurationMs = promptProcessingMs,
            generationDurationMs = generationMs
        )
    }

    @Synchronized
    fun isModelLoaded(): Boolean {
        return nativeIsModelLoaded()
    }

    @Synchronized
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

    private external fun nativeTokenCount(
        prompt: String
    ): Int

    private external fun nativeGetContextSize(): Int

    private external fun nativeIsModelLoaded(): Boolean

    private external fun nativeUnloadModel()

    companion object {
        init {
            System.loadLibrary("argus_jni")
        }
    }
}
