package app.treatlist.ru.argus.intelligence

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

internal object ArgusModelStorage {
    const val MODEL_FILE_NAME = "qwen3-1.7b-q4_k_m.gguf"

    private const val EXPECTED_SHA256 =
        "d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5"

    fun modelFile(context: Context): File {
        return File(
            File(context.filesDir, "argus/models"),
            MODEL_FILE_NAME
        )
    }

    fun importModel(context: Context, uri: Uri): File {
        val target = modelFile(context)
        val directory = target.parentFile
            ?: throw IOException("Не удалось определить каталог модели")

        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Не удалось создать каталог модели")
        }

        val temporary = File(directory, "$MODEL_FILE_NAME.part")
        val digest = MessageDigest.getInstance("SHA-256")

        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Не удалось открыть выбранный файл")

            input.use { source ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    val maxBytes = 2_500_000_000L
                    var totalBytes = 0L

                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break

                        totalBytes += count
                        if (totalBytes > maxBytes) {
                            throw IOException("Файл превышает допустимый размер 2,5 ГБ")
                        }

                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                    }

                    output.fd.sync()
                }
            }

            val actualHash = digest.digest().joinToString("") {
                "%02x".format(it)
            }

            if (!actualHash.equals(EXPECTED_SHA256, ignoreCase = true)) {
                throw SecurityException(
                    "SHA-256 не совпадает. Файл не будет установлен."
                )
            }

            android.system.Os.rename(
                temporary.absolutePath,
                target.absolutePath
            )

            return target
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }
}

@Composable
internal fun ArgusModelImportCard(onModelImported: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val existingFile = remember {
        ArgusModelStorage.modelFile(context)
    }

    var importing by remember { mutableStateOf(false) }
    var modelPath by remember {
        mutableStateOf(
            if (existingFile.isFile && existingFile.length() > 0L) {
                existingFile.absolutePath
            } else {
                null
            }
        )
    }
    var status by remember {
        mutableStateOf(
            if (modelPath != null) {
                "Модель уже находится в хранилище"
            } else {
                "Модель ещё не импортирована"
            }
        )
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && !importing) {
            importing = true
            status = "Копирование и проверка SHA-256..."

            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        ArgusModelStorage.importModel(context, uri)
                    }
                }

                result.onSuccess { file ->
                    modelPath = file.absolutePath
                    status = "Импорт завершён. SHA-256 совпадает."
                    onModelImported()
                }.onFailure { error ->
                    status = "Ошибка импорта: ${
                        error.message ?: error::class.java.simpleName
                    }"
                }

                importing = false
            }
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(9.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    ) {
        Text(
            "ЛОКАЛЬНАЯ МОДЕЛЬ",
            color = Color(0xFF70F6FF),
            fontWeight = FontWeight.Bold
        )

        Text(
            "Qwen3-1.7B · GGUF · Q4_K_M",
            color = Color(0xFFF3EFFF),
            fontSize = 13.sp
        )

        Text(
            status,
            color = if (status.startsWith("Ошибка")) {
                Color(0xFFFF729D)
            } else {
                Color(0xFF9AB4C8)
            },
            fontSize = 12.sp
        )

        if (modelPath != null) {
            Text(
                modelPath.orEmpty(),
                color = Color(0xFF70F6FF),
                fontSize = 10.sp
            )
        }

        Button(
            onClick = {
                picker.launch(arrayOf("*/*"))
            },
            enabled = !importing,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF70F6FF),
                contentColor = Color(0xFF03111C)
            )
        ) {
            Text(
                if (importing) "ИМПОРТ..." else "ВЫБРАТЬ И ИМПОРТИРОВАТЬ GGUF",
                fontWeight = FontWeight.Bold
            )
        }
    }
}
