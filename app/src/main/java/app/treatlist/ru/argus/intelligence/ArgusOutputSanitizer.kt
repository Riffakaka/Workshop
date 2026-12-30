package app.treatlist.ru.argus.intelligence

/**
 * Очищает ответы модели от служебных блоков <think>.
 *
 * Незакрытый блок скрывается до конца ответа,
 * чтобы его содержимое не попало в интерфейс и память.
 */
internal object ArgusOutputSanitizer {

    fun sanitize(source: String): String {
        val result = StringBuilder(source.length)
        val openTag = "<think>"
        val closeTag = "</think>"

        var position = 0
        var insideThinkingBlock = false

        while (position < source.length) {
            val openIndex = source.indexOf(
                openTag,
                position,
                ignoreCase = true
            )
            val closeIndex = source.indexOf(
                closeTag,
                position,
                ignoreCase = true
            )

            if (insideThinkingBlock) {
                if (closeIndex < 0) {
                    break
                }

                position = closeIndex + closeTag.length
                insideThinkingBlock = false
                continue
            }

            when {
                openIndex >= 0 &&
                    (closeIndex < 0 || openIndex < closeIndex) -> {
                    result.append(source, position, openIndex)
                    position = openIndex + openTag.length
                    insideThinkingBlock = true
                }

                closeIndex >= 0 -> {
                    result.append(source, position, closeIndex)
                    position = closeIndex + closeTag.length
                }

                else -> {
                    result.append(source, position, source.length)
                    break
                }
            }
        }

        return result.toString().trim()
    }
}
