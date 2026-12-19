package app.treatlist.ru.argus.core

import app.treatlist.ru.argus.storage.ArgusLogReadResult
import app.treatlist.ru.argus.storage.ArgusLogRecovery
import app.treatlist.ru.argus.storage.ArgusRecoveredCommandState
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArgusCoreTest {

    @Test
    fun approvedCommandIsExecutedAndRecorded() = runBlocking {
        val command = createResearchCommand()
        val sink = RecordingEventSink()
        val executor = RecordingExecutor()

        val core = createCore(
            command = command,
            decisionStatus = ArgusDecisionStatus.APPROVED,
            sink = sink,
            executor = executor
        )

        val results = core.processEvent(createEvent())

        assertEquals(1, executor.executionCount)
        assertEquals(ArgusResultStatus.SUCCESS, results.single().status)
        assertEquals(
            listOf("event", "command", "decision", "result"),
            sink.operations
        )
        assertEquals(
            "event-1",
            sink.recordedCommands.single().second
        )
    }

    @Test
    fun rejectedCommandIsNotExecuted() = runBlocking {
        val command = createResearchCommand()
        val sink = RecordingEventSink()
        val executor = RecordingExecutor()

        val core = createCore(
            command = command,
            decisionStatus = ArgusDecisionStatus.REJECTED,
            sink = sink,
            executor = executor
        )

        val results = core.processEvent(createEvent())

        assertEquals(0, executor.executionCount)
        assertEquals(ArgusResultStatus.REJECTED, results.single().status)
        assertEquals(
            listOf("event", "command", "decision", "result"),
            sink.operations
        )
    }

    @Test
    fun approvedCommandWithoutResultIsRecoveredAsUnknown() {
        val commandRecord = JSONObject()
            .put("schemaVersion", 1)
            .put("recordType", "COMMAND")
            .put("loggedAt", 100L)
            .put("commandId", "command-1")
            .put("triggeredByEventId", "event-1")
            .put("createdAt", 100L)
            .put("reason", "Тест восстановления")
            .put("commandType", "RESEARCH")
            .put("researchTopic", "Тест")
            .put("objective", "Проверка восстановления")

        val decisionRecord = JSONObject()
            .put("schemaVersion", 1)
            .put("recordType", "DECISION")
            .put("loggedAt", 101L)
            .put("commandId", "command-1")
            .put("status", "APPROVED")
            .put("decidedAt", 101L)
            .put("reason", "Разрешено")

        val log = ArgusLogReadResult(
            records = listOf(commandRecord, decisionRecord),
            malformedLineNumbers = emptyList(),
            unsupportedSchemaLineNumbers = emptyList(),
            totalLines = 2
        )

        val report = ArgusLogRecovery.recover(log)
        val recovered = report.commands.single()

        assertEquals(
            ArgusRecoveredCommandState.EXECUTION_OUTCOME_UNKNOWN,
            recovered.state
        )
        assertNull(recovered.result)
        assertEquals("command-1", recovered.command.commandId)
    }

    private fun createCore(
        command: ArgusCommand,
        decisionStatus: ArgusDecisionStatus,
        sink: RecordingEventSink,
        executor: RecordingExecutor
    ): ArgusCore {

        val intelligence = object : ArgusIntelligence {
            override suspend fun analyze(
                event: ArgusEvent
            ): List<ArgusCommand> {
                return listOf(command)
            }
        }

        val guard = object : ArgusConstitutionGuard {
            override suspend fun evaluate(
                command: ArgusCommand
            ): ArgusDecision {
                return ArgusDecision(
                    commandId = command.commandId,
                    status = decisionStatus,
                    decidedAt = 200L,
                    reason = "Тестовое решение"
                )
            }
        }

        return ArgusCore(
            intelligence = intelligence,
            constitutionGuard = guard,
            executor = executor,
            eventSink = sink
        )
    }

    private fun createEvent() = UserRequestReceived(
        eventId = "event-1",
        occurredAt = 50L,
        request = "Провести исследование"
    )

    private fun createResearchCommand() = ResearchCommand(
        commandId = "command-1",
        createdAt = 100L,
        reason = "Проверка ядра",
        researchTopic = "Тестирование АРГУСа",
        objective = "Проверить обработку команды"
    )

    private class RecordingEventSink : ArgusEventSink {
        val operations = mutableListOf<String>()

        val recordedCommands =
            mutableListOf<Pair<ArgusCommand, String>>()

        override suspend fun recordEvent(event: ArgusEvent) {
            operations.add("event")
        }

        override suspend fun recordCommand(
            command: ArgusCommand,
            triggeredByEventId: String
        ) {
            operations.add("command")
            recordedCommands.add(command to triggeredByEventId)
        }

        override suspend fun recordDecision(decision: ArgusDecision) {
            operations.add("decision")
        }

        override suspend fun recordResult(result: ArgusResult) {
            operations.add("result")
        }
    }

    private class RecordingExecutor : ArgusCommandExecutor {
        var executionCount = 0

        override suspend fun execute(command: ArgusCommand): ArgusResult {
            executionCount++

            return ArgusResult(
                commandId = command.commandId,
                status = ArgusResultStatus.SUCCESS,
                recordedAt = 300L,
                description = "Выполнено в тесте"
            )
        }
    }
}
