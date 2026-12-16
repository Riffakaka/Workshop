package app.treatlist.ru

import android.content.Context
import android.content.Intent
import android.content.ComponentName
import android.provider.Settings
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

internal data class ControlAppEntry(
    val packageName: String,
    val label: String
)

private const val CONTROL_PREFS = "workshop_app_control"
private const val CONTROL_PACKAGES_KEY = "selected_packages"

internal fun getLaunchableApps(context: Context): List<ControlAppEntry> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

    return pm.queryIntentActivities(intent, 0)
        .mapNotNull { info ->
            val packageName = info.activityInfo?.packageName ?: return@mapNotNull null
            if (packageName == context.packageName) return@mapNotNull null

            ControlAppEntry(
                packageName = packageName,
                label = info.loadLabel(pm).toString()
            )
        }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase(Locale.getDefault()) }
}


private fun isControlServiceEnabled(context: Context): Boolean {
    val expected = ComponentName(context, AppControlAccessibilityService::class.java)
    val enabledServices = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ).orEmpty()

    return enabledServices.split(':').any { entry ->
        ComponentName.unflattenFromString(entry) == expected
    }
}

@Composable
fun AppControlScreen() {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences(CONTROL_PREFS, Context.MODE_PRIVATE)
    }
    val installedApps = remember(context) {
        getLaunchableApps(context)
    }

    var selectedPackages by remember {
        mutableStateOf(
            prefs.getStringSet(CONTROL_PACKAGES_KEY, emptySet())?.toSet()
                ?: emptySet()
        )
    }
    var search by remember { mutableStateOf("") }
    var serviceEnabled by remember { mutableStateOf(isControlServiceEnabled(context)) }
    var foregroundPackage by remember { mutableStateOf("") }

    LaunchedEffect(context) {
        while (true) {
            serviceEnabled = isControlServiceEnabled(context)
            foregroundPackage = prefs.getString("foreground_package", "").orEmpty()
            delay(1000)
        }
    }

    val filteredApps = installedApps.filter {
        it.label.contains(search.trim(), ignoreCase = true) ||
            it.packageName.contains(search.trim(), ignoreCase = true)
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            "Контроль приложений",
            color = Color(0xFFF3EFFF),
            fontSize = 23.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            "Выбери приложения, использование которых будет контролировать Мастерская. Позже их можно будет открывать за купленное время.",
            color = Color(0xFF9AB4C8),
            fontSize = 13.sp
        )

        Text(
            "Состояние службы: " + if (serviceEnabled) "включена" else "выключена",
            color = if (serviceEnabled) Color(0xFF70F6FF) else Color(0xFFFFB36B),
            fontWeight = FontWeight.Bold
        )

        Button(
            onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (serviceEnabled) "Открыть настройки специальных возможностей"
                else "Включить контроль в настройках Android"
            )
        }

        if (serviceEnabled) {
            Text(
                if (foregroundPackage.isBlank())
                    "Служба активна. Выбранное приложение пока не обнаружено."
                else
                    "Обнаружено выбранное приложение: $foregroundPackage",
                color = Color(0xFF9AB4C8),
                fontSize = 12.sp
            )
        }

        Text(
            "Выбрано: ${selectedPackages.size}",
            color = Color(0xFF70F6FF),
            fontWeight = FontWeight.Bold
        )

        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Поиск приложений") },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color(0xFFF3EFFF),
                unfocusedTextColor = Color(0xFFF3EFFF),
                focusedBorderColor = Color(0xFF70F6FF),
                unfocusedBorderColor = Color(0xFF315B83),
                focusedLabelColor = Color(0xFF70F6FF),
                unfocusedLabelColor = Color(0xFF9AB4C8)
            ),
            shape = RoundedCornerShape(0.dp)
        )

        if (installedApps.isEmpty()) {
            Text(
                "Не удалось получить список установленных приложений.",
                color = Color(0xFFFF729D)
            )
        } else if (filteredApps.isEmpty()) {
            Text(
                "Ничего не найдено.",
                color = Color(0xFF9AB4C8)
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filteredApps, key = { it.packageName }) { app ->
                    val checked = app.packageName in selectedPackages

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFF0A1728)
                        ),
                        shape = RoundedCornerShape(0.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    app.label,
                                    color = Color(0xFFF3EFFF),
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    app.packageName,
                                    color = Color(0xFF9AB4C8),
                                    fontSize = 9.sp
                                )
                            }

                            Checkbox(
                                checked = checked,
                                onCheckedChange = { enabled ->
                                    val next = if (enabled) {
                                        selectedPackages + app.packageName
                                    } else {
                                        selectedPackages - app.packageName
                                    }

                                    selectedPackages = next
                                    prefs.edit()
                                        .putStringSet(
                                            CONTROL_PACKAGES_KEY,
                                            next.toSet()
                                        )
                                        .apply()
                                },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = Color(0xFF70F6FF),
                                    uncheckedColor = Color(0xFF9AB4C8),
                                    checkmarkColor = Color(0xFF03111C)
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}
