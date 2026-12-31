package app.treatlist.ru.argus.memory

import app.treatlist.ru.argus.core.ArgusEventSource
import java.util.Locale

/**
 * Функциональный тип воспоминания.
 */
enum class ArgusMemoryType {
    EPISODIC,
    SEMANTIC,
    STRATEGIC,
    PERSONAL,
    WORKING
}

/**
 * Происхождение сохраняемой информации.
 */
enum class ArgusMemoryOrigin {
    USER_STATEMENT,
    WORKSHOP_EVENT,
    ARGUS_INFERENCE,
    EXTERNAL_SOURCE,
    EXPERIMENT_RESULT,
    SYSTEM_RECORD
}

/**
 * Состояние записи памяти.
 */
enum class ArgusMemoryState {
    ACTIVE,
    ARCHIVED
}

/**
 * Неизменяемый снимок одной записи памяти.
 *
 * Каждое изменение создаёт новую ревизию.
 * Предыдущие ревизии остаются в журнале событий.
 */
data class ArgusMemoryItem(
    val memoryId: String,
    val type: ArgusMemoryType,
    val content: String,
    val origin: ArgusMemoryOrigin,
    val evidence: String?,
    val sourceReference: String?,
    val confidence: Double,
    val tags: List<String>,
    val relatedMemoryIds: List<String>,
    val createdAt: Long,
    val updatedAt: Long,
    val revision: Int,
    val state: ArgusMemoryState,
    val recordedBy: ArgusEventSource
) {
    init {
        require(memoryId.isNotBlank()) {
            "Идентификатор воспоминания не может быть пустым."
        }
        require(content.isNotBlank()) {
            "Содержание воспоминания не может быть пустым."
        }
        require(confidence.isFinite() && confidence in 0.0..1.0) {
            "Достоверность должна находиться в диапазоне от 0 до 1."
        }
        require(origin != ArgusMemoryOrigin.USER_STATEMENT ||
            !evidence.isNullOrBlank()) {
            "Для прямого утверждения пользователя необходимо сохранить исходную формулировку."
        }
        require(sourceReference == null || sourceReference.isNotBlank()) {
            "Ссылка на источник не может быть пустой."
        }
        require(tags.none { it.isBlank() }) {
            "Теги не должны быть пустыми."
        }
        require(
            tags.distinctBy { it.lowercase(Locale.ROOT) }.size == tags.size
        ) {
            "Теги не должны повторяться."
        }
        require(relatedMemoryIds.all {
            it.isNotBlank() && it != memoryId
        }) {
            "Связи не могут содержать пустой идентификатор или ссылку на себя."
        }
        require(relatedMemoryIds.distinct().size == relatedMemoryIds.size) {
            "Связанные воспоминания не должны повторяться."
        }
        require(createdAt > 0L && updatedAt >= createdAt) {
            "Временные метки воспоминания некорректны."
        }
        require(revision >= 1) {
            "Номер ревизии должен быть положительным."
        }
    }
}

/**
 * Контракт постоянного хранения воспоминаний.
 *
 * Реализация должна сохранять все снимки,
 * а не перезаписывать предыдущие ревизии.
 */
interface ArgusMemoryRepository {

    suspend fun appendSnapshot(item: ArgusMemoryItem)

    suspend fun readLatest(
        includeArchived: Boolean
    ): List<ArgusMemoryItem>

    suspend fun readHistory(
        memoryId: String
    ): List<ArgusMemoryItem>
}
