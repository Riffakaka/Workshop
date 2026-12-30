package app.treatlist.ru.argus.intelligence

import org.junit.Assert.assertEquals
import org.junit.Test

class ArgusOutputSanitizerTest {

    @Test
    fun ordinaryTextRemainsUnchanged() {
        assertEquals(
            "Обычный ответ АРГУСа.",
            ArgusOutputSanitizer.sanitize("Обычный ответ АРГУСа.")
        )
    }

    @Test
    fun thinkingBlockIsRemoved() {
        assertEquals(
            "Ответ: 42",
            ArgusOutputSanitizer.sanitize(
                "Ответ: <think>Внутренний текст</think>42"
            )
        )
    }

    @Test
    fun multipleThinkingBlocksAreRemoved() {
        assertEquals(
            "ABC",
            ArgusOutputSanitizer.sanitize(
                "A<think>Первый блок</think>" +
                    "B<think>Второй блок</think>C"
            )
        )
    }

    @Test
    fun unclosedThinkingBlockHidesEverythingAfterIt() {
        assertEquals(
            "Видимый ответ",
            ArgusOutputSanitizer.sanitize(
                "Видимый ответ<think>Скрытый текст без закрывающего тега"
            )
        )
    }

    @Test
    fun strayClosingTagIsRemoved() {
        assertEquals(
            "Ответ дальше",
            ArgusOutputSanitizer.sanitize(
                "Ответ</think> дальше"
            )
        )
    }

    @Test
    fun tagsAreCaseInsensitive() {
        assertEquals(
            "Готово",
            ArgusOutputSanitizer.sanitize(
                "<THINK>Скрытый текст</THINK>Готово"
            )
        )
    }

    @Test
    fun emptyThinkingBlockIsRemoved() {
        assertEquals(
            "Текст",
            ArgusOutputSanitizer.sanitize(
                "Текст<think></think>"
            )
        )
    }
}
