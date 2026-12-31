package app.treatlist.ru.argus.memory

import app.treatlist.ru.argus.core.ArgusEventSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ArgusMemoryTest {

    @Test
    fun rememberStoresUserStatementAndEvidence() = runBlocking {
        val repository = InMemoryMemoryRepository()
        val memory = ArgusMemory(repository) { 1000L }

        val item = memory.remember(
            type = ArgusMemoryType.SEMANTIC,
            content = "Пользователь назвал контрольный маркер.",
            origin = ArgusMemoryOrigin.USER_STATEMENT,
            evidence = "Запомни контрольный маркер ФЕНИКС-274",
            confidence = 1.0,
            tags = listOf("контрольный маркер")
        )

        assertEquals(1, item.revision)
        assertEquals(
            "Запомни контрольный маркер ФЕНИКС-274",
            item.evidence
        )
        assertEquals(1, repository.readHistory(item.memoryId).size)
    }

    @Test
    fun userStatementWithoutEvidenceIsRejected() = runBlocking {
        val repository = InMemoryMemoryRepository()
        val memory = ArgusMemory(repository)

        try {
            memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Пользователь сообщил некоторый факт.",
                origin = ArgusMemoryOrigin.USER_STATEMENT
            )
            fail("Ожидался отказ из-за отсутствия исходной формулировки.")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("исходную формулировку"))
        }

        assertTrue(repository.snapshots.isEmpty())
    }

    @Test
    fun reviseCreatesNewRevisionAndPreservesOrigin() = runBlocking {
        var clock = 1000L
        val repository = InMemoryMemoryRepository()
        val memory = ArgusMemory(repository) { ++clock }

        val original = memory.remember(
            type = ArgusMemoryType.PERSONAL,
            content = "Первоначальная формулировка.",
            origin = ArgusMemoryOrigin.USER_STATEMENT,
            evidence = "Исходное сообщение пользователя",
            confidence = 0.8
        )

        val revised = memory.revise(
            memoryId = original.memoryId,
            content = "Уточнённая формулировка.",
            confidence = 0.95
        )

        val history = memory.history(original.memoryId)

        assertEquals(2, revised.revision)
        assertEquals(original.createdAt, revised.createdAt)
        assertEquals(original.origin, revised.origin)
        assertEquals(original.evidence, revised.evidence)
        assertEquals(0.95, revised.confidence, 0.0001)
        assertEquals(2, history.size)
        assertEquals(1, history[0].revision)
        assertEquals(2, history[1].revision)
        assertEquals(
            "Первоначальная формулировка.",
            history[0].content
        )
    }

    @Test
    fun reviseCanExplicitlyClearEvidenceAndSourceReference() = runBlocking {
        val repository = InMemoryMemoryRepository()
        val memory = ArgusMemory(repository) { 4000L }

        val original = memory.remember(
            type = ArgusMemoryType.SEMANTIC,
            content = "Знание из внешнего источника.",
            origin = ArgusMemoryOrigin.EXTERNAL_SOURCE,
            evidence = "Старое подтверждение.",
            sourceReference = "https://example.org/old"
        )

        val revised = memory.revise(
            memoryId = original.memoryId,
            content = "Уточнённое знание.",
            clearEvidence = true,
            clearSourceReference = true
        )

        val history = memory.history(original.memoryId)

        assertEquals(2, revised.revision)
        assertEquals(null, revised.evidence)
        assertEquals(null, revised.sourceReference)
        assertEquals("Старое подтверждение.", history[0].evidence)
        assertEquals("https://example.org/old", history[0].sourceReference)
        assertEquals(null, history[1].evidence)
        assertEquals(null, history[1].sourceReference)
    }

    @Test
    fun userStatementEvidenceCannotBeReplaced() = runBlocking {
        val repository = InMemoryMemoryRepository()
        val memory = ArgusMemory(repository)

        val original = memory.remember(
            type = ArgusMemoryType.PERSONAL,
            content = "Пользователь сообщил важный факт.",
            origin = ArgusMemoryOrigin.USER_STATEMENT,
            evidence = "Первоначальная формулировка."
        )

        try {
            memory.revise(
                memoryId = original.memoryId,
                content = "Изменённое содержание.",
                evidence = "Подменённая формулировка."
            )
            fail("Ожидался отказ при замене исходного подтверждения.")
        } catch (expected: IllegalArgumentException) {
            assertTrue(
                expected.message.orEmpty().contains("нельзя изменять")
            )
        }

        val history = memory.history(original.memoryId)
        assertEquals(1, history.size)
        assertEquals(
            "Первоначальная формулировка.",
            history.single().evidence
        )
    }

    @Test
    fun userStatementEvidenceCannotBeCleared() = runBlocking {
        val repository = InMemoryMemoryRepository()
        val memory = ArgusMemory(repository)

        val original = memory.remember(
            type = ArgusMemoryType.PERSONAL,
            content = "Пользователь сообщил важный факт.",
            origin = ArgusMemoryOrigin.USER_STATEMENT,
            evidence = "Исходная формулировка пользователя."
        )

        try {
            memory.revise(
                memoryId = original.memoryId,
                content = "Попытка удалить первоисточник.",
                clearEvidence = true
            )
            fail("Ожидался отказ при удалении подтверждения USER_STATEMENT.")
        } catch (expected: IllegalArgumentException) {
            assertTrue(
                expected.message.orEmpty().contains("нельзя удалить")
            )
        }

        val history = memory.history(original.memoryId)
        assertEquals(1, history.size)
        assertEquals(
            "Исходная формулировка пользователя.",
            history.single().evidence
        )
    }

    @Test
    fun archiveAndRestoreDoNotDeleteHistory() = runBlocking {
        var clock = 2000L
        val repository = InMemoryMemoryRepository()
        val memory = ArgusMemory(repository) { ++clock }

        val original = memory.remember(
            type = ArgusMemoryType.EPISODIC,
            content = "Событие тестирования.",
            origin = ArgusMemoryOrigin.EXPERIMENT_RESULT
        )

        val archived = memory.archive(original.memoryId)

        assertEquals(ArgusMemoryState.ARCHIVED, archived.state)
        assertTrue(memory.list().isEmpty())
        assertEquals(1, memory.list(includeArchived = true).size)

        val restored = memory.restore(original.memoryId)

        assertEquals(ArgusMemoryState.ACTIVE, restored.state)
        assertEquals(1, memory.list().size)
        assertEquals(3, memory.history(original.memoryId).size)
    }

    @Test
    fun keywordSearchFindsContentAndTags() = runBlocking {
        val repository = InMemoryMemoryRepository()
        val memory = ArgusMemory(repository) { 3000L }

        val item = memory.remember(
            type = ArgusMemoryType.STRATEGIC,
            content = "Локальная модель выполняет анализ на устройстве.",
            origin = ArgusMemoryOrigin.EXPERIMENT_RESULT,
            tags = listOf("Qwen3", "локальная модель")
        )

        val results = memory.searchByKeywords("Qwen3 анализ")

        assertEquals(1, results.size)
        assertEquals(item.memoryId, results.single().memoryId)
    }

    @Test
    fun relationToExistingMemoryIsAllowed() = runBlocking {
        val repository = InMemoryMemoryRepository()
        val memory = ArgusMemory(repository)

        val first = memory.remember(
            type = ArgusMemoryType.EPISODIC,
            content = "Первое событие.",
            origin = ArgusMemoryOrigin.WORKSHOP_EVENT
        )

        val second = memory.remember(
            type = ArgusMemoryType.SEMANTIC,
            content = "Знание, связанное с событием.",
            origin = ArgusMemoryOrigin.ARGUS_INFERENCE,
            relatedMemoryIds = listOf(first.memoryId)
        )

        assertEquals(listOf(first.memoryId), second.relatedMemoryIds)
    }

    @Test
    fun relationToUnknownMemoryIsRejected() = runBlocking {
        val repository = InMemoryMemoryRepository()
        val memory = ArgusMemory(repository)

        try {
            memory.remember(
                type = ArgusMemoryType.SEMANTIC,
                content = "Тестовая запись.",
                origin = ArgusMemoryOrigin.ARGUS_INFERENCE,
                relatedMemoryIds = listOf("unknown-memory-id")
            )
            fail("Ожидался отказ из-за неизвестной связи.")
        } catch (expected: IllegalArgumentException) {
            assertTrue(
                expected.message.orEmpty().contains("несуществующим")
            )
        }

        assertTrue(repository.snapshots.isEmpty())
    }

    @Test
    fun archivedMemoryIsExcludedFromKeywordSearch() = runBlocking {
        val repository = InMemoryMemoryRepository()
        val memory = ArgusMemory(repository)

        val item = memory.remember(
            type = ArgusMemoryType.SEMANTIC,
            content = "Сохранённое знание.",
            origin = ArgusMemoryOrigin.USER_STATEMENT,
            evidence = "Пользователь сообщил знание"
        )

        memory.archive(item.memoryId)

        assertFalse(
            memory.searchByKeywords("знание").any {
                it.memoryId == item.memoryId
            }
        )
    }

    private class InMemoryMemoryRepository : ArgusMemoryRepository {

        val snapshots = mutableListOf<ArgusMemoryItem>()

        override suspend fun appendSnapshot(item: ArgusMemoryItem) {
            val previous = snapshots
                .filter { it.memoryId == item.memoryId }
                .maxByOrNull { it.revision }

            if (previous == null) {
                require(item.revision == 1)
            } else {
                require(item.revision == previous.revision + 1)
            }

            snapshots.add(item)
        }

        override suspend fun readLatest(
            includeArchived: Boolean
        ): List<ArgusMemoryItem> {
            return snapshots
                .groupBy { it.memoryId }
                .values
                .mapNotNull { versions ->
                    versions.maxByOrNull { it.revision }
                }
                .filter {
                    includeArchived ||
                        it.state == ArgusMemoryState.ACTIVE
                }
        }

        override suspend fun readHistory(
            memoryId: String
        ): List<ArgusMemoryItem> {
            return snapshots
                .filter { it.memoryId == memoryId }
                .sortedBy { it.revision }
        }
    }
}
