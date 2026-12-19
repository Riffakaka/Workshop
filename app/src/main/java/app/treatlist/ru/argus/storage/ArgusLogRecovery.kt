package app.treatlist.ru.argus.storage

import app.treatlist.ru.argus.core.ArgusCommand
import app.treatlist.ru.argus.core.ArgusDecision
import app.treatlist.ru.argus.core.ArgusDecisionStatus
import app.treatlist.ru.argus.core.ArgusResult
import app.treatlist.ru.argus.core.ArgusResultStatus
import app.treatlist.ru.argus.core.CommunicationUrgency
import app.treatlist.ru.argus.core.MemoryUpdateCommand
import app.treatlist.ru.argus.core.ResearchCommand
import app.treatlist.ru.argus.core.UserCommunicationCommand
import app.treatlist.ru.argus.core.WorkshopChangeCommand
import org.json.JSONObject

/**
 * Состояние команды, восстановленное из журнала.
 */
data class ArgusRecoveredCommand(
    val command: ArgusCommand,
    val triggeredByEventId: String,
    val decision: ArgusDecision?,
    val result: ArgusResult?,
    val state: ArgusRecoveredCommandState
)

/**
 * Состояния восстановленной команды.
 */
enum class ArgusRecoveredCommandState {
    AWAITING_CONSTITUTION_REVIEW,
    AWAITING_USER_AUTHORIZATION,
    EXECUTION_OUTCOME_UNKNOWN,
    SUCCEEDED,
    REJECTED,
    FAILED,
    CANCELLED,
    INCONSISTENT_HISTORY
}

/**
 * Итог восстановления журнала.
 */
data class ArgusRecoveryReport(
    val commands: List<ArgusRecoveredCommand>,
    val malformedLineNumbers: List<Int>,
    val unsupportedSchemaLineNumbers: List<Int>,
    val orphanedRecordCount: Int,
    val unreadableCommandRecordCount: Int,
    val duplicateCommandCount: Int
)

/**
 * Восстанавливает историю команд из журнала.
 *
 * Компонент только анализирует записи.
 * Он не выполняет и не повторяет команды.
 */
object ArgusLogRecovery {

    private const val SUPPORTED_SCHEMA_VERSION = 1

    /**
     * Восстанавливает состояние команд по прочитанному журналу.
     */
    fun recover(log: ArgusLogReadResult): ArgusRecoveryReport {
        val commands = linkedMapOf<String, MutableRecoveredCommand>()

        var orphanedRecordCount = 0
        var unreadableCommandRecordCount = 0
        var duplicateCommandCount = 0

        for (record in log.records) {

            if (record.optInt("schemaVersion", -1) != SUPPORTED_SCHEMA_VERSION) {
                continue
            }

            when (record.optString("recordType")) {

                "COMMAND" -> {
                    try {
                        val commandId = record.getString("commandId")
                        val triggeredByEventId = record.getString("triggeredByEventId")
                        val command = decodeCommand(record)

                        if (commandId.isBlank() || triggeredByEventId.isBlank()) {
                            unreadableCommandRecordCount++
                            continue
                        }

                        if (commands.containsKey(commandId)) {
                            duplicateCommandCount++
                            continue
                        }

                        commands[commandId] = MutableRecoveredCommand(
                            command = command,
                            triggeredByEventId = triggeredByEventId
                        )
                    } catch (exception: Exception) {
                        unreadableCommandRecordCount++
                    }
                }

                "DECISION" -> {
                    val commandId = record.optString("commandId")
                    val recovered = commands[commandId]

                    if (recovered == null) {
                        orphanedRecordCount++
                        continue
                    }

                    try {
                        recovered.decision = ArgusDecision(
                            commandId = commandId,
                            status = ArgusDecisionStatus.valueOf(
                                record.getString("status")
                            ),
                            decidedAt = record.getLong("decidedAt"),
                            reason = record.getString("reason")
                        )
                    } catch (exception: Exception) {
                        orphanedRecordCount++
                    }
                }

                "RESULT" -> {
                    val commandId = record.optString("commandId")
                    val recovered = commands[commandId]

                    if (recovered == null) {
                        orphanedRecordCount++
                        continue
                    }

                    try {
                        recovered.result = ArgusResult(
                            commandId = commandId,
                            status = ArgusResultStatus.valueOf(
                                record.getString("status")
                            ),
                            recordedAt = record.getLong("recordedAt"),
                            description = record.getString("description"),
                            errorDetails = if (record.has("errorDetails")) {
                                record.getString("errorDetails")
                            } else {
                                null
                            }
                        )
                    } catch (exception: Exception) {
                        orphanedRecordCount++
                    }
                }
            }
        }

        val recoveredCommands = commands.values.map { recovered ->
            ArgusRecoveredCommand(
                command = recovered.command,
                triggeredByEventId = recovered.triggeredByEventId,
                decision = recovered.decision,
                result = recovered.result,
                state = determineState(recovered)
            )
        }

        return ArgusRecoveryReport(
            commands = recoveredCommands,
            malformedLineNumbers = log.malformedLineNumbers,
            unsupportedSchemaLineNumbers = log.unsupportedSchemaLineNumbers,
            orphanedRecordCount = orphanedRecordCount,
            unreadableCommandRecordCount = unreadableCommandRecordCount,
            duplicateCommandCount = duplicateCommandCount
        )
    }

