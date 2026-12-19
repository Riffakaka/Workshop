package app.treatlist.ru.argus.intelligence

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ArgusDiagnosticsScreen(
    onBack: () -> Unit
) {
    var checking by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf(false) }
    var backendInfo by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "АРГУС",
            color = Color(0xFF70F6FF),
            fontSize = 25.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            "Диагностика интеллектуального ядра",
            color = Color(0xFFF3EFFF),
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            "Проверяем загрузку JNI-библиотеки и инициализацию нативного backend llama.cpp.",
            color = Color(0xFF9AB4C8),
            fontSize = 13.sp
        )

        Text(
            "Состояние: " + when {
                checking -> "проверка выполняется"
                errorMessage != null -> "ошибка"
                checked -> "проверка завершена"
                else -> "ожидание проверки"
            },
            color = when {
                checking -> Color(0xFFFFD166)
                errorMessage != null -> Color(0xFFFF729D)
                checked -> Color(0xFF70F6FF)
                else -> Color(0xFF9AB4C8)
            },
            fontWeight = FontWeight.Bold
        )

        Button(
            onClick = {
                if (!checking && !checked) {
                    checking = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                LlamaCppEngine().getBackendInfo()
                            }
                        }

                        result.onSuccess {
                            backendInfo = it
                            errorMessage = null
                        }.onFailure {
                            errorMessage =
                                "${it::class.java.simpleName}: ${it.message ?: "нет описания ошибки"}"
                        }

                        checked = true
                        checking = false
                    }
                }
            },
            enabled = !checking && !checked,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF70F6FF),
                contentColor = Color(0xFF03111C)
            )
        ) {
            Text(
                if (checking) "ПРОВЕРКА..." else "ПРОВЕРИТЬ НАТИВНЫЙ ДВИЖОК",
                fontWeight = FontWeight.Bold
            )
        }

        if (backendInfo != null) {
            Text(
                "ИНФОРМАЦИЯ О BACKEND",
                color = Color(0xFF70F6FF),
                fontWeight = FontWeight.Bold
            )
            Text(
                backendInfo.orEmpty(),
                color = Color(0xFFF3EFFF),
                fontSize = 12.sp
            )
        }

        if (errorMessage != null) {
            Text(
                "ОШИБКА ЗАГРУЗКИ",
                color = Color(0xFFFF729D),
                fontWeight = FontWeight.Bold
            )
            Text(
                errorMessage.orEmpty(),
                color = Color(0xFFF3EFFF),
                fontSize = 12.sp
            )
        }

        ArgusModelImportCard()

        Text(
            "Важно: эта проверка ещё не загружает языковую модель GGUF " +
                "и не генерирует ответы. Она проверяет только нативный движок.",
            color = Color(0xFF9AB4C8),
            fontSize = 12.sp
        )

        Button(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("НАЗАД")
        }
    }
}
