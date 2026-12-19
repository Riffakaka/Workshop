package app.treatlist.ru.argus.core

/**
 * Результат проверки предлагаемой команды
 * на соответствие Конституции и полномочиям АРГУСа.
 *
 * Решение определяет, можно ли переходить
 * к исполнению команды.
 */
data class ArgusDecision(
    val commandId: String,
    val status: ArgusDecisionStatus,
    val decidedAt: Long,
    val reason: String
)

/**
 * Возможные решения конституционного контроля.
 */
enum class ArgusDecisionStatus {

    /**
     * Команда разрешена и может быть передана исполнителю.
     */
    APPROVED,

    /**
     * Команда запрещена.
     */
    REJECTED,

    /**
     * Для выполнения требуется отдельное разрешение пользователя.
     */
    REQUIRES_AUTHORIZATION
}
