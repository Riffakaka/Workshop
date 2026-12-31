package app.treatlist.ru.argus.memory

import app.treatlist.ru.argus.storage.ArgusEventLog
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import org.json.JSONObject

class ArgusMemoryStorageTest {

    @Test
    fun memorySurvivesRepositoryRecreation() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            var clock = 1000L

            val firstMemory = ArgusMemory(
                ArgusEventLog(journal)
            ) { ++clock }

            val original = firstMemory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Исходное знание.",
                origin = ArgusMemoryOrigin.USER_STATEMENT,
                evidence = "Пользователь сообщил исходное знание.",
                confidence = 0.9,
                tags = listOf("проверка", "память")
            )

            val revised = firstMemory.revise(
                memoryId = original.memoryId,
                content = "Уточнённое знание.",
                confidence = 0.95
            )

            firstMemory.archive(original.memoryId)

            // Создаём новое хранилище, как после перезапуска приложения.
            val reopenedMemory = ArgusMemory(
                ArgusEventLog(journal)
            )

            val restored = reopenedMemory.get(original.memoryId)
            assertNotNull(restored)
            assertEquals(ArgusMemoryState.ARCHIVED, restored!!.state)
            assertEquals("Уточнённое знание.", restored.content)
            assertEquals(3, restored.revision)

            val history = reopenedMemory.history(original.memoryId)

            assertEquals(3, history.size)
            assertEquals(1, history[0].revision)
            assertEquals(2, history[1].revision)
            assertEquals(3, history[2].revision)
            assertEquals(
                "Исходное знание.",
                history[0].content
            )
            assertEquals(original.createdAt, history[2].createdAt)
            assertEquals(revised.content, history[1].content)

            assertTrue(reopenedMemory.list().isEmpty())
            assertEquals(
                1,
                reopenedMemory.list(includeArchived = true).size
            )

            val restoredAgain = reopenedMemory.restore(original.memoryId)
            assertEquals(4, restoredAgain.revision)
            assertEquals(1, reopenedMemory.list().size)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun corruptedHistoryBlocksOnlyAffectedMemoryUpdates() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-blocked").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 3000L }

            val affected = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Исходное воспоминание.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            val unaffected = memory.remember(
                type = ArgusMemoryType.EPISODIC,
                content = "Независимое воспоминание.",
                origin = ArgusMemoryOrigin.EXPERIMENT_RESULT
            )

            // Повреждённая запись относится к первому воспоминанию.
            journal.appendText(
                """{"schemaVersion":1,"recordType":"MEMORY_SNAPSHOT","loggedAt":3001,"memoryId":"${affected.memoryId}"}""" +
                    "\n",
                Charsets.UTF_8
            )

            val reopenedMemory = ArgusMemory(ArgusEventLog(journal))

            var updateBlocked = false

            try {
                reopenedMemory.revise(
                    memoryId = affected.memoryId,
                    content = "Попытка обновить повреждённую историю."
                )
            } catch (exception: IllegalStateException) {
                updateBlocked = exception.message?.contains(
                    "повреждена"
                ) == true
            }

            assertTrue(
                "Обновление воспоминания с повреждённой историей должно блокироваться.",
                updateBlocked
            )

            // Другое воспоминание должно оставаться доступным.
            val updatedUnaffected = reopenedMemory.revise(
                memoryId = unaffected.memoryId,
                content = "Независимое воспоминание обновлено."
            )

            assertEquals(2, updatedUnaffected.revision)
            assertEquals(
                "Независимое воспоминание обновлено.",
                updatedUnaffected.content
            )

            var historyReadBlocked = false
            try {
                reopenedMemory.history(affected.memoryId)
            } catch (_: IllegalStateException) {
                historyReadBlocked = true
            }

            assertTrue(
                "Повреждённая история не должна выдаваться как полная.",
                historyReadBlocked
            )
            assertEquals(
                2,
                reopenedMemory.history(unaffected.memoryId).size
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun corruptedSnapshotDoesNotBlockOtherMemories() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-corrupt").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 2000L }

            val first = memory.remember(
                type = ArgusMemoryType.EPISODIC,
                content = "Первое корректное воспоминание.",
                origin = ArgusMemoryOrigin.EXPERIMENT_RESULT
            )

            // Добавляем синтаксически корректную JSON-строку
            // с неполным набором полей воспоминания.
            journal.appendText(
                """{"schemaVersion":1,"recordType":"MEMORY_SNAPSHOT","loggedAt":2001,"memoryId":"broken"}""" +
                    "\n",
                Charsets.UTF_8
            )

            val second = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Второе корректное воспоминание.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            val items = reopenedMemory.list()

            assertEquals(2, items.size)
            assertTrue(items.any { it.memoryId == first.memoryId })
            assertTrue(items.any { it.memoryId == second.memoryId })

            val diagnostics = reopenedLog.readRecords()

            assertTrue(diagnostics.hasInvalidMemorySnapshots)
            assertEquals(
                listOf(2),
                diagnostics.invalidMemorySnapshotLineNumbers
            )

            assertFalse(diagnostics.hasMalformedRecords)
            assertEquals(3, diagnostics.totalLines)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun revisionGapsAndDuplicatesAreRejected() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-sequence").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 5000L }

            val gap = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "История с пропуском.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            val duplicate = memory.remember(
                type = ArgusMemoryType.EPISODIC,
                content = "История с дубликатом.",
                origin = ArgusMemoryOrigin.EXPERIMENT_RESULT
            )

            val lines = journal.readLines()

            val gapLine = lines.first {
                JSONObject(it).optString("memoryId") == gap.memoryId
            }
            val duplicateLine = lines.first {
                JSONObject(it).optString("memoryId") == duplicate.memoryId
            }

            // Первая история получит ревизии 1 и 3.
            val gapRecord = JSONObject(gapLine)
                .put("revision", 3)
                .put("content", "Искусственно создан пропуск ревизии.")

            // Вторая история получит две ревизии с номером 1.
            val duplicateRecord = JSONObject(duplicateLine)
                .put("content", "Искусственно создан дубликат ревизии.")

            journal.appendText(
                gapRecord.toString() + "\n" +
                    duplicateRecord.toString() + "\n",
                Charsets.UTF_8
            )

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var gapRejected = false
            try {
                reopenedMemory.history(gap.memoryId)
            } catch (_: IllegalStateException) {
                gapRejected = true
            }

            var duplicateRejected = false
            try {
                reopenedMemory.history(duplicate.memoryId)
            } catch (_: IllegalStateException) {
                duplicateRejected = true
            }

            assertTrue("Пропуск ревизии должен обнаруживаться.", gapRejected)
            assertTrue("Дубликат ревизии должен обнаруживаться.", duplicateRejected)

            val diagnostics = reopenedLog.readRecords()

            assertTrue(diagnostics.hasInvalidMemoryHistories)
            assertEquals(
                setOf(gap.memoryId, duplicate.memoryId),
                diagnostics.invalidMemoryHistoryIds.toSet()
            )

            // Ни одна из повреждённых историй не выдаётся как актуальная.
            assertTrue(reopenedMemory.list(includeArchived = true).isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun concurrentSnapshotsCannotCreateDuplicateRevision() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-concurrent").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 6000L }

            val original = memory.remember(
                type = ArgusMemoryType.STRATEGIC,
                content = "Исходная ревизия.",
                origin = ArgusMemoryOrigin.USER_STATEMENT,
                evidence = "Пользователь подтвердил исходное состояние."
            )

            val firstCandidate = original.copy(
                content = "Первый конкурентный вариант.",
                updatedAt = original.updatedAt + 1,
                revision = 2
            )

            val secondCandidate = original.copy(
                content = "Второй конкурентный вариант.",
                updatedAt = original.updatedAt + 1,
                revision = 2
            )

            // Используем разные экземпляры журнала для одного файла.
            val results = coroutineScope {
                val first = async {
                    try {
                        ArgusEventLog(journal).appendSnapshot(firstCandidate)
                        true
                    } catch (_: IllegalArgumentException) {
                        false
                    }
                }

                val second = async {
                    try {
                        ArgusEventLog(journal).appendSnapshot(secondCandidate)
                        true
                    } catch (_: IllegalArgumentException) {
                        false
                    }
                }

                listOf(first.await(), second.await())
            }

            assertEquals(
                "Только одна из двух конкурирующих ревизий должна сохраниться.",
                1,
                results.count { it }
            )

            val history = ArgusMemory(ArgusEventLog(journal))
                .history(original.memoryId)

            assertEquals(2, history.size)
            assertEquals(listOf(1, 2), history.map { it.revision })
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun repositoryRejectsReplacementOfUserStatementEvidence() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-evidence").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 6500L }

            val original = memory.remember(
                type = ArgusMemoryType.PERSONAL,
                content = "Исходное содержание.",
                origin = ArgusMemoryOrigin.USER_STATEMENT,
                evidence = "Первоначальная формулировка."
            )

            val altered = original.copy(
                content = "Изменённое содержание.",
                evidence = "Подменённая формулировка.",
                updatedAt = original.updatedAt + 1,
                revision = original.revision + 1
            )

            var replacementRejected = false
            try {
                ArgusEventLog(journal).appendSnapshot(altered)
            } catch (expected: IllegalArgumentException) {
                replacementRejected = expected.message.orEmpty()
                    .contains("нельзя изменять")
            }

            assertTrue(
                "Сам журнал должен запрещать подмену исходного подтверждения.",
                replacementRejected
            )

            val history = ArgusMemory(ArgusEventLog(journal))
                .history(original.memoryId)

            assertEquals(1, history.size)
            assertEquals(
                "Первоначальная формулировка.",
                history.single().evidence
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun alteredUserStatementEvidenceInJournalBlocksHistory() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-altered-evidence").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 6600L }

            val original = memory.remember(
                type = ArgusMemoryType.PERSONAL,
                content = "Исходное содержание.",
                origin = ArgusMemoryOrigin.USER_STATEMENT,
                evidence = "Первоначальная формулировка."
            )

            val firstLine = journal.readLines().single()
            val alteredRecord = JSONObject(firstLine)
                .put("content", "Подменённое содержание.")
                .put("evidence", "Подменённая формулировка.")
                .put("updatedAt", original.updatedAt + 1)
                .put("revision", original.revision + 1)

            journal.appendText(
                alteredRecord.toString() + "\n",
                Charsets.UTF_8
            )

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var historyBlocked = false
            try {
                reopenedMemory.history(original.memoryId)
            } catch (_: IllegalStateException) {
                historyBlocked = true
            }

            assertTrue(
                "История с подменённым подтверждением должна блокироваться.",
                historyBlocked
            )

            assertTrue(
                "Повреждённая история не должна выдаваться как актуальная память.",
                reopenedMemory.list(includeArchived = true).isEmpty()
            )

            val diagnostics = reopenedLog.readRecords()
            assertTrue(
                original.memoryId in diagnostics.invalidMemoryHistoryIds
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun decreasingUpdateTimestampBlocksMemoryHistory() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-time-order").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            var clock = 6700L
            val memory = ArgusMemory(ArgusEventLog(journal)) { clock }

            val original = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Исходное воспоминание.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            clock = 6701L
            val revised = memory.revise(
                memoryId = original.memoryId,
                content = "Новая ревизия."
            )

            val alteredRecord = JSONObject(journal.readLines().last())
                .put("content", "Ревизия с откатом времени.")
                .put("updatedAt", original.updatedAt)
                .put("revision", revised.revision + 1)

            val alteredItem = revised.copy(
                content = "Ревизия с откатом времени.",
                updatedAt = original.updatedAt,
                revision = revised.revision + 1
            )

            var appendRejected = false
            try {
                ArgusEventLog(journal).appendSnapshot(alteredItem)
            } catch (_: IllegalArgumentException) {
                appendRejected = true
            }

            assertTrue(
                "Журнал должен запрещать ревизию с более ранним временем.",
                appendRejected
            )

            journal.appendText(
                alteredRecord.toString() + "\n",
                Charsets.UTF_8
            )

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var historyBlocked = false
            try {
                reopenedMemory.history(original.memoryId)
            } catch (_: IllegalStateException) {
                historyBlocked = true
            }

            assertTrue(
                "История с нарушенной хронологией должна блокироваться.",
                historyBlocked
            )

            assertTrue(
                "Повреждённая история не должна выдаваться как актуальная память.",
                reopenedMemory.list(includeArchived = true).isEmpty()
            )

            assertTrue(
                original.memoryId in reopenedLog.readRecords().invalidMemoryHistoryIds
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun incompleteSnapshotWithKnownIdBlocksOnlyItsHistory() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-incomplete").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 7000L }

            val affected = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "История с неполной записью.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )
            val unaffected = memory.remember(
                type = ArgusMemoryType.EPISODIC,
                content = "Независимая история.",
                origin = ArgusMemoryOrigin.EXPERIMENT_RESULT
            )

            journal.appendText(
                """{"schemaVersion":1,"recordType":"MEMORY_SNAPSHOT","memoryId":"${affected.memoryId}"}""" + "\n",
                Charsets.UTF_8
            )

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var affectedBlocked = false
            try {
                reopenedMemory.history(affected.memoryId)
            } catch (_: IllegalStateException) {
                affectedBlocked = true
            }

            assertTrue("Повреждённая история должна блокироваться.", affectedBlocked)
            assertEquals(
                listOf(unaffected.memoryId),
                reopenedMemory.list(includeArchived = true).map { it.memoryId }
            )
            assertEquals(1, reopenedMemory.history(unaffected.memoryId).size)

            val diagnostics = reopenedLog.readRecords()
            assertEquals(listOf(3), diagnostics.invalidMemorySnapshotLineNumbers)
            assertTrue(affected.memoryId in diagnostics.invalidMemoryHistoryIds)
            assertFalse(diagnostics.hasUnattributedInvalidMemorySnapshots)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun unsupportedMemorySnapshotSchemaDoesNotRevealOlderRevision() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-schema").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 8000L }

            val original = memory.remember(
                type = ArgusMemoryType.STRATEGIC,
                content = "Старая ревизия.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            journal.appendText(
                """{"schemaVersion":99,"recordType":"MEMORY_SNAPSHOT","loggedAt":8001,"memoryId":"${original.memoryId}"}""" + "\n",
                Charsets.UTF_8
            )

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var historyBlocked = false
            try {
                reopenedMemory.history(original.memoryId)
            } catch (_: IllegalStateException) {
                historyBlocked = true
            }

            assertTrue("История с неизвестной схемой должна блокироваться.", historyBlocked)
            assertTrue(reopenedMemory.list(includeArchived = true).isEmpty())

            val diagnostics = reopenedLog.readRecords()
            assertEquals(listOf(2), diagnostics.unsupportedSchemaLineNumbers)
            assertEquals(listOf(2), diagnostics.invalidMemorySnapshotLineNumbers)
            assertTrue(original.memoryId in diagnostics.invalidMemoryHistoryIds)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun unattributedMemorySnapshotCorruptionBlocksAllMemoryAccess() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-unattributed").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 9000L }

            val original = memory.remember(
                type = ArgusMemoryType.PERSONAL,
                content = "Существующее воспоминание.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            journal.appendText(
                """{"schemaVersion":1,"recordType":"MEMORY_SNAPSHOT","loggedAt":9001}""" + "\n",
                Charsets.UTF_8
            )

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var listBlocked = false
            try {
                reopenedMemory.list(includeArchived = true)
            } catch (_: IllegalStateException) {
                listBlocked = true
            }

            var historyBlocked = false
            try {
                reopenedMemory.history(original.memoryId)
            } catch (_: IllegalStateException) {
                historyBlocked = true
            }

            var writeBlocked = false
            try {
                reopenedMemory.remember(
                    type = ArgusMemoryType.EPISODIC,
                    content = "Попытка записи после повреждения.",
                    origin = ArgusMemoryOrigin.ARGUS_INFERENCE
                )
            } catch (_: IllegalStateException) {
                writeBlocked = true
            }

            assertTrue("Список памяти должен блокироваться.", listBlocked)
            assertTrue("Чтение истории должно блокироваться.", historyBlocked)
            assertTrue("Запись памяти должна блокироваться.", writeBlocked)

            val diagnostics = reopenedLog.readRecords()
            assertTrue(diagnostics.hasUnattributedInvalidMemorySnapshots)
            assertEquals(
                listOf(2),
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers
            )
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun appendingAfterIncompleteFinalLinePreservesSubsequentRecords() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-torn-line").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 10000L }

            val original = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Запись до прерывания.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            // Имитируем незавершённую последнюю строку после аварийного завершения.
            journal.appendText(
                "{\"schemaVersion\":1,\"recordType\":\"EVENT\"",
                Charsets.UTF_8
            )

            val afterInterruption = memory.remember(
                type = ArgusMemoryType.EPISODIC,
                content = "Запись после прерывания.",
                origin = ArgusMemoryOrigin.EXPERIMENT_RESULT
            )

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)
            val restored = reopenedMemory.list(includeArchived = true)

            assertEquals(
                setOf(original.memoryId, afterInterruption.memoryId),
                restored.map { it.memoryId }.toSet()
            )

            assertEquals(
                listOf(2),
                reopenedLog.readRecords().malformedLineNumbers
            )
            assertEquals(3, reopenedLog.readRecords().totalLines)
            assertFalse(reopenedLog.readRecords().hasInvalidMemorySnapshots)
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun appendingAfterIncompleteMemorySnapshotPreservesUnrelatedMemories() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-torn-snapshot").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 11000L }

            val affected = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "История с аварийно оборванным снимком.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            val unaffected = memory.remember(
                type = ArgusMemoryType.EPISODIC,
                content = "Независимая сохранная история.",
                origin = ArgusMemoryOrigin.EXPERIMENT_RESULT
            )

            // Имитируем обрыв записи снимка до завершения JSON.
            journal.appendText(
                """{"schemaVersion":1,"recordType":"MEMORY_SNAPSHOT","memoryId":"${affected.memoryId}"""",
                Charsets.UTF_8
            )

            // Следующая запись должна отделиться от повреждённой строки.
            val afterInterruption = memory.remember(
                type = ArgusMemoryType.STRATEGIC,
                content = "Новая запись после прерывания.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)
            val restored = reopenedMemory.list(includeArchived = true)

            assertEquals(
                setOf(unaffected.memoryId, afterInterruption.memoryId),
                restored.map { it.memoryId }.toSet()
            )

            var affectedHistoryBlocked = false
            try {
                reopenedMemory.history(affected.memoryId)
            } catch (_: IllegalStateException) {
                affectedHistoryBlocked = true
            }

            assertTrue(
                "Повреждённая история не должна выдаваться как полная.",
                affectedHistoryBlocked
            )

            val diagnostics = reopenedLog.readRecords()

            assertEquals(listOf(3), diagnostics.malformedLineNumbers)
            assertEquals(listOf(3), diagnostics.invalidMemorySnapshotLineNumbers)
            assertEquals(listOf(affected.memoryId), diagnostics.invalidMemoryHistoryIds)
            assertFalse(diagnostics.hasUnattributedInvalidMemorySnapshots)
            assertEquals(4, diagnostics.totalLines)
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun invalidNumericMemoryFieldsAreRejectedWithoutCoercion() = runBlocking {
        val directory = Files.createTempDirectory(
            "argus-memory-strict-numbers"
        ).toFile()

        try {
            val cases: List<Pair<String, (ArgusMemoryItem) -> Any>> = listOf(
                "createdAt" to { item ->
                    item.createdAt.toDouble() + 0.5
                },
                "updatedAt" to { item ->
                    item.updatedAt.toDouble() + 0.5
                },
                "revision" to { item ->
                    item.revision.toDouble() + 0.5
                },
                "confidence" to { _: ArgusMemoryItem ->
                    "0.8"
                }
            )

            for ((field, invalidValue) in cases) {
                val caseDirectory = File(directory, field)
                caseDirectory.mkdirs()

                val journal = File(
                    caseDirectory,
                    "argus-event-log.jsonl"
                )
                val memory = ArgusMemory(
                    ArgusEventLog(journal)
                ) { 15000L }

                val original = memory.remember(
                    type = ArgusMemoryType.SEMANTIC,
                    content = "Проверка строгого числового поля: $field.",
                    origin = ArgusMemoryOrigin.ARGUS_INFERENCE
                )

                val alteredRecord = JSONObject(
                    journal.readLines().single()
                ).put(field, invalidValue(original))

                journal.writeText(
                    alteredRecord.toString() + "\n",
                    Charsets.UTF_8
                )

                val reopenedLog = ArgusEventLog(journal)
                val reopenedMemory = ArgusMemory(reopenedLog)

                var historyBlocked = false
                try {
                    reopenedMemory.history(original.memoryId)
                } catch (_: IllegalStateException) {
                    historyBlocked = true
                }

                assertTrue(
                    "Некорректное поле $field не должно приниматься.",
                    historyBlocked
                )
                assertTrue(
                    "Повреждённая запись $field не должна попадать в память.",
                    reopenedMemory.list(includeArchived = true).isEmpty()
                )

                val diagnostics = reopenedLog.readRecords()
                assertEquals(
                    listOf(1),
                    diagnostics.invalidMemorySnapshotLineNumbers
                )
                assertEquals(
                    listOf(original.memoryId),
                    diagnostics.invalidMemoryHistoryIds
                )
                assertFalse(
                    diagnostics.hasUnattributedInvalidMemorySnapshots
                )
            }
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun fractionalSchemaVersionCannotMasqueradeAsSupportedVersion() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-fractional-schema").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 12000L }

            val original = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Воспоминание с некорректной версией схемы.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            val alteredRecord = JSONObject(journal.readLines().single())
                .put("schemaVersion", 1.5)

            journal.writeText(
                alteredRecord.toString() + "\n",
                Charsets.UTF_8
            )

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var historyBlocked = false
            try {
                reopenedMemory.history(original.memoryId)
            } catch (_: IllegalStateException) {
                historyBlocked = true
            }

            assertTrue(
                "Дробная версия схемы не должна приниматься за текущую.",
                historyBlocked
            )
            assertTrue(
                "Повреждённая история не должна появляться в актуальной памяти.",
                reopenedMemory.list(includeArchived = true).isEmpty()
            )

            val diagnostics = reopenedLog.readRecords()

            assertEquals(listOf(1), diagnostics.malformedLineNumbers)
            assertEquals(listOf(1), diagnostics.invalidMemorySnapshotLineNumbers)
            assertEquals(listOf(original.memoryId), diagnostics.invalidMemoryHistoryIds)
            assertFalse(diagnostics.hasUnattributedInvalidMemorySnapshots)
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun truncatedMemorySnapshotTypeBlocksAllMemoryAccess() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-truncated-type").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 13000L }

            val original = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Последняя целая ревизия.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            journal.appendText(
                """{"schemaVersion":1,"recordType":"MEMORY_SNAP""",
                Charsets.UTF_8
            )

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var listBlocked = false
            try {
                reopenedMemory.list(includeArchived = true)
            } catch (_: IllegalStateException) {
                listBlocked = true
            }

            var historyBlocked = false
            try {
                reopenedMemory.history(original.memoryId)
            } catch (_: IllegalStateException) {
                historyBlocked = true
            }

            assertTrue(
                "Список памяти должен блокироваться при неоднозначной оборванной записи.",
                listBlocked
            )
            assertTrue(
                "Старая ревизия не должна выдаваться после неоднозначного обрыва.",
                historyBlocked
            )

            val diagnostics = reopenedLog.readRecords()

            assertEquals(listOf(2), diagnostics.malformedLineNumbers)
            assertEquals(listOf(2), diagnostics.invalidMemorySnapshotLineNumbers)
            assertTrue(diagnostics.invalidMemoryHistoryIds.isEmpty())
            assertEquals(
                listOf(2),
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers
            )
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun duplicateMemoryIdsCannotHideAffectedMemoryHistories() = runBlocking {
        val directory = Files.createTempDirectory(
            "argus-memory-duplicate-ids"
        ).toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 16000L }

            val first = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Первое воспоминание.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )
            val second = memory.remember(
                type = ArgusMemoryType.EPISODIC,
                content = "Второе воспоминание.",
                origin = ArgusMemoryOrigin.EXPERIMENT_RESULT
            )

            journal.appendText(
                """{"schemaVersion":1,"recordType":"MEMORY_SNAPSHOT","memoryId":"${first.memoryId}","memoryId":"${second.memoryId}"}""" +
                    "\n",
                Charsets.UTF_8
            )

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var listBlocked = false
            try {
                reopenedMemory.list(includeArchived = true)
            } catch (_: IllegalStateException) {
                listBlocked = true
            }

            assertTrue(
                "Неоднозначная принадлежность повреждённой записи должна блокировать всю память.",
                listBlocked
            )

            for (memoryId in listOf(first.memoryId, second.memoryId)) {
                var historyBlocked = false
                try {
                    reopenedMemory.history(memoryId)
                } catch (_: IllegalStateException) {
                    historyBlocked = true
                }

                assertTrue(
                    "История $memoryId не должна оставаться доступной.",
                    historyBlocked
                )
            }

            var writeBlocked = false
            try {
                reopenedMemory.remember(
                    type = ArgusMemoryType.STRATEGIC,
                    content = "Проверка блокировки записи.",
                    origin = ArgusMemoryOrigin.ARGUS_INFERENCE
                )
            } catch (_: IllegalStateException) {
                writeBlocked = true
            }

            assertTrue(
                "Новая запись не должна обходить глобальную блокировку.",
                writeBlocked
            )

            val diagnostics = reopenedLog.readRecords()

            assertEquals(listOf(3), diagnostics.malformedLineNumbers)
            assertEquals(
                listOf(3),
                diagnostics.invalidMemorySnapshotLineNumbers
            )
            assertEquals(
                setOf(first.memoryId, second.memoryId),
                diagnostics.invalidMemoryHistoryIds.toSet()
            )
            assertEquals(
                listOf(3),
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers
            )
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun duplicateRecordTypesCannotHideTruncatedMemorySnapshot() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-duplicate-type").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 14000L }

            val original = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Последняя сохранная ревизия.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            journal.appendText(
                "{\"schemaVersion\":1,\"recordType\":\"EVENT\",\"recordType\":\"MEMORY_SNAPSHOT" +
                    "\n",
                Charsets.UTF_8
            )

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var listBlocked = false
            try {
                reopenedMemory.list(includeArchived = true)
            } catch (_: IllegalStateException) {
                listBlocked = true
            }

            var historyBlocked = false
            try {
                reopenedMemory.history(original.memoryId)
            } catch (_: IllegalStateException) {
                historyBlocked = true
            }

            assertTrue(
                "Дублирующиеся типы записи не должны скрывать повреждение памяти.",
                listBlocked
            )
            assertTrue(
                "Старая ревизия не должна выдаваться после неоднозначной записи.",
                historyBlocked
            )

            val diagnostics = reopenedLog.readRecords()

            assertEquals(listOf(2), diagnostics.malformedLineNumbers)
            assertEquals(listOf(2), diagnostics.invalidMemorySnapshotLineNumbers)
            assertTrue(diagnostics.invalidMemoryHistoryIds.isEmpty())
            assertEquals(
                listOf(2),
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun blankJournalLineBlocksAllMemoryAccess() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-blank-line").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 17000L }

            val original = memory.remember(
                type = ArgusMemoryType.PERSONAL,
                content = "Существующее воспоминание.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            journal.appendText("\n", Charsets.UTF_8)

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var listBlocked = false
            try {
                reopenedMemory.list(includeArchived = true)
            } catch (_: IllegalStateException) {
                listBlocked = true
            }

            var historyBlocked = false
            try {
                reopenedMemory.history(original.memoryId)
            } catch (_: IllegalStateException) {
                historyBlocked = true
            }

            var writeBlocked = false
            try {
                reopenedMemory.remember(
                    type = ArgusMemoryType.EPISODIC,
                    content = "Попытка записи после пустой строки.",
                    origin = ArgusMemoryOrigin.ARGUS_INFERENCE
                )
            } catch (_: IllegalStateException) {
                writeBlocked = true
            }

            assertTrue("Список памяти должен блокироваться.", listBlocked)
            assertTrue("Чтение истории должно блокироваться.", historyBlocked)
            assertTrue("Запись памяти должна блокироваться.", writeBlocked)

            val diagnostics = reopenedLog.readRecords()

            assertEquals(listOf(2), diagnostics.malformedLineNumbers)
            assertEquals(listOf(2), diagnostics.invalidMemorySnapshotLineNumbers)
            assertTrue(diagnostics.invalidMemoryHistoryIds.isEmpty())
            assertEquals(
                listOf(2),
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers
            )
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun schemaVersionPrecisionLossCannotMasqueradeAsSupportedVersion() = runBlocking {
        val directory = Files.createTempDirectory("argus-memory-schema-precision").toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 7000L }

            val original = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Проверка точности версии схемы.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            val originalLine = journal.readLines().single()
            val alteredLine = originalLine.replace(
                "\"schemaVersion\":1",
                "\"schemaVersion\":1.00000000000000001"
            )

            assertTrue(
                "Тест должен изменить значение schemaVersion.",
                alteredLine != originalLine
            )

            journal.writeText(alteredLine + "\n", Charsets.UTF_8)

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var historyBlocked = false
            try {
                reopenedMemory.history(original.memoryId)
            } catch (_: IllegalStateException) {
                historyBlocked = true
            }

            assertTrue(
                "Неточное значение версии не должно приниматься как версия 1.",
                historyBlocked
            )
            assertTrue(
                "Повреждённая история не должна выдаваться как актуальная память.",
                reopenedMemory.list(includeArchived = true).isEmpty()
            )

            val diagnostics = reopenedLog.readRecords()
            assertEquals(listOf(1), diagnostics.malformedLineNumbers)
            assertEquals(listOf(1), diagnostics.invalidMemorySnapshotLineNumbers)
            assertTrue(
                original.memoryId in diagnostics.invalidMemoryHistoryIds
            )
        } finally {
            directory.deleteRecursively()
        }
    }



    @Test
    fun jsonLikeTextInsideContentCannotMasqueradeAsRootFields() = runBlocking {
        val directory = Files.createTempDirectory(
            "argus-memory-root-fields"
        ).toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 18000L }

            val content =
                """Текст содержит "schemaVersion":1, "recordType":"EVENT" и "memoryId":"fake-id"."""

            val original = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = content,
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            val reopenedLog = ArgusEventLog(journal)
            val diagnostics = reopenedLog.readRecords()
            val reopenedMemory = ArgusMemory(reopenedLog)

            assertTrue(
                "Текст внутри content не должен создавать ложные ошибки.",
                diagnostics.malformedLineNumbers.isEmpty()
            )
            assertEquals(
                content,
                reopenedMemory.history(original.memoryId).single().content
            )
            assertTrue(
                "Ложный memoryId из текста не должен создавать историю.",
                reopenedMemory.history("fake-id").isEmpty()
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun malformedEventContentCannotMasqueradeAsMemorySnapshot() = runBlocking {
        val directory = Files.createTempDirectory(
            "argus-memory-false-record-type"
        ).toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")

            journal.writeText(
                """{"schemaVersion":1,"recordType":"EVENT","loggedAt":1,"content":"текст с \"recordType\":\"MEMORY_SNAPSHOT\" и \"memoryId\":\"fake-id\""""",
                Charsets.UTF_8
            )

            val diagnostics = ArgusEventLog(journal).readRecords()

            assertEquals(listOf(1), diagnostics.malformedLineNumbers)
            assertTrue(
                "Корневой тип EVENT не должен считаться снимком памяти.",
                diagnostics.invalidMemorySnapshotLineNumbers.isEmpty()
            )
            assertTrue(
                "Текстовое содержимое не должно создавать ложную блокировку.",
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers.isEmpty()
            )
            assertTrue(diagnostics.invalidMemoryHistoryIds.isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }



    @Test
    fun duplicateRootRecordTypeIsRejectedAsAmbiguous() = runBlocking {
        val directory = Files.createTempDirectory(
            "argus-memory-duplicate-root-type"
        ).toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")

            journal.writeText(
                """{"schemaVersion":1,"recordType":"EVENT","recordType":"MEMORY_SNAPSHOT","loggedAt":1,"memoryId":"duplicate-id"}""",
                Charsets.UTF_8
            )

            val diagnostics = ArgusEventLog(journal).readRecords()

            assertEquals(listOf(1), diagnostics.malformedLineNumbers)
            assertEquals(
                listOf(1),
                diagnostics.invalidMemorySnapshotLineNumbers
            )
            assertEquals(
                listOf("duplicate-id"),
                diagnostics.invalidMemoryHistoryIds
            )
            assertTrue(
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers.isEmpty()
            )
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun truncatedDuplicateRootRecordTypeKeyIsRejectedAsAmbiguous() = runBlocking {
        val directory = Files.createTempDirectory(
            "argus-memory-truncated-duplicate-type-key"
        ).toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")

            journal.writeText(
                """{"schemaVersion":1,"recordType":"EVENT","recordType" """.trimEnd(),
                Charsets.UTF_8
            )

            val diagnostics = ArgusEventLog(journal).readRecords()

            assertEquals(listOf(1), diagnostics.malformedLineNumbers)
            assertEquals(
                listOf(1),
                diagnostics.invalidMemorySnapshotLineNumbers
            )
            assertTrue(diagnostics.invalidMemoryHistoryIds.isEmpty())
            assertEquals(
                listOf(1),
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers
            )
        } finally {
            directory.deleteRecursively()
        }
    }



    @Test
    fun truncatedDuplicateRootRecordTypeNameIsRejectedAsAmbiguous() = runBlocking {
        val directory = Files.createTempDirectory(
            "argus-memory-truncated-duplicate-type-name"
        ).toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")

            journal.writeText(
                """{"schemaVersion":1,"recordType":"EVENT","recordTyp""",
                Charsets.UTF_8
            )

            val diagnostics = ArgusEventLog(journal).readRecords()

            assertEquals(listOf(1), diagnostics.malformedLineNumbers)
            assertEquals(
                listOf(1),
                diagnostics.invalidMemorySnapshotLineNumbers
            )
            assertTrue(diagnostics.invalidMemoryHistoryIds.isEmpty())
            assertEquals(
                listOf(1),
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers
            )
        } finally {
            directory.deleteRecursively()
        }
    }



    @Test
    fun truncatedEscapedDuplicateRootRecordTypeNameIsRejectedAsAmbiguous() = runBlocking {
        val directory = Files.createTempDirectory(
            "argus-memory-truncated-escaped-duplicate-type"
        ).toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")

            journal.writeText(
                """{"schemaVersion":1,"recordType":"EVENT","recordTyp\u0065""",
                Charsets.UTF_8
            )

            val diagnostics = ArgusEventLog(journal).readRecords()

            assertEquals(listOf(1), diagnostics.malformedLineNumbers)
            assertEquals(
                listOf(1),
                diagnostics.invalidMemorySnapshotLineNumbers
            )
            assertTrue(diagnostics.invalidMemoryHistoryIds.isEmpty())
            assertEquals(
                listOf(1),
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers
            )
        } finally {
            directory.deleteRecursively()
        }
    }



    @Test
    fun truncatedUnicodeEscapeInDuplicateRootRecordTypeIsRejectedAsAmbiguous() = runBlocking {
        val directory = Files.createTempDirectory(
            "argus-memory-truncated-unicode-escape"
        ).toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")

            journal.writeText(
                """{"schemaVersion":1,"recordType":"EVENT","recordTyp\u006""",
                Charsets.UTF_8
            )

            val diagnostics = ArgusEventLog(journal).readRecords()

            assertEquals(listOf(1), diagnostics.malformedLineNumbers)
            assertEquals(
                listOf(1),
                diagnostics.invalidMemorySnapshotLineNumbers
            )
            assertTrue(diagnostics.invalidMemoryHistoryIds.isEmpty())
            assertEquals(
                listOf(1),
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers
            )
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun duplicateMemorySnapshotContentFieldsAreRejectedAsAmbiguous() = runBlocking {
        val directory = Files.createTempDirectory(
            "argus-memory-duplicate-content"
        ).toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 19000L }

            val original = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Исходное содержимое.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            val originalLine = journal.readLines().single()
            val alteredLine = originalLine.replace(
                "\"content\":\"Исходное содержимое.\"",
                "\"content\":\"Исходное содержимое.\",\"content\":\"Подменённое содержимое.\""
            )

            assertTrue(
                "Тест должен создать повторяющееся поле content.",
                alteredLine != originalLine
            )

            journal.writeText(alteredLine + "\n", Charsets.UTF_8)

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var historyBlocked = false
            try {
                reopenedMemory.history(original.memoryId)
            } catch (_: IllegalStateException) {
                historyBlocked = true
            }

            assertTrue(
                "Дублирование content должно блокировать чтение истории.",
                historyBlocked
            )
            assertTrue(
                "Повреждённый снимок не должен попадать в список памяти.",
                reopenedMemory.list(includeArchived = true).isEmpty()
            )

            val diagnostics = reopenedLog.readRecords()

            assertEquals(listOf(1), diagnostics.malformedLineNumbers)
            assertEquals(
                listOf(1),
                diagnostics.invalidMemorySnapshotLineNumbers
            )
            assertEquals(
                listOf(original.memoryId),
                diagnostics.invalidMemoryHistoryIds
            )
            assertTrue(
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers.isEmpty()
            )
        } finally {
            directory.deleteRecursively()
        }
    }




    @Test
    fun duplicateContentWithLenientRecordTypeIsRejectedAsAmbiguous() = runBlocking {
        val directory = Files.createTempDirectory(
            "argus-memory-lenient-record-type"
        ).toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 20000L }

            val original = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Исходное содержимое.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            val originalLine = journal.readLines().single()
            val lenientRecordTypeLine = originalLine.replace(
                "\"recordType\":\"MEMORY_SNAPSHOT\"",
                "\"recordType\":'MEMORY_SNAPSHOT'"
            )
            val alteredLine = lenientRecordTypeLine.replace(
                "\"content\":\"Исходное содержимое.\"",
                "\"content\":\"Исходное содержимое.\",\"content\":\"Подменённое содержимое.\""
            )

            assertTrue(
                "Тест должен заменить синтаксис recordType и продублировать content.",
                alteredLine != originalLine
            )

            journal.writeText(alteredLine + "\n", Charsets.UTF_8)

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var historyBlocked = false
            try {
                reopenedMemory.history(original.memoryId)
            } catch (_: IllegalStateException) {
                historyBlocked = true
            }

            assertTrue(
                "Нестандартный recordType не должен обходить проверку дубликатов.",
                historyBlocked
            )
            assertTrue(
                "Неоднозначный снимок не должен попадать в список памяти.",
                reopenedMemory.list(includeArchived = true).isEmpty()
            )

            val diagnostics = reopenedLog.readRecords()

            assertEquals(listOf(1), diagnostics.malformedLineNumbers)
            assertEquals(
                listOf(1),
                diagnostics.invalidMemorySnapshotLineNumbers
            )
            assertEquals(
                listOf(original.memoryId),
                diagnostics.invalidMemoryHistoryIds
            )
            assertTrue(
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers.isEmpty()
            )
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun duplicateMemoryIdWithLenientKeyIsRejectedAsAmbiguous() = runBlocking {
        val directory = Files.createTempDirectory(
            "argus-memory-lenient-duplicate-id"
        ).toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 21000L }

            val original = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Исходное воспоминание.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            val originalLine = journal.readLines().single()
            val alteredLine = originalLine.replace(
                "\"memoryId\":\"${original.memoryId}\"",
                "\"memoryId\":\"${original.memoryId}\",'memoryId':'forged-memory-id'"
            )

            assertTrue(
                "Тест должен создать дублирующий lenient-ключ memoryId.",
                alteredLine != originalLine
            )

            journal.writeText(alteredLine + "\n", Charsets.UTF_8)

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var historyBlocked = false
            try {
                reopenedMemory.history(original.memoryId)
            } catch (_: IllegalStateException) {
                historyBlocked = true
            }

            assertTrue(
                "Дублирование memoryId не должно позволять подменить историю.",
                historyBlocked
            )
            assertTrue(
                "Неоднозначный снимок не должен попадать в список памяти.",
                reopenedMemory.list(includeArchived = true).isEmpty()
            )

            val diagnostics = reopenedLog.readRecords()

            assertEquals(listOf(1), diagnostics.malformedLineNumbers)
            assertEquals(
                listOf(1),
                diagnostics.invalidMemorySnapshotLineNumbers
            )
            assertEquals(
                listOf(original.memoryId),
                diagnostics.invalidMemoryHistoryIds
            )
            assertTrue(
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers.isEmpty()
            )
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun nonStringMemoryIdIsRejectedAsUnattributedCorruption() = runBlocking {
        val directory = Files.createTempDirectory(
            "argus-memory-non-string-id"
        ).toFile()

        try {
            val journal = File(directory, "argus-event-log.jsonl")
            val memory = ArgusMemory(ArgusEventLog(journal)) { 22000L }

            val original = memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Проверка строкового типа идентификатора.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE
            )

            val originalLine = journal.readLines().single()
            val alteredLine = originalLine.replace(
                "\"memoryId\":\"${original.memoryId}\"",
                "\"memoryId\":12345"
            )

            assertTrue(
                "Тест должен заменить строковый memoryId числом.",
                alteredLine != originalLine
            )

            journal.writeText(alteredLine + "\n", Charsets.UTF_8)

            val reopenedLog = ArgusEventLog(journal)
            val reopenedMemory = ArgusMemory(reopenedLog)

            var listBlocked = false
            try {
                reopenedMemory.list(includeArchived = true)
            } catch (_: IllegalStateException) {
                listBlocked = true
            }

            assertTrue(
                "Снимок с нестроковым memoryId должен блокировать чтение памяти.",
                listBlocked
            )

            val diagnostics = reopenedLog.readRecords()

            assertEquals(
                listOf(1),
                diagnostics.invalidMemorySnapshotLineNumbers
            )
            assertTrue(diagnostics.invalidMemoryHistoryIds.isEmpty())
            assertEquals(
                listOf(1),
                diagnostics.unattributedInvalidMemorySnapshotLineNumbers
            )
        } finally {
            directory.deleteRecursively()
        }
    }

}
