package app.treatlist.ru.argus.core

/**
 * Центральное ядро АРГУСа.
 *
 * Координирует взаимодействие интеллектуального компонента,
 * конституционного контроля, исполнителей и журнала событий.
 *
 * Само ядро не содержит реализацию интеллекта,
 * не изменяет данные Мастерской напрямую
 * и не обходит конституционные ограничения.
 */
class ArgusCore(
    private val intelligence: ArgusIntelligence,
    private val constitutionGuard: ArgusConstitutionGuard,
    private val executor: ArgusCommandExecutor,
    private val eventSink: ArgusEventSink
) {

    /**
     * Принимает событие и запускает его обработку.
     */
    suspend fun processEvent(event: ArgusEvent): List<ArgusResult> {
        eventSink.recordEvent(event)

        val commands = intelligence.analyze(event)
        val results = mutableListOf<ArgusResult>()

        for (command in commands) {
            eventSink.recordCommand(command, event.eventId)

            val decision = constitutionGuard.evaluate(command)

            eventSink.recordDecision(decision)

            val result = when (decision.status) {
                ArgusDecisionStatus.APPROVED -> {
                    executor.execute(command)
                }

                ArgusDecisionStatus.REJECTED -> {
                    ArgusResult(
                        commandId = command.commandId,
                        status = ArgusResultStatus.REJECTED,
                        recordedAt = System.currentTimeMillis(),
                        description = decision.reason
                    )
                }

                ArgusDecisionStatus.REQUIRES_AUTHORIZATION -> {
                    ArgusResult(
                        commandId = command.commandId,
                        status = ArgusResultStatus.AWAITING_AUTHORIZATION,
                        recordedAt = System.currentTimeMillis(),
                        description = "Требуется отдельное разрешение пользователя: ${decision.reason}"
                    )
                }
            }

            eventSink.recordResult(result)
            results.add(result)
        }

        return results
    }
}

/**
 * Интеллектуальный компонент АРГУСа.
 *
 * Анализирует события и формирует предложения действий.
 */
interface ArgusIntelligence {
    suspend fun analyze(event: ArgusEvent): List<ArgusCommand>
}

/**
 * Компонент конституционного контроля.
 *
 * Проверяет команды до передачи исполнителю.
 */
interface ArgusConstitutionGuard {
    suspend fun evaluate(command: ArgusCommand): ArgusDecision
}

/**
 * Исполнитель команд.
 *
 * Получает только команды, прошедшие конституционную проверку.
 */
interface ArgusCommandExecutor {
    suspend fun execute(command: ArgusCommand): ArgusResult
}

/**
 * Получатель записей о деятельности АРГУСа.
 *
 * В дальнейшем будет связан с постоянным журналом событий.
 */
interface ArgusEventSink {
    suspend fun recordEvent(event: ArgusEvent)

    suspend fun recordCommand(
        command: ArgusCommand,
        triggeredByEventId: String
    )

    suspend fun recordDecision(decision: ArgusDecision)

    suspend fun recordResult(result: ArgusResult)
}
