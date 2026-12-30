package app.treatlist.ru.argus.intelligence

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ArgusGenerationTestCard(
    engine: LlamaCppEngine,
    modelLoaded: Boolean,
    modelOperationInProgress: Boolean,
    onGeneratingChanged: (Boolean) -> Unit
) {
    val scope = rememberCoroutineScope()
    val conversation = remember(engine) {
        ArgusConversation(engine)
    }

    var conversationHistory by remember {
        mutableStateOf<List<ArgusConversationMessage>>(emptyList())
    }

    var prompt by remember {
        mutableStateOf(
            "Объясни в двух предложениях, что такое обратная связь " +
                "в системе управления."
        )
    }

    var errorMessage by remember { mutableStateOf<String?>(null) }
    var generationMetrics by remember {
        mutableStateOf<ArgusGenerationResult?>(null)
    }
    var generating by remember { mutableStateOf(false) }

    val cyan = Color(0xFF70F6FF)
    val white = Color(0xFFF3EFFF)
    val muted = Color(0xFF9AB4C8)
    val pink = Color(0xFFFF729D)
    val darkButton = Color(0xFF243B55)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            "ПРОВЕРКА ГЕНЕРАЦИИ",
            color = cyan,
            fontWeight = FontWeight.Bold
        )

        Text(
            "Тестируем токенизацию, вычисление следующих токенов " +
                "и формирование ответа локальной моделью Qwen3.",
            color = muted,
            fontSize = 12.sp
        )

        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Сообщение АРГУСУ") },
            enabled = !generating && !modelOperationInProgress,
            minLines = 3,
            maxLines = 5
        )

        Button(
            onClick = {
                if (
                    modelLoaded &&
                    !modelOperationInProgress &&
                    !generating &&
                    prompt.isNotBlank()
                ) {
                    generating = true
                    onGeneratingChanged(true)
                    errorMessage = null
                    generationMetrics = null

                    val request = prompt.trim()

                    scope.launch {
                        try {
                            val generated = withContext(Dispatchers.IO) {
                                conversation.generate(
                                    userMessage = request,
                                    maxTokens = 256
                                )
                            }

                            if (generated.text.startsWith("Ошибка")) {
                                errorMessage = generated.text
                            } else if (generated.text.isBlank()) {
                                errorMessage =
                                    "Модель вернула пустой ответ."
                                generationMetrics = generated
                            } else {
                                conversationHistory = conversation.snapshot()
                                generationMetrics = generated
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            errorMessage =
                                "Ошибка генерации: " +
                                    (error.message
                                        ?: error::class.java.simpleName)
                        } finally {
                            generating = false
                            onGeneratingChanged(false)
                        }
                    }
                }
            },
            enabled = modelLoaded &&
                !modelOperationInProgress &&
                !generating &&
                prompt.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = cyan,
                contentColor = Color(0xFF03111C),
                disabledContainerColor = darkButton,
                disabledContentColor = muted
            )
        ) {
            Text(
                when {
                    generating -> "МОДЕЛЬ ГЕНЕРИРУЕТ ОТВЕТ..."
                    modelOperationInProgress -> "ВЫПОЛНЯЕТСЯ ДРУГАЯ ОПЕРАЦИЯ"
                    !modelLoaded -> "СНАЧАЛА ЗАГРУЗИТЕ МОДЕЛЬ"
                    else -> "СГЕНЕРИРОВАТЬ ОТВЕТ"
                },
                fontWeight = FontWeight.Bold
            )
        }

        if (generating) {
            Text(
                "АРГУС обрабатывает запрос на устройстве. " +
                    "Вычисления выполняются локально на CPU.",
                color = muted,
                fontSize = 12.sp
            )
        }

        if (errorMessage != null) {
            Text(
                "ОШИБКА ГЕНЕРАЦИИ",
                color = pink,
                fontWeight = FontWeight.Bold
            )

            Text(
                errorMessage.orEmpty(),
                color = white,
                fontSize = 12.sp
            )
        }

        if (conversationHistory.isNotEmpty()) {
            Text(
                "ИСТОРИЯ ДИАЛОГА",
                color = cyan,
                fontWeight = FontWeight.Bold
            )

            conversationHistory.forEach { message ->
                val isUser =
                    message.role == ArgusConversationRole.USER

                Text(
                    if (isUser) "ТЫ" else "АРГУС",
                    color = if (isUser) muted else cyan,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )

                Text(
                    message.content,
                    color = white,
                    fontSize = 14.sp
                )
            }

            Button(
                onClick = {
                    conversation.clear()
                    conversationHistory = emptyList()
                    generationMetrics = null
                    errorMessage = null
                },
                enabled = !generating && !modelOperationInProgress,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = darkButton,
                    contentColor = white
                )
            ) {
                Text(
                    "НАЧАТЬ НОВЫЙ ДИАЛОГ",
                    fontWeight = FontWeight.Bold
                )
            }
        }

        generationMetrics?.takeIf {
            it.generatedTokens != null
        }?.let { metrics ->
            val generatedTokens = metrics.generatedTokens ?: 0
            val generationMs = metrics.generationDurationMs ?: 0L

            val tokensPerSecond = if (generationMs > 0L) {
                generatedTokens * 1000.0 / generationMs
            } else {
                null
            }

            val speedText = tokensPerSecond?.let {
                String.format(java.util.Locale.US, "%.2f", it)
            } ?: "—"

            Text(
                "ПРОИЗВОДИТЕЛЬНОСТЬ",
                color = cyan,
                fontWeight = FontWeight.Bold
            )

            Text(
                "Вход: ${metrics.promptTokens ?: 0} токенов",
                color = white,
                fontSize = 12.sp
            )

            Text(
                "Токенизация: ${metrics.tokenizationDurationMs ?: 0} мс",
                color = muted,
                fontSize = 12.sp
            )

            Text(
                "Обработка входа: " +
                    "${metrics.promptProcessingDurationMs ?: 0} мс",
                color = muted,
                fontSize = 12.sp
            )

            Text(
                "Выход: $generatedTokens токенов",
                color = white,
                fontSize = 12.sp
            )

            Text(
                "Генерация: $generationMs мс",
                color = muted,
                fontSize = 12.sp
            )

            Text(
                "Скорость: $speedText токенов/с",
                color = cyan,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )

            Text(
                "Общее время: ${metrics.durationMs} мс",
                color = muted,
                fontSize = 12.sp
            )
        }
    }
}
