package app.treatlist.ru.argus.core

/**
 * Базовый контракт событий АРГУСа.
 *
 * Событие описывает факт или поступивший сигнал,
 * но само по себе не является командой на выполнение.
 */
sealed interface ArgusEvent {
    val eventId: String
    val occurredAt: Long
    val source: ArgusEventSource
}

/**
 * Источник события.
 */
enum class ArgusEventSource {
    USER,
    WORKSHOP,
    ARGUS_CORE,
    SCHEDULER,
    INTELLIGENCE,
    EXTERNAL_SYSTEM
}

/**
 * Приложение было запущено.
 */
data class ArgusStarted(
    override val eventId: String,
    override val occurredAt: Long,
    override val source: ArgusEventSource = ArgusEventSource.ARGUS_CORE
) : ArgusEvent

/**
 * Пользователь обратился к АРГУСу.
 */
data class UserRequestReceived(
    override val eventId: String,
    override val occurredAt: Long,
    val request: String,
    override val source: ArgusEventSource = ArgusEventSource.USER
) : ArgusEvent

/**
 * Завершённый обмен репликами в диалоге АРГУСа.
 */
data class ArgusConversationTurnRecorded(
    override val eventId: String,
    override val occurredAt: Long,
    val conversationId: String,
    val userMessage: String,
    val assistantMessage: String,
    override val source: ArgusEventSource = ArgusEventSource.INTELLIGENCE
) : ArgusEvent

/**
 * Пользователь начал новый диалог.
 * Предыдущие записи остаются в неизменяемом журнале.
 */
data class ArgusConversationReset(
    override val eventId: String,
    override val occurredAt: Long,
    val conversationId: String,
    override val source: ArgusEventSource = ArgusEventSource.USER
) : ArgusEvent

/**
 * В Мастерской произошло изменение.
 */
data class WorkshopStateChanged(
    override val eventId: String,
    override val occurredAt: Long,
    val entity: String,
    val changeDescription: String,
    override val source: ArgusEventSource = ArgusEventSource.WORKSHOP
) : ArgusEvent

/**
 * Планировщик запросил выполнение запланированной проверки.
 */
data class ScheduledCheckRequested(
    override val eventId: String,
    override val occurredAt: Long,
    val taskId: String,
    override val source: ArgusEventSource = ArgusEventSource.SCHEDULER
) : ArgusEvent

/**
 * Один из компонентов сообщил об ошибке.
 */
data class ArgusModuleFailure(
    override val eventId: String,
    override val occurredAt: Long,
    val moduleName: String,
    val errorDescription: String,
    override val source: ArgusEventSource = ArgusEventSource.ARGUS_CORE
) : ArgusEvent
