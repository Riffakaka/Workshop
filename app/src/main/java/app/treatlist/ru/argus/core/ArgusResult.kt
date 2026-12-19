package app.treatlist.ru.argus.core

/**
 * Результат или промежуточное состояние обработки команды АРГУСа.
 *
 * Связывает состояние обработки с исходной командой.
 */
data class ArgusResult(
    val commandId: String,
    val status: ArgusResultStatus,
    val recordedAt: Long,
    val description: String,
    val errorDetails: String? = null
)

/**
 * Возможные состояния обработки команды.
 */
enum class ArgusResultStatus {

    /**
     * Действие успешно выполнено.
     */
    SUCCESS,

    /**
     * Команда отклонена до исполнения.
     */
    REJECTED,

    /**
     * Разрешённое действие не удалось выполнить.
     */
    FAILED,

    /**
     * Команда ожидает отдельного разрешения пользователя.
     */
    AWAITING_AUTHORIZATION,

    /**
     * Выполнение команды было отменено.
     */
    CANCELLED
}
