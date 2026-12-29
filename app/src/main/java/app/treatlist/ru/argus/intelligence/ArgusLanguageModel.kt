package app.treatlist.ru.argus.intelligence

import java.io.File

/**
 * Состояние языковой модели.
 */
enum class ArgusModelState {
    NOT_AVAILABLE,
    NOT_LOADED,
    LOADING,
    READY,
    GENERATING,
    ERROR
}

/**
 * Параметры генерации.
 */
data class ArgusGenerationConfig(
    val maxTokens: Int = 512,
    val temperature: Float = 0.7f,
    val topP: Float = 0.9f,
    val repeatPenalty: Float = 1.1f
)

/**
 * Запрос к языковой модели.
 */
data class ArgusGenerationRequest(
    val systemPrompt: String,
    val userPrompt: String,
    val config: ArgusGenerationConfig = ArgusGenerationConfig()
)

/**
 * Результат генерации.
 */
data class ArgusGenerationResult(
    val text: String,
    val promptTokens: Int? = null,
    val generatedTokens: Int? = null,
    val durationMs: Long,
    val tokenizationDurationMs: Long? = null,
    val promptProcessingDurationMs: Long? = null,
    val generationDurationMs: Long? = null
)

/**
 * Универсальный интерфейс языковой модели АРГУСа.
 *
 * Не зависит от конкретного движка или архитектуры модели.
 */
interface ArgusLanguageModel {

    val state: ArgusModelState

    suspend fun load(modelFile: File)

    suspend fun generate(
        request: ArgusGenerationRequest
    ): ArgusGenerationResult

    suspend fun unload()
}
