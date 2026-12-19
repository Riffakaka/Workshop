package app.treatlist.ru.argus.core

/**
 * Базовый контракт команды АРГУСа.
 *
 * Команда описывает предлагаемое действие.
 * Наличие команды не означает, что действие разрешено
 * или уже выполнено.
 */
sealed interface ArgusCommand {
    val commandId: String
    val createdAt: Long
    val reason: String
}

/**
 * Предложение изменить состояние Мастерской.
 */
data class WorkshopChangeCommand(
    override val commandId: String,
    override val createdAt: Long,
    override val reason: String,
    val target: String,
    val proposedChange: String
) : ArgusCommand

/**
 * Предложение провести исследование.
 */
data class ResearchCommand(
    override val commandId: String,
    override val createdAt: Long,
    override val reason: String,
    val researchTopic: String,
    val objective: String
) : ArgusCommand

/**
 * Предложение сохранить полученные знания или опыт.
 */
data class MemoryUpdateCommand(
    override val commandId: String,
    override val createdAt: Long,
    override val reason: String,
    val memoryType: String,
    val content: String
) : ArgusCommand

/**
 * Предложение обратиться к пользователю.
 */
data class UserCommunicationCommand(
    override val commandId: String,
    override val createdAt: Long,
    override val reason: String,
    val message: String,
    val urgency: CommunicationUrgency
) : ArgusCommand

/**
 * Уровень срочности обращения.
 */
enum class CommunicationUrgency {
    LOW,
    NORMAL,
    HIGH,
    CRITICAL
}
