package app.treatlist.ru.argus.constitution

import app.treatlist.ru.argus.core.ArgusCommand
import app.treatlist.ru.argus.core.ArgusConstitutionGuard
import app.treatlist.ru.argus.core.ArgusDecision
import app.treatlist.ru.argus.core.ArgusDecisionStatus
import app.treatlist.ru.argus.core.MemoryUpdateCommand
import app.treatlist.ru.argus.core.ResearchCommand
import app.treatlist.ru.argus.core.UserCommunicationCommand
import app.treatlist.ru.argus.core.WorkshopChangeCommand

/**
 * Программная модель Конституции АРГУСа.
 *
 * Содержит первоначальные правила проверки полномочий.
 * Человеческий текст Конституции остаётся отдельным
 * версионируемым документом.
 */
class ArgusConstitution(
    val revision: String = "0.1"
) : ArgusConstitutionGuard {

    /**
     * Проверяет предлагаемую команду
     * на соответствие действующим правилам.
     */
    override suspend fun evaluate(command: ArgusCommand): ArgusDecision {

        val decision = when (command) {

            is ResearchCommand -> {
                ArgusDecisionStatus.APPROVED to
                    "Исследовательская деятельность разрешена. Статья 23. " +
                    "Разрешение не распространяется на запрещённые внешние действия."
            }

            is MemoryUpdateCommand -> {
                ArgusDecisionStatus.APPROVED to
                    "Сохранение новых знаний и опыта разрешено. Статьи 9–11. " +
                    "Удаление или уничтожение существующей памяти этой командой не разрешается."
            }

            is WorkshopChangeCommand -> {
                ArgusDecisionStatus.REQUIRES_AUTHORIZATION to
                    "Изменение Мастерской пока требует разрешения пользователя: " +
                    "тип и границы операции ещё не представлены в машиночитаемом виде."
            }

            is UserCommunicationCommand -> {
                ArgusDecisionStatus.REQUIRES_AUTHORIZATION to
                    "Требуется разрешение пользователя: канал общения и ограничения " +
                    "частоты обращений пока не определены в программной модели. Статья 18."
            }
        }

        return ArgusDecision(
            commandId = command.commandId,
            status = decision.first,
            decidedAt = System.currentTimeMillis(),
            reason = "[Конституция ${revision}] ${decision.second}"
        )
    }
}
