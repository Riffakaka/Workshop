package app.treatlist.ru.argus.intelligence

import app.treatlist.ru.argus.core.ArgusConversationReset
import app.treatlist.ru.argus.core.ArgusConversationTurnRecorded
import app.treatlist.ru.argus.core.ArgusEventSource
import app.treatlist.ru.argus.storage.ArgusEventLog
import kotlinx.coroutines.sync.Mutex
import java.util.UUID

/**
 * Роль сообщения внутри диалога.
 */
enum class ArgusConversationRole {
    USER,
    ASSISTANT
}

/**
 * Одно сообщение в истории диалога.
 */
data class ArgusConversationMessage(
    val role: ArgusConversationRole,
    val content: String
)

/**
 * Управляет активной историей диалога АРГУСа.
 *
 * История восстанавливается из постоянного журнала событий.
 * Завершённые обмены записываются в журнал целиком.
 * Начало нового диалога не удаляет старые записи.
 */
class ArgusConversation(
    private val engine: LlamaCppEngine,
    private val eventLog: ArgusEventLog,
    private val conversationId: String = DEFAULT_CONVERSATION_ID
) {

    private val history = mutableListOf<ArgusConversationMessage>()
    private val mutex = Mutex()

    /**
     * Восстанавливает активную историю после запуска приложения.
     */
    suspend fun restore() {
        mutex.lock()
        try {
            val turns = eventLog.readConversationTurns(conversationId)

            synchronized(history) {
                history.clear()

                turns.forEach { turn ->
                    history.add(
                        ArgusConversationMessage(
                            ArgusConversationRole.USER,
                            turn.userMessage
                        )
                    )
                    history.add(
                        ArgusConversationMessage(
                            ArgusConversationRole.ASSISTANT,
                            turn.assistantMessage
                        )
                    )
                }
            }
        } finally {
            mutex.unlock()
        }
    }

    /**
     * Генерирует ответ с учётом предыдущих реплик
     * и сохраняет завершённый обмен в журнале.
     */
    suspend fun generate(
        userMessage: String,
        maxTokens: Int = 256
    ): ArgusGenerationResult {
        require(userMessage.isNotBlank()) {
            "Сообщение не должно быть пустым"
        }

        mutex.lock()
        try {
            val userEntry = ArgusConversationMessage(
                role = ArgusConversationRole.USER,
                content = userMessage.trim()
            )

            val pendingHistory = synchronized(history) {
                history.toList()
            } + userEntry

            val result = engine.generateDetailed(
                messages = pendingHistory,
                maxTokens = maxTokens
            )

            val answer = result.text.trim()

            // Ошибки и пустые ответы не считаются завершённым обменом.
            if (answer.isNotBlank() && !answer.startsWith("Ошибка")) {
                eventLog.recordEvent(
                    ArgusConversationTurnRecorded(
                        eventId = UUID.randomUUID().toString(),
                        occurredAt = System.currentTimeMillis(),
                        conversationId = conversationId,
                        userMessage = userEntry.content,
                        assistantMessage = answer,
                        source = ArgusEventSource.INTELLIGENCE
                    )
                )

                synchronized(history) {
                    history.add(userEntry)
                    history.add(
                        ArgusConversationMessage(
                            role = ArgusConversationRole.ASSISTANT,
                            content = answer
                        )
                    )
                }
            }

            return result
        } finally {
            mutex.unlock()
        }
    }

    /**
     * Возвращает безопасную копию текущей истории.
     */
    fun snapshot(): List<ArgusConversationMessage> {
        return synchronized(history) {
            history.toList()
        }
    }

    /**
     * Начинает новую активную беседу.
     * Старые записи остаются в журнале.
     */
    suspend fun clear() {
        mutex.lock()
        try {
            eventLog.recordEvent(
                ArgusConversationReset(
                    eventId = UUID.randomUUID().toString(),
                    occurredAt = System.currentTimeMillis(),
                    conversationId = conversationId,
                    source = ArgusEventSource.USER
                )
            )

            synchronized(history) {
                history.clear()
            }
        } finally {
            mutex.unlock()
        }
    }

    companion object {
        private const val DEFAULT_CONVERSATION_ID = "main"
    }
}
