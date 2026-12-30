package app.treatlist.ru.argus.intelligence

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
 * Управляет историей текущего диалога АРГУСа.
 *
 * История хранится в оперативной памяти.
 * В модель передаётся вся доступная история,
 * а ограничением контекста занимается языковой движок.
 */
class ArgusConversation(
    private val engine: LlamaCppEngine
) {

    private val history = mutableListOf<ArgusConversationMessage>()

    /**
     * Отправляет сообщение и сохраняет успешный ответ.
     */
    @Synchronized
    fun generate(
        userMessage: String,
        maxTokens: Int = 256
    ): ArgusGenerationResult {
        require(userMessage.isNotBlank()) {
            "Сообщение не должно быть пустым"
        }

        val userEntry = ArgusConversationMessage(
            role = ArgusConversationRole.USER,
            content = userMessage.trim()
        )

        val pendingHistory = history.toList() + userEntry

        val result = engine.generateDetailed(
            messages = pendingHistory,
            maxTokens = maxTokens
        )

        val answer = result.text.trim()

        // Не записываем ошибки и пустые ответы в историю.
        if (answer.isNotBlank() && !answer.startsWith("Ошибка")) {
            history.add(userEntry)

            history.add(
                ArgusConversationMessage(
                    role = ArgusConversationRole.ASSISTANT,
                    content = answer
                )
            )
        }

        return result
    }

    /**
     * Возвращает безопасную копию истории.
     */
    @Synchronized
    fun snapshot(): List<ArgusConversationMessage> {
        return history.toList()
    }

    /**
     * Начинает новый диалог.
     */
    @Synchronized
    fun clear() {
        history.clear()
    }
}
