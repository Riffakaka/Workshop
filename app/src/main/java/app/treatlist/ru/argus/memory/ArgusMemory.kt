package app.treatlist.ru.argus.memory

import app.treatlist.ru.argus.core.ArgusEventSource
import kotlinx.coroutines.sync.Mutex
import java.util.Locale
import java.util.UUID

/**
 * Управляет долговременной памятью АРГУСа.
 *
 * Компонент не определяет самостоятельно истинность сведений.
 * Он сохраняет происхождение, подтверждения и оценку достоверности,
 * предоставленные вызывающим интеллектуальным компонентом.
 *
 * Для одного хранилища должен использоваться единый экземпляр
 * ArgusMemory, чтобы сериализовать операции изменения записей.
 */
class ArgusMemory(
    private val repository: ArgusMemoryRepository,
    private val nowProvider: () -> Long = { System.currentTimeMillis() }
) {

    private val mutex = Mutex()

    /**
     * Создаёт новое воспоминание.
     *
     * confidence — внутренняя оценка достоверности от 0 до 1,
     * а не статистически откалиброванная вероятность.
     *
     * Для USER_STATEMENT обязательно сохраняется evidence —
     * исходная формулировка пользователя.
     */
    suspend fun remember(
        type: ArgusMemoryType,
        content: String,
        origin: ArgusMemoryOrigin,
        evidence: String? = null,
        sourceReference: String? = null,
        confidence: Double = 0.5,
        tags: List<String> = emptyList(),
        relatedMemoryIds: List<String> = emptyList(),
        recordedBy: ArgusEventSource = ArgusEventSource.INTELLIGENCE
    ): ArgusMemoryItem {
        mutex.lock()
        try {
            require(content.isNotBlank()) {
                "Содержание воспоминания не может быть пустым."
            }

            val memoryId = UUID.randomUUID().toString()
            val normalizedTags = normalizeTags(tags)
            val normalizedRelated = normalizeRelated(
                relatedMemoryIds,
                memoryId
            )

            validateRelatedMemoryIds(normalizedRelated)

            val timestamp = nowProvider().coerceAtLeast(1L)

            val item = ArgusMemoryItem(
                memoryId = memoryId,
                type = type,
                content = content.trim(),
                origin = origin,
                evidence = evidence?.trim()?.takeIf { it.isNotBlank() },
                sourceReference = sourceReference
                    ?.trim()
                    ?.takeIf { it.isNotBlank() },
                confidence = confidence,
                tags = normalizedTags,
                relatedMemoryIds = normalizedRelated,
                createdAt = timestamp,
                updatedAt = timestamp,
                revision = 1,
                state = ArgusMemoryState.ACTIVE,
                recordedBy = recordedBy
            )

            repository.appendSnapshot(item)
            return item
        } finally {
            mutex.unlock()
        }
    }

    /**
     * Создаёт новую ревизию существующего воспоминания.
     *
     * Исходное происхождение и дата создания сохраняются.
     * Предыдущая ревизия не перезаписывается.
     * null у необязательных параметров означает «оставить прежнее значение».
     * clearEvidence и clearSourceReference явно очищают соответствующие поля.
     * Подтверждение USER_STATEMENT удалять запрещено.
     * Пустые списки tags и relatedMemoryIds очищают соответствующие поля.
     */
    suspend fun revise(
        memoryId: String,
        content: String,
        confidence: Double? = null,
        evidence: String? = null,
        sourceReference: String? = null,
        clearEvidence: Boolean = false,
        clearSourceReference: Boolean = false,
        tags: List<String>? = null,
        relatedMemoryIds: List<String>? = null,
        recordedBy: ArgusEventSource = ArgusEventSource.INTELLIGENCE
    ): ArgusMemoryItem {
        mutex.lock()
        try {
            require(memoryId.isNotBlank()) {
                "Идентификатор воспоминания не может быть пустым."
            }
            require(content.isNotBlank()) {
                "Новое содержание не может быть пустым."
            }

            val current = repository.readHistory(memoryId).lastOrNull()
                ?: throw NoSuchElementException(
                    "Воспоминание не найдено: $memoryId"
                )

            require(current.state == ArgusMemoryState.ACTIVE) {
                "Перед изменением архивное воспоминание необходимо восстановить."
            }

            require(!(clearEvidence && evidence != null)) {
                "Нельзя одновременно задать и очистить подтверждение."
            }
            require(!(clearSourceReference && sourceReference != null)) {
                "Нельзя одновременно задать и очистить ссылку на источник."
            }
            require(!clearEvidence ||
                current.origin != ArgusMemoryOrigin.USER_STATEMENT) {
                "Подтверждение прямого высказывания пользователя нельзя удалить."
            }
            require(
                current.origin != ArgusMemoryOrigin.USER_STATEMENT ||
                    evidence == null || evidence.isBlank() || evidence.trim() == current.evidence
            ) {
                "Исходное подтверждение прямого высказывания пользователя нельзя изменять."
            }

            val normalizedRelated = normalizeRelated(
                relatedMemoryIds ?: current.relatedMemoryIds,
                memoryId
            )
            validateRelatedMemoryIds(normalizedRelated)

            val updated = current.copy(
                content = content.trim(),
                evidence = when {
                    clearEvidence -> null
                    evidence != null -> evidence.trim().takeIf { it.isNotBlank() }
                        ?: current.evidence
                    else -> current.evidence
                },
                sourceReference = when {
                    clearSourceReference -> null
                    sourceReference != null ->
                        sourceReference.trim().takeIf { it.isNotBlank() }
                            ?: current.sourceReference
                    else -> current.sourceReference
                },
                confidence = confidence ?: current.confidence,
                tags = normalizeTags(tags ?: current.tags),
                relatedMemoryIds = normalizedRelated,
                updatedAt = maxOf(
                    nowProvider().coerceAtLeast(1L),
                    current.updatedAt
                ),
                revision = current.revision + 1,
                recordedBy = recordedBy
            )

            repository.appendSnapshot(updated)
            return updated
        } finally {
            mutex.unlock()
        }
    }

    /**
     * Архивирует запись без удаления её истории.
     */
    suspend fun archive(memoryId: String): ArgusMemoryItem {
        return changeState(memoryId, ArgusMemoryState.ARCHIVED)
    }

    /**
     * Возвращает архивную запись в активную память.
     */
    suspend fun restore(memoryId: String): ArgusMemoryItem {
        return changeState(memoryId, ArgusMemoryState.ACTIVE)
    }

    /**
     * Получает актуальную версию воспоминания,
     * включая архивные записи.
     */
    suspend fun get(memoryId: String): ArgusMemoryItem? {
        require(memoryId.isNotBlank()) {
            "Идентификатор воспоминания не может быть пустым."
        }

        mutex.lock()
        try {
            return repository.readHistory(memoryId).lastOrNull()
        } finally {
            mutex.unlock()
        }
    }

    /**
     * Возвращает актуальные воспоминания.
     */
    suspend fun list(
        type: ArgusMemoryType? = null,
        includeArchived: Boolean = false
    ): List<ArgusMemoryItem> {
        mutex.lock()
        try {
            return repository.readLatest(includeArchived)
                .filter { type == null || it.type == type }
                .sortedWith(
                    compareByDescending<ArgusMemoryItem> { it.updatedAt }
                        .thenByDescending { it.createdAt }
                )
        } finally {
            mutex.unlock()
        }
    }

    /**
     * Возвращает всю историю ревизий одной записи.
     */
    suspend fun history(memoryId: String): List<ArgusMemoryItem> {
        require(memoryId.isNotBlank()) {
            "Идентификатор воспоминания не может быть пустым."
        }

        mutex.lock()
        try {
            return repository.readHistory(memoryId)
        } finally {
            mutex.unlock()
        }
    }

    /**
     * Выполняет простой поиск по словам в содержании и тегах.
     *
     * Это лексический поиск, а не семантический поиск по смыслу.
     * Семантическое извлечение будет подключено отдельным этапом.
     */
    suspend fun searchByKeywords(
        query: String,
        limit: Int = 20
    ): List<ArgusMemoryItem> {
        require(query.isNotBlank()) {
            "Поисковый запрос не может быть пустым."
        }
        require(limit in 1..100) {
            "Лимит результатов должен быть от 1 до 100."
        }

        val terms = query
            .lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}_-]+"))
            .filter { it.isNotBlank() }
            .distinct()

        if (terms.isEmpty()) {
            return emptyList()
        }

        mutex.lock()
        try {
            return repository.readLatest(
                includeArchived = false
            ).mapNotNull { item ->
                val searchableText = (
                    item.content + " " + item.tags.joinToString(" ")
                ).lowercase(Locale.ROOT)

                val score = terms.count { term ->
                    searchableText.contains(term)
                }

                if (score == 0) null else item to score
            }
                .sortedWith(
                    compareByDescending<Pair<ArgusMemoryItem, Int>> { it.second }
                        .thenByDescending { it.first.updatedAt }
                )
                .take(limit)
                .map { it.first }
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun changeState(
        memoryId: String,
        targetState: ArgusMemoryState
    ): ArgusMemoryItem {
        require(memoryId.isNotBlank()) {
            "Идентификатор воспоминания не может быть пустым."
        }

        mutex.lock()
        try {
            val current = repository.readHistory(memoryId).lastOrNull()
                ?: throw NoSuchElementException(
                    "Воспоминание не найдено: $memoryId"
                )

            if (current.state == targetState) {
                return current
            }

            val updated = current.copy(
                state = targetState,
                updatedAt = maxOf(
                    nowProvider().coerceAtLeast(1L),
                    current.updatedAt
                ),
                revision = current.revision + 1
            )

            repository.appendSnapshot(updated)
            return updated
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun validateRelatedMemoryIds(
        memoryIds: List<String>
    ) {
        if (memoryIds.isEmpty()) return

        val existingIds = repository.readLatest(
            includeArchived = true
        ).mapTo(mutableSetOf()) { it.memoryId }

        require(memoryIds.all { it in existingIds }) {
            "Нельзя создать связь с несуществующим воспоминанием."
        }
    }

    private fun normalizeTags(tags: List<String>): List<String> {
        val normalized = linkedMapOf<String, String>()

        tags.forEach { tag ->
            val value = tag.trim()
            if (value.isNotEmpty()) {
                val key = value.lowercase(Locale.ROOT)
                if (key !in normalized) {
                    normalized[key] = value
                }
            }
        }

        return normalized.values.toList()
    }

    private fun normalizeRelated(
        memoryIds: List<String>,
        currentMemoryId: String
    ): List<String> {
        require(memoryIds.all { it.isNotBlank() }) {
            "Идентификаторы связанных воспоминаний не могут быть пустыми."
        }

        val normalized = memoryIds.map { it.trim() }

        require(currentMemoryId !in normalized) {
            "Воспоминание не может ссылаться само на себя."
        }
        require(normalized.distinct().size == normalized.size) {
            "Связанные воспоминания не должны повторяться."
        }

        return normalized
    }
}
