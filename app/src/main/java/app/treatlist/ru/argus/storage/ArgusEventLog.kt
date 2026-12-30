package app.treatlist.ru.argus.storage

import android.content.Context
import app.treatlist.ru.argus.core.ArgusDecision
import app.treatlist.ru.argus.core.ArgusCommand
import app.treatlist.ru.argus.core.MemoryUpdateCommand
import app.treatlist.ru.argus.core.ResearchCommand
import app.treatlist.ru.argus.core.UserCommunicationCommand
import app.treatlist.ru.argus.core.WorkshopChangeCommand
import app.treatlist.ru.argus.core.ArgusEvent
import app.treatlist.ru.argus.core.ArgusConversationReset
import app.treatlist.ru.argus.core.ArgusConversationTurnRecorded
import app.treatlist.ru.argus.core.ArgusEventSink
import app.treatlist.ru.argus.core.ArgusResult
import app.treatlist.ru.argus.core.ArgusStarted
import app.treatlist.ru.argus.core.ArgusModuleFailure
import app.treatlist.ru.argus.core.ScheduledCheckRequested
import app.treatlist.ru.argus.core.UserRequestReceived
import app.treatlist.ru.argus.core.WorkshopStateChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

/**
 * Результат чтения журнала АРГУСа.
 */
data class ArgusLogReadResult(
    val records: List<JSONObject>,
    val malformedLineNumbers: List<Int>,
    val unsupportedSchemaLineNumbers: List<Int>,
    val totalLines: Int
) {
    val hasMalformedRecords: Boolean
        get() = malformedLineNumbers.isNotEmpty()
}

/**
 * Один восстановленный обмен репликами.
 */
data class ArgusConversationTurnRecord(
    val occurredAt: Long,
    val userMessage: String,
    val assistantMessage: String
)

/**
 * Постоянный журнал событий АРГУСа.
 *
 * Каждая запись сохраняется отдельной строкой JSON.
 * Новые записи добавляются в конец файла.
 */
class ArgusEventLog(context: Context) : ArgusEventSink {

    private val logFile = File(
        context.applicationContext.filesDir,
        FILE_NAME
    )

    /**
     * Сохраняет событие.
     */
    override suspend fun recordEvent(event: ArgusEvent) {
        require(event.eventId.isNotBlank()) {
            "Идентификатор события не может быть пустым."
        }

        val record = createRecord("EVENT")
            .put("eventId", event.eventId)
            .put("occurredAt", event.occurredAt)
            .put("source", event.source.name)

        when (event) {
            is ArgusStarted -> {
                record.put("eventType", "ARGUS_STARTED")
            }

            is UserRequestReceived -> {
                record.put("eventType", "USER_REQUEST_RECEIVED")
                record.put("request", event.request)
            }

            is ArgusConversationTurnRecorded -> {
                record.put("eventType", "ARGUS_CONVERSATION_TURN_RECORDED")
                record.put("conversationId", event.conversationId)
                record.put("userMessage", event.userMessage)
                record.put("assistantMessage", event.assistantMessage)
            }

            is ArgusConversationReset -> {
                record.put("eventType", "ARGUS_CONVERSATION_RESET")
                record.put("conversationId", event.conversationId)
            }

            is WorkshopStateChanged -> {
                record.put("eventType", "WORKSHOP_STATE_CHANGED")
                record.put("entity", event.entity)
                record.put("changeDescription", event.changeDescription)
            }

            is ScheduledCheckRequested -> {
                record.put("eventType", "SCHEDULED_CHECK_REQUESTED")
                record.put("taskId", event.taskId)
            }

            is ArgusModuleFailure -> {
                record.put("eventType", "ARGUS_MODULE_FAILURE")
                record.put("moduleName", event.moduleName)
                record.put("errorDescription", event.errorDescription)
            }
        }

        appendRecord(record)
    }

    /**
     * Сохраняет полное предложение команды
     * и идентификатор события, которое его вызвало.
     */
    override suspend fun recordCommand(
        command: ArgusCommand,
        triggeredByEventId: String
    ) {
        require(command.commandId.isNotBlank()) {
            "Идентификатор команды не может быть пустым."
        }
        require(triggeredByEventId.isNotBlank()) {
            "Идентификатор исходного события не может быть пустым."
        }

        val record = createRecord("COMMAND")
            .put("commandId", command.commandId)
            .put("triggeredByEventId", triggeredByEventId)
            .put("createdAt", command.createdAt)
            .put("reason", command.reason)

        when (command) {
            is ResearchCommand -> {
                record.put("commandType", "RESEARCH")
                record.put("researchTopic", command.researchTopic)
                record.put("objective", command.objective)
            }

            is MemoryUpdateCommand -> {
                record.put("commandType", "MEMORY_UPDATE")
                record.put("memoryType", command.memoryType)
                record.put("content", command.content)
            }

            is WorkshopChangeCommand -> {
                record.put("commandType", "WORKSHOP_CHANGE")
                record.put("target", command.target)
                record.put("proposedChange", command.proposedChange)
            }

            is UserCommunicationCommand -> {
                record.put("commandType", "USER_COMMUNICATION")
                record.put("message", command.message)
                record.put("urgency", command.urgency.name)
            }
        }

        appendRecord(record)
    }