    /**
     * Восстанавливает конкретный тип команды.
     */
    private fun decodeCommand(record: JSONObject): ArgusCommand {
        val commandId = record.getString("commandId")
        val createdAt = record.getLong("createdAt")
        val reason = record.getString("reason")

        return when (record.getString("commandType")) {

            "RESEARCH" -> ResearchCommand(
                commandId = commandId,
                createdAt = createdAt,
                reason = reason,
                researchTopic = record.getString("researchTopic"),
                objective = record.getString("objective")
            )

            "MEMORY_UPDATE" -> MemoryUpdateCommand(
                commandId = commandId,
                createdAt = createdAt,
                reason = reason,
                memoryType = record.getString("memoryType"),
                content = record.getString("content")
            )

            "WORKSHOP_CHANGE" -> WorkshopChangeCommand(
                commandId = commandId,
                createdAt = createdAt,
                reason = reason,
                target = record.getString("target"),
                proposedChange = record.getString("proposedChange")
            )

            "USER_COMMUNICATION" -> UserCommunicationCommand(
                commandId = commandId,
                createdAt = createdAt,
                reason = reason,
                message = record.getString("message"),
                urgency = CommunicationUrgency.valueOf(
                    record.getString("urgency")
                )
            )

            else -> throw IllegalArgumentException(
                "Неизвестный тип команды: ${record.optString("commandType")}"
            )
        }
    }

    /**
     * Определяет безопасное состояние команды.
     */
    private fun determineState(
        recovered: MutableRecoveredCommand
    ): ArgusRecoveredCommandState {

        val decision = recovered.decision
        val result = recovered.result

        if (decision == null) {
            return if (result == null) {
                ArgusRecoveredCommandState.AWAITING_CONSTITUTION_REVIEW
            } else {
                ArgusRecoveredCommandState.INCONSISTENT_HISTORY
            }
        }

        return when (decision.status) {

            ArgusDecisionStatus.REJECTED -> {
                when (result?.status) {
                    null, ArgusResultStatus.REJECTED ->
                        ArgusRecoveredCommandState.REJECTED

                    else ->
                        ArgusRecoveredCommandState.INCONSISTENT_HISTORY
                }
            }

            ArgusDecisionStatus.REQUIRES_AUTHORIZATION -> {
                when (result?.status) {
                    null, ArgusResultStatus.AWAITING_AUTHORIZATION ->
                        ArgusRecoveredCommandState.AWAITING_USER_AUTHORIZATION

                    ArgusResultStatus.CANCELLED ->
                        ArgusRecoveredCommandState.CANCELLED

                    else ->
                        ArgusRecoveredCommandState.INCONSISTENT_HISTORY
                }
            }

            ArgusDecisionStatus.APPROVED -> {
                when (result?.status) {
                    null ->
                        ArgusRecoveredCommandState.EXECUTION_OUTCOME_UNKNOWN

                    ArgusResultStatus.SUCCESS ->
                        ArgusRecoveredCommandState.SUCCEEDED

                    ArgusResultStatus.FAILED ->
                        ArgusRecoveredCommandState.FAILED

                    ArgusResultStatus.CANCELLED ->
                        ArgusRecoveredCommandState.CANCELLED

                    else ->
                        ArgusRecoveredCommandState.INCONSISTENT_HISTORY
                }
            }
        }
    }

    private class MutableRecoveredCommand(
        val command: ArgusCommand,
        val triggeredByEventId: String,
        var decision: ArgusDecision? = null,
        var result: ArgusResult? = null
    )
}
