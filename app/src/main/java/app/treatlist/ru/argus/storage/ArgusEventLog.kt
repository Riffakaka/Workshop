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
import app.treatlist.ru.argus.memory.ArgusMemoryItem
import app.treatlist.ru.argus.memory.ArgusMemoryOrigin
import app.treatlist.ru.argus.memory.ArgusMemoryRepository
import app.treatlist.ru.argus.memory.ArgusMemoryState
import app.treatlist.ru.argus.memory.ArgusMemoryType
import org.json.JSONArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.math.BigDecimal
import java.nio.charset.StandardCharsets

/**
 * Результат чтения журнала АРГУСа.
 */
data class ArgusLogReadResult(
    val records: List<JSONObject>,
    val malformedLineNumbers: List<Int>,
    val unsupportedSchemaLineNumbers: List<Int>,
    val totalLines: Int,
    val invalidMemorySnapshotLineNumbers: List<Int> = emptyList(),
    val invalidMemoryHistoryIds: List<String> = emptyList(),
    val unattributedInvalidMemorySnapshotLineNumbers: List<Int> = emptyList()
) {
    val hasMalformedRecords: Boolean
        get() = malformedLineNumbers.isNotEmpty()

    val hasInvalidMemorySnapshots: Boolean
        get() = invalidMemorySnapshotLineNumbers.isNotEmpty()

    val hasInvalidMemoryHistories: Boolean
        get() = invalidMemoryHistoryIds.isNotEmpty()

    val hasUnattributedInvalidMemorySnapshots: Boolean
        get() = unattributedInvalidMemorySnapshotLineNumbers.isNotEmpty()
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
class ArgusEventLog private constructor(
    private val logFile: File,
    @Suppress("UNUSED_PARAMETER") constructorMarker: Unit
) : ArgusEventSink, ArgusMemoryRepository {

    constructor(context: Context) : this(
        File(context.applicationContext.filesDir, FILE_NAME),
        Unit
    )

    internal constructor(logFile: File) : this(logFile, Unit)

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
     * Добавляет новую неизменяемую ревизию воспоминания.
     *
     * Первая ревизия имеет номер 1.
     * Каждая следующая ревизия должна идти строго по порядку.
     */
    override suspend fun appendSnapshot(item: ArgusMemoryItem) {
        MEMORY_WRITE_MUTEX.lock()
        try {
            val log = readRecords()
            check(!log.hasUnattributedInvalidMemorySnapshots) {
                "Запись памяти заблокирована: повреждённый снимок без ID."
            }
            check(item.memoryId !in log.invalidMemoryHistoryIds) {
                "История воспоминания '${item.memoryId}' повреждена."
            }
            val snapshots = decodeMemoryHistory(log.records, item.memoryId)
            val previous = snapshots.lastOrNull()

            if (previous == null) {
                require(item.revision == 1) {
                    "Первичная ревизия воспоминания должна иметь номер 1."
                }
            } else {
                require(item.revision == previous.revision + 1) {
                    "Нарушена последовательность ревизий воспоминания."
                }
                require(item.createdAt == previous.createdAt) {
                    "Дата создания воспоминания не может изменяться."
                }
                require(item.updatedAt >= previous.updatedAt) {
                    "Время обновления воспоминания не может двигаться назад."
                }
                require(item.type == previous.type) {
                    "Тип воспоминания нельзя менять без отдельной операции."
                }
                require(item.origin == previous.origin) {
                    "Происхождение воспоминания нельзя менять."
                }
                require(
                    previous.origin != ArgusMemoryOrigin.USER_STATEMENT ||
                        item.evidence == previous.evidence
                ) {
                    "Исходное подтверждение прямого высказывания пользователя нельзя изменять."
                }
            }

            val tags = JSONArray()
            item.tags.forEach { tags.put(it) }

            val relatedIds = JSONArray()
            item.relatedMemoryIds.forEach { relatedIds.put(it) }

            val record = createRecord("MEMORY_SNAPSHOT")
                .put("memoryId", item.memoryId)
                .put("memoryType", item.type.name)
                .put("content", item.content)
                .put("origin", item.origin.name)
                .put("evidence", item.evidence ?: JSONObject.NULL)
                .put("sourceReference", item.sourceReference ?: JSONObject.NULL)
                .put("confidence", item.confidence)
                .put("tags", tags)
                .put("relatedMemoryIds", relatedIds)
                .put("createdAt", item.createdAt)
                .put("updatedAt", item.updatedAt)
                .put("revision", item.revision)
                .put("state", item.state.name)
                .put("recordedBy", item.recordedBy.name)

            appendRecord(record)
        } finally {
            MEMORY_WRITE_MUTEX.unlock()
        }
    }

    /**
     * Читает последние ревизии всех воспоминаний.
     *
     * История старых ревизий остаётся в исходном журнале.
     */
    override suspend fun readLatest(
        includeArchived: Boolean
    ): List<ArgusMemoryItem> {
        val log = readRecords()
        check(!log.hasUnattributedInvalidMemorySnapshots) {
            "Чтение памяти заблокировано: повреждённый снимок без ID."
        }

        val memoryIds = log.records.asSequence()
            .filter { record ->
                record.optInt("schemaVersion", -1) == SCHEMA_VERSION &&
                    record.optString("recordType") == "MEMORY_SNAPSHOT"
            }
            .mapNotNull { record ->
                record.optString("memoryId")
                    .takeIf { it.isNotBlank() && it != "null" }
            }
            .distinct()
            .toList()

        val latest = memoryIds.mapNotNull { memoryId ->
            if (memoryId in log.invalidMemoryHistoryIds) {
                return@mapNotNull null
            }
            try {
                decodeMemoryHistory(log.records, memoryId).lastOrNull()
            } catch (_: IllegalStateException) {
                // Повреждённая история не считается достоверной.
                // Остальные воспоминания продолжают загружаться.
                null
            }
        }

        return latest.filter {
            includeArchived || it.state == ArgusMemoryState.ACTIVE
        }
    }

    /**
     * Возвращает все сохранённые ревизии воспоминания.
     */
    override suspend fun readHistory(
        memoryId: String
    ): List<ArgusMemoryItem> {
        require(memoryId.isNotBlank()) {
            "Идентификатор воспоминания не может быть пустым."
        }

        val log = readRecords()
        check(!log.hasUnattributedInvalidMemorySnapshots) {
            "Чтение памяти заблокировано: повреждённый снимок без ID."
        }
        check(memoryId !in log.invalidMemoryHistoryIds) {
            "История воспоминания '$memoryId' повреждена."
        }
        return decodeMemoryHistory(log.records, memoryId)
    }

    /**
     * Загружает и проверяет полную историю одного воспоминания.
     *
     * Записи проверяются в порядке их появления в журнале:
     * ревизии должны идти строго от 1 без пропусков и повторов.
     */
    private fun decodeMemoryHistory(
        records: List<JSONObject>,
        memoryId: String
    ): List<ArgusMemoryItem> {
        val memoryRecords = records.filter { record ->
            record.optInt("schemaVersion", -1) == SCHEMA_VERSION &&
                record.optString("recordType") == "MEMORY_SNAPSHOT" &&
                record.optString("memoryId") == memoryId
        }

        val snapshots = memoryRecords.map { record ->
            try {
                decodeMemoryItem(record)
            } catch (exception: Exception) {
                throw IllegalStateException(
                    "История воспоминания '$memoryId' повреждена: " +
                        "обнаружен некорректный снимок.",
                    exception
                )
            }
        }

        if (!hasValidMemoryHistorySequence(snapshots)) {
            throw IllegalStateException(
                "История воспоминания '$memoryId' повреждена: " +
                    "обнаружен пропуск, дубликат или нарушение " +
                    "неизменяемых полей ревизии."
            )
        }

        return snapshots
    }

    /**
     * Проверяет последовательность и неизменяемые поля истории.
     */
    private fun hasValidMemoryHistorySequence(
        snapshots: List<ArgusMemoryItem>
    ): Boolean {
        if (snapshots.isEmpty()) return true

        val first = snapshots.first()

        return snapshots.withIndex().all { (index, snapshot) ->
            snapshot.revision == index + 1 &&
                snapshot.memoryId == first.memoryId &&
                snapshot.type == first.type &&
                snapshot.origin == first.origin &&
                snapshot.createdAt == first.createdAt &&
                (
                    index == 0 ||
                        snapshot.updatedAt >= snapshots[index - 1].updatedAt
                ) &&
                (
                    first.origin != ArgusMemoryOrigin.USER_STATEMENT ||
                        snapshot.evidence == first.evidence
                )
        }
    }

    /**
     * Читает числовое поле без преобразования строк в числа.
     */
    private fun requireNumber(record: JSONObject, field: String): Number {
        return record.opt(field) as? Number
            ?: throw IllegalArgumentException(
                "Поле '$field' должно содержать числовое значение."
            )
    }

    /**
     * Читает целое число без потери дробной части и переполнения.
     */
    private fun requireExactLong(record: JSONObject, field: String): Long {
        return BigDecimal(
            requireNumber(record, field).toString()
        ).longValueExact()
    }

    private fun requireExactInt(record: JSONObject, field: String): Int {
        val value = requireExactLong(record, field)

        require(value >= Int.MIN_VALUE.toLong() &&
            value <= Int.MAX_VALUE.toLong()) {
            "Поле '$field' выходит за диапазон Int."
        }

        return value.toInt()
    }

    /**
     * Восстанавливает снимок воспоминания из JSON.
     */
    private fun decodeMemoryItem(record: JSONObject): ArgusMemoryItem {
        val tagsJson = record.getJSONArray("tags")
        val tags = buildList {
            for (index in 0 until tagsJson.length()) {
                add(tagsJson.getString(index))
            }
        }

        val relatedJson = record.getJSONArray("relatedMemoryIds")
        val relatedIds = buildList {
            for (index in 0 until relatedJson.length()) {
                add(relatedJson.getString(index))
            }
        }

        val evidenceValue = record.opt("evidence")
        val evidence = if (
            evidenceValue == null || evidenceValue === JSONObject.NULL
        ) {
            null
        } else {
            evidenceValue.toString()
        }

        val sourceValue = record.opt("sourceReference")
        val sourceReference = if (
            sourceValue == null || sourceValue === JSONObject.NULL
        ) {
            null
        } else {
            sourceValue.toString()
        }

        return ArgusMemoryItem(
            memoryId = record.getString("memoryId"),
            type = ArgusMemoryType.valueOf(
                record.getString("memoryType")
            ),
            content = record.getString("content"),
            origin = ArgusMemoryOrigin.valueOf(
                record.getString("origin")
            ),
            evidence = evidence,
            sourceReference = sourceReference,
            confidence = requireNumber(record, "confidence").toDouble(),
            tags = tags,
            relatedMemoryIds = relatedIds,
            createdAt = requireExactLong(record, "createdAt"),
            updatedAt = requireExactLong(record, "updatedAt"),
            revision = requireExactInt(record, "revision"),
            state = ArgusMemoryState.valueOf(
                record.getString("state")
            ),
            recordedBy = app.treatlist.ru.argus.core.ArgusEventSource.valueOf(
                record.getString("recordedBy")
            )
        )
    }

    /**
     * Читает журнал без изменения исходного файла.
     *
     * Повреждённые строки отмечаются, но не удаляются.
     * Записи с неизвестной версией схемы сохраняются
     * в результате чтения для будущей миграции.
     */

    /**
     * Поле непосредственно из корневого JSON-объекта.
     * Список сохраняет повторяющиеся ключи.
     */
    private data class RootJsonField(
        val name: String,
        val rawValue: String,
        val decodedValue: String?,
        val complete: Boolean
    )

    /**
     * Извлекает только поля корневого объекта.
     *
     * Разбор намеренно терпим к обрыву строки:
     * незавершённое корневое строковое значение сохраняется,
     * чтобы диагностика могла распознать оборванный recordType.
     */
    private fun extractRootJsonFields(source: String): List<RootJsonField> {
        val fields = mutableListOf<RootJsonField>()

        fun skipWhitespace(from: Int): Int {
            var index = from
            while (index < source.length && source[index].isWhitespace()) {
                index++
            }
            return index
        }

        fun scanString(start: Int): Pair<Int, Boolean> {
            var index = start + 1
            var escaped = false

            while (index < source.length) {
                val char = source[index]
                if (escaped) {
                    escaped = false
                } else {
                    when (char) {
                        '\\' -> escaped = true
                        '"' -> return (index + 1) to true
                    }
                }
                index++
            }

            return source.length to false
        }

        fun decodeString(raw: String, complete: Boolean): String? {
            if (!raw.startsWith("\"")) return null

            if (!complete) {
                return raw.substring(1)
            }

            return try {
                JSONTokener(raw).nextValue() as? String
            } catch (_: Exception) {
                null
            }
        }

        fun decodePartialJsonString(raw: String): String {
            val decoded = StringBuilder()
            var cursor = 0

            while (cursor < raw.length) {
                val char = raw[cursor++]
                if (char != '\\') {
                    decoded.append(char)
                    continue
                }

                if (cursor >= raw.length) break

                when (val escape = raw[cursor++]) {
                    '"' -> decoded.append('"')
                    '\\' -> decoded.append('\\')
                    '/' -> decoded.append('/')
                    'b' -> decoded.append('\b')
                    'f' -> decoded.append('\u000C')
                    'n' -> decoded.append('\n')
                    'r' -> decoded.append('\r')
                    't' -> decoded.append('\t')
                    'u' -> {
                        if (cursor + 4 > raw.length) break
                        val codeUnit = raw.substring(cursor, cursor + 4)
                            .toIntOrNull(16) ?: break
                        decoded.append(codeUnit.toChar())
                        cursor += 4
                    }
                    else -> break
                }
            }

            return decoded.toString()
        }

        var index = skipWhitespace(0)
        if (index >= source.length || source[index] != '{') {
            return emptyList()
        }
        index++

        while (index < source.length) {
            index = skipWhitespace(index)
            if (index >= source.length || source[index] == '}') break
            if (source[index] != '"') break

            val keyStart = index
            val (keyEnd, keyComplete) = scanString(keyStart)
            if (!keyComplete) {
                val partialKey = decodePartialJsonString(source.substring(keyStart + 1))
                if (partialKey.isNotEmpty() && "recordType".startsWith(partialKey)) {
                    fields.add(
                        RootJsonField(
                            name = "recordType",
                            rawValue = "",
                            decodedValue = null,
                            complete = false
                        )
                    )
                }
                break
            }

            val key = decodeString(
                source.substring(keyStart, keyEnd),
                true
            ) ?: break

            index = skipWhitespace(keyEnd)
            if (index >= source.length || source[index] != ':') {
                fields.add(RootJsonField(key, "", null, false))
                break
            }
            index = skipWhitespace(index + 1)

            if (index >= source.length) {
                fields.add(RootJsonField(key, "", null, false))
                break
            }

            val valueStart = index
            var valueEnd = index
            var valueComplete = false

            when (source[index]) {
                '"' -> {
                    val result = scanString(index)
                    valueEnd = result.first
                    valueComplete = result.second
                }

                '{', '[' -> {
                    val stack = mutableListOf<Char>()
                    var inString = false
                    var escaped = false
                    var cursor = index

                    while (cursor < source.length) {
                        val char = source[cursor]

                        if (inString) {
                            if (escaped) {
                                escaped = false
                            } else {
                                when (char) {
                                    '\\' -> escaped = true
                                    '"' -> inString = false
                                }
                            }
                        } else {
                            when (char) {
                                '"' -> inString = true
                                '{' -> stack.add('}')
                                '[' -> stack.add(']')
                                '}', ']' -> {
                                    if (stack.lastOrNull() != char) break
                                    stack.removeAt(stack.lastIndex)
                                    if (stack.isEmpty()) {
                                        cursor++
                                        valueComplete = true
                                        break
                                    }
                                }
                            }
                        }
                        cursor++
                    }

                    valueEnd = cursor
                }

                else -> {
                    while (
                        valueEnd < source.length &&
                        source[valueEnd] != ',' &&
                        source[valueEnd] != '}'
                    ) {
                        valueEnd++
                    }
                    while (
                        valueEnd > valueStart &&
                        source[valueEnd - 1].isWhitespace()
                    ) {
                        valueEnd--
                    }
                    valueComplete = valueEnd > valueStart
                }
            }

            val rawValue = source.substring(valueStart, valueEnd)
            fields.add(
                RootJsonField(
                    name = key,
                    rawValue = rawValue,
                    decodedValue = decodeString(rawValue, valueComplete),
                    complete = valueComplete
                )
            )

            index = skipWhitespace(valueEnd)
            if (index >= source.length) break
            if (source[index] == ',') {
                index++
                continue
            }
            if (source[index] == '}') break
            break
        }

        return fields
    }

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
                val invalidMemorySnapshotLines = mutableListOf<Int>()
                val unattributedInvalidMemorySnapshotLines = mutableListOf<Int>()
                val memorySnapshotsById = linkedMapOf<String, MutableList<ArgusMemoryItem>>()
                val invalidMemoryHistoryIds = linkedSetOf<String>()

                fun markInvalidMemorySnapshot(
                    rootFields: List<RootJsonField>,
                    number: Int
                ) {
                    invalidMemorySnapshotLines.add(number)

                    val memoryIds = rootFields
                        .filter { it.name == "memoryId" }
                        .mapNotNull { field ->
                            field.decodedValue
                                ?.takeIf { it.isNotBlank() && it != "null" }
                        }
                        .distinct()

                    if (memoryIds.size == 1) {
                        invalidMemoryHistoryIds.add(memoryIds.single())
                    } else {
                        unattributedInvalidMemorySnapshotLines.add(number)
                        invalidMemoryHistoryIds.addAll(memoryIds)
                    }
                }

                var lineNumber = 0

                FileInputStream(logFile)
                    .bufferedReader(StandardCharsets.UTF_8)
                    .use { reader ->

                        while (true) {
                            val line = reader.readLine() ?: break
                            lineNumber++

                            val rootFields = extractRootJsonFields(line)
                            val rootRecordTypes = rootFields
                                .filter { it.name == "recordType" }

                            if (line.isBlank()) {
                                malformedLines.add(lineNumber)
                                markInvalidMemorySnapshot(rootFields, lineNumber)
                                continue
                            }

                            val record = try {
                                JSONObject(line)
                            } catch (_: Exception) {
                                malformedLines.add(lineNumber)

                                val possibleRecordTypes = rootRecordTypes
                                    .mapNotNull { it.decodedValue }

                                val mayBeMemorySnapshot =
                                    rootRecordTypes.size != 1 ||
                                        possibleRecordTypes.isEmpty() ||
                                        possibleRecordTypes.any { possibleRecordType ->
                                            "MEMORY_SNAPSHOT".startsWith(possibleRecordType) ||
                                                possibleRecordType.startsWith("MEMORY_SNAPSHOT")
                                        }

                                if (mayBeMemorySnapshot) {
                                    markInvalidMemorySnapshot(rootFields, lineNumber)
                                }
                                continue
                            }

                            val schemaFields = rootFields.filter {
                                it.name == "schemaVersion"
                            }
                            val recordTypeFields = rootFields.filter {
                                it.name == "recordType"
                            }
                            val loggedAtFields = rootFields.filter {
                                it.name == "loggedAt"
                            }

                            val isMemorySnapshot =
                                recordTypeFields.size == 1 &&
                                    (
                                        recordTypeFields.single().decodedValue ==
                                            "MEMORY_SNAPSHOT" ||
                                            record.optString("recordType") ==
                                            "MEMORY_SNAPSHOT"
                                    )

                            val hasDuplicateRootFields = rootFields
                                .groupingBy { it.name }
                                .eachCount()
                                .values
                                .any { count -> count > 1 }

                            if (isMemorySnapshot && hasDuplicateRootFields) {
                                malformedLines.add(lineNumber)
                                markInvalidMemorySnapshot(rootFields, lineNumber)
                                continue
                            }

                            val schemaVersion = schemaFields
                                .singleOrNull()
                                ?.takeIf { it.complete }
                                ?.rawValue
                                ?.let { rawValue ->
                                    try {
                                        BigDecimal(rawValue).intValueExact()
                                    } catch (_: ArithmeticException) {
                                        null
                                    } catch (_: NumberFormatException) {
                                        null
                                    }
                                }

                            val hasRequiredFields =
                                schemaFields.size == 1 &&
                                    recordTypeFields.size == 1 &&
                                    loggedAtFields.size == 1 &&
                                    record.has("schemaVersion") &&
                                    record.has("recordType") &&
                                    record.has("loggedAt") &&
                                    schemaVersion != null

                            if (!hasRequiredFields) {
                                malformedLines.add(lineNumber)
                                if (
                                    isMemorySnapshot ||
                                    recordTypeFields.size != 1 ||
                                    recordTypeFields.singleOrNull()?.decodedValue == null
                                ) {
                                    markInvalidMemorySnapshot(rootFields, lineNumber)
                                }
                                continue
                            }

                            val version = schemaVersion

                            if (version != SCHEMA_VERSION) {
                                unsupportedSchemaLines.add(lineNumber)
                                if (isMemorySnapshot) {
                                    markInvalidMemorySnapshot(rootFields, lineNumber)
                                }
                            } else if (isMemorySnapshot) {
                                val memoryIdFields = rootFields.filter {
                                    it.name == "memoryId"
                                }

                                if (memoryIdFields.size != 1) {
                                    malformedLines.add(lineNumber)
                                    markInvalidMemorySnapshot(rootFields, lineNumber)
                                    continue
                                }

                                val memoryId = record.optString("memoryId")
                                    .takeIf { it.isNotBlank() && it != "null" }

                                try {
                                    val item = decodeMemoryItem(record)
                                    memorySnapshotsById
                                        .getOrPut(item.memoryId) { mutableListOf() }
                                        .add(item)
                                } catch (_: Exception) {
                                    markInvalidMemorySnapshot(rootFields, lineNumber)
                                    memoryId?.let {
                                        invalidMemoryHistoryIds.add(it)
                                    }
                                }
                            }

                            records.add(record)
                        }
                    }

                memorySnapshotsById.forEach { (memoryId, snapshots) ->
                    if (!hasValidMemoryHistorySequence(snapshots)) {
                        invalidMemoryHistoryIds.add(memoryId)
                    }
                }

                ArgusLogReadResult(
                    records = records,
                    malformedLineNumbers = malformedLines,
                    unsupportedSchemaLineNumbers = unsupportedSchemaLines,
                    totalLines = lineNumber,
                    invalidMemorySnapshotLineNumbers = invalidMemorySnapshotLines,
                    invalidMemoryHistoryIds = invalidMemoryHistoryIds.toList(),
                    unattributedInvalidMemorySnapshotLineNumbers =
                        unattributedInvalidMemorySnapshotLines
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

                val needsLineSeparator =
                    logFile.exists() && logFile.length() > 0L &&
                        RandomAccessFile(logFile, "r").use { file ->
                            file.seek(file.length() - 1L)
                            file.read() != '\n'.code
                        }

                FileOutputStream(logFile, true).use { output ->
                    if (needsLineSeparator) {
                        output.write('\n'.code)
                    }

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

        /**
         * Сериализует проверку и добавление снимков памяти
         * между всеми экземплярами журнала в одном процессе.
         */
        private val MEMORY_WRITE_MUTEX = Mutex()
    }
}