    /**
     * Сохраняет решение конституционного контроля.
     */
    override suspend fun recordDecision(decision: ArgusDecision) {
        require(decision.commandId.isNotBlank()) {
            "Идентификатор команды не может быть пустым."
        }

        val record = createRecord("DECISION")
            .put("commandId", decision.commandId)
            .put("status", decision.status.name)
            .put("decidedAt", decision.decidedAt)
            .put("reason", decision.reason)

        appendRecord(record)
    }

    /**
     * Сохраняет результат обработки команды.
     */
    override suspend fun recordResult(result: ArgusResult) {
        require(result.commandId.isNotBlank()) {
            "Идентификатор команды не может быть пустым."
        }

        val record = createRecord("RESULT")
            .put("commandId", result.commandId)
            .put("status", result.status.name)
            .put("recordedAt", result.recordedAt)
            .put("description", result.description)

        result.errorDetails?.let {
            record.put("errorDetails", it)
        }

        appendRecord(record)
    }

    /**
     * Восстанавливает активную историю диалога.
     *
     * Берёт только записи после последнего события сброса
     * указанного диалога. Исходный журнал не изменяется.
     */
    suspend fun readConversationTurns(
        conversationId: String
    ): List<ArgusConversationTurnRecord> {
        require(conversationId.isNotBlank()) {
            "Идентификатор диалога не может быть пустым."
        }

        val log = readRecords()

        val lastResetIndex = log.records.indexOfLast { record ->
            record.optInt("schemaVersion", -1) == SCHEMA_VERSION &&
                record.optString("recordType") == "EVENT" &&
                record.optString("eventType") == "ARGUS_CONVERSATION_RESET" &&
                record.optString("conversationId") == conversationId
        }

        return log.records.mapIndexedNotNull { index, record ->
            if (index <= lastResetIndex) {
                return@mapIndexedNotNull null
            }

            val isConversationTurn =
                record.optInt("schemaVersion", -1) == SCHEMA_VERSION &&
                    record.optString("recordType") == "EVENT" &&
                    record.optString("eventType") ==
                    "ARGUS_CONVERSATION_TURN_RECORDED" &&
                    record.optString("conversationId") == conversationId

            if (!isConversationTurn) {
                return@mapIndexedNotNull null
            }

            val userMessage = record.optString("userMessage")
            val assistantMessage = record.optString("assistantMessage")

            if (userMessage.isBlank() || assistantMessage.isBlank()) {
                return@mapIndexedNotNull null
            }

            ArgusConversationTurnRecord(
                occurredAt = record.optLong(
                    "occurredAt",
                    record.optLong("loggedAt")
                ),
                userMessage = userMessage,
                assistantMessage = assistantMessage
            )
        }
    }

    /**
     * Читает журнал без изменения исходного файла.
     *
     * Повреждённые строки отмечаются, но не удаляются.
     * Записи с неизвестной версией схемы сохраняются
     * в результате чтения для будущей миграции.
     */
    suspend fun readRecords(): ArgusLogReadResult {
        return withContext(Dispatchers.IO) {
            synchronized(FILE_LOCK) {

                if (!logFile.exists()) {
                    return@synchronized ArgusLogReadResult(
                        records = emptyList(),
                        malformedLineNumbers = emptyList(),
                        unsupportedSchemaLineNumbers = emptyList(),
                        totalLines = 0
                    )
                }

                val records = mutableListOf<JSONObject>()
                val malformedLines = mutableListOf<Int>()
                val unsupportedSchemaLines = mutableListOf<Int>()

                var lineNumber = 0

                FileInputStream(logFile)
                    .bufferedReader(StandardCharsets.UTF_8)
                    .use { reader ->

                        while (true) {
                            val line = reader.readLine() ?: break
                            lineNumber++

                            if (line.isBlank()) {
                                malformedLines.add(lineNumber)
                                continue
                            }

                            val record = try {
                                JSONObject(line)
                            } catch (exception: Exception) {
                                malformedLines.add(lineNumber)
                                continue
                            }

                            val hasRequiredFields =
                                record.has("schemaVersion") &&
                                record.has("recordType") &&
                                record.has("loggedAt")

                            if (!hasRequiredFields) {
                                malformedLines.add(lineNumber)
                                continue
                            }

                            val version = record.optInt("schemaVersion", -1)

                            if (version != SCHEMA_VERSION) {
                                unsupportedSchemaLines.add(lineNumber)
                            }

                            records.add(record)
                        }
                    }

                ArgusLogReadResult(
                    records = records,
                    malformedLineNumbers = malformedLines,
                    unsupportedSchemaLineNumbers = unsupportedSchemaLines,
                    totalLines = lineNumber
                )
            }
        }
    }

    /**
     * Создаёт общую часть записи.
     */
    private fun createRecord(recordType: String): JSONObject {
        return JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("recordType", recordType)
            .put("loggedAt", System.currentTimeMillis())
    }

    /**
     * Добавляет запись в конец журнала.
     */
    private suspend fun appendRecord(record: JSONObject) {
        withContext(Dispatchers.IO) {
            synchronized(FILE_LOCK) {
                logFile.parentFile?.mkdirs()

                FileOutputStream(logFile, true).use { output ->
                    val line = record.toString() + "\n"
                    output.write(line.toByteArray(StandardCharsets.UTF_8))
                    output.fd.sync()
                }
            }
        }
    }

    companion object {
        private const val FILE_NAME = "argus-event-log.jsonl"
        private const val SCHEMA_VERSION = 1

        /**
         * Общая блокировка экземпляров журнала
         * внутри одного процесса приложения.
         */
        private val FILE_LOCK = Any()
    }
}
