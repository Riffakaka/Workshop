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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.treatlist.ru.argus.storage.ArgusEventLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ArgusDiagnosticsScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val engine = remember { LlamaCppEngine() }
    val eventLog = remember(context) {
        ArgusEventLog(context)
    }
    val modelFile = remember(context) {
        ArgusModelStorage.modelFile(context)
    }
    var modelFileExists by remember {
        mutableStateOf(modelFile.isFile && modelFile.length() > 0L)
    }

    var checking by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf(false) }
    var backendInfo by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var modelLoaded by remember {
        mutableStateOf(engine.isModelLoaded())
    }
    var modelLoading by remember { mutableStateOf(false) }
    var modelGenerating by remember { mutableStateOf(false) }
    var modelStatus by remember {
        mutableStateOf(
            if (modelLoaded) {
                "Модель уже загружена в память"
            } else {
                "Модель не загружена в оперативную память"
            }
        )
    }

    val cyan = Color(0xFF70F6FF)
    val white = Color(0xFFF3EFFF)
    val muted = Color(0xFF9AB4C8)
    val warning = Color(0xFFFFD166)
    val pink = Color(0xFFFF729D)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "АРГУС",
            color = cyan,
            fontSize = 25.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            "Диагностика интеллектуального ядра",
            color = white,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            "Проверяем JNI, нативный backend llama.cpp и локальную языковую модель.",
            color = muted,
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
                checking -> warning
                errorMessage != null -> pink
                checked -> cyan
                else -> muted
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
                                engine.getBackendInfo()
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
                containerColor = cyan,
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
                color = cyan,
                fontWeight = FontWeight.Bold
            )

            Text(
                backendInfo.orEmpty(),
                color = white,
                fontSize = 12.sp
            )
        }

        if (errorMessage != null) {
            Text(
                "ОШИБКА",
                color = pink,
                fontWeight = FontWeight.Bold
            )

            Text(
                errorMessage.orEmpty(),
                color = white,
                fontSize = 12.sp
            )
        }

        ArgusModelImportCard(
            onModelImported = {
                modelFileExists = true
            }
        )

        Text(
            "ЗАГРУЗКА ИНТЕЛЛЕКТА",
            color = cyan,
            fontWeight = FontWeight.Bold
        )

        Text(
            "Qwen3-1.7B · Q4_K_M\n" +
                "Контекст: 2048 токенов\n" +
                "Вычисления: CPU · 4 потока",
            color = white,
            fontSize = 13.sp
        )

        Text(
            "Состояние модели: $modelStatus",
            color = when {
                modelLoading -> warning
                modelLoaded -> cyan
                modelStatus.startsWith("Ошибка") -> pink
                else -> muted
            },
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )

        Button(
            onClick = {
                if (!modelLoading && !modelGenerating && !modelLoaded) {
                    modelLoading = true
                    modelStatus = "Загрузка GGUF и создание контекста..."

                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                engine.loadModel(
                                    modelFile = modelFile,
                                    contextSize = 2048,
                                    threads = 4
                                )
                            }
                        }

                        result.onSuccess { message ->
                            val loaded = withContext(Dispatchers.IO) {
                                engine.isModelLoaded()
                            }

                            modelLoaded = loaded
                            modelStatus = message
                        }.onFailure { error ->
                            modelLoaded = false
                            modelStatus =
                                "Ошибка: ${error.message ?: error::class.java.simpleName}"
                        }

                        modelLoading = false
                    }
                }
            },
            enabled = !modelLoading && !modelGenerating && !modelLoaded && modelFileExists,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = cyan,
                contentColor = Color(0xFF03111C)
            )
        ) {
            Text(
                when {
                    modelLoading -> "ЗАГРУЗКА МОДЕЛИ..."
                    modelLoaded -> "МОДЕЛЬ ЗАГРУЖЕНА"
                    !modelFileExists -> "СНАЧАЛА ИМПОРТИРУЙТЕ GGUF"
                    else -> "ЗАГРУЗИТЬ МОДЕЛЬ В ПАМЯТЬ"
                },
                fontWeight = FontWeight.Bold
            )
        }

        ArgusGenerationTestCard(
            engine = engine,
            eventLog = eventLog,
            modelLoaded = modelLoaded,
            modelOperationInProgress = modelLoading || modelGenerating,
            onGeneratingChanged = { generating ->
                modelGenerating = generating
            }
        )

        Button(
            onClick = {
                if (!modelLoading && !modelGenerating && modelLoaded) {
                    modelLoading = true
                    modelStatus = "Освобождение памяти..."

                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                engine.unloadModel()
                            }
                        }

                        result.onSuccess {
                            modelLoaded = false
                            modelStatus = "Модель выгружена из памяти"
                        }.onFailure { error ->
                            modelStatus =
                                "Ошибка выгрузки: ${error.message ?: error::class.java.simpleName}"
                        }

                        modelLoading = false
                    }
                }
            },
            enabled = !modelLoading && !modelGenerating && modelLoaded,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF243B55),
                contentColor = white
            )
        ) {
            Text(
                "ВЫГРУЗИТЬ МОДЕЛЬ И ОСВОБОДИТЬ ПАМЯТЬ",
                fontWeight = FontWeight.Bold
            )
        }

        Text(
            "Загрузка модели занимает оперативную память. " +
                "При первом запуске закройте тяжёлые приложения. " +
                "Пока модель загружается, не сворачивайте Мастерскую.",
            color = muted,
            fontSize = 12.sp
        )

        Text(
            "Следующий этап после успешной загрузки — токенизация, " +
                "обработка запросов и генерация текста.",
            color = muted,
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
