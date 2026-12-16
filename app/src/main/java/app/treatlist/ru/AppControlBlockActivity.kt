package app.treatlist.ru

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class AppControlBlockActivity : ComponentActivity() {

    companion object {
        const val EXTRA_BLOCKED_PACKAGE = "blocked_package"
    }

    private var blockedPackage by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        blockedPackage = intent.getStringExtra(EXTRA_BLOCKED_PACKAGE).orEmpty()

        window.statusBarColor = android.graphics.Color.rgb(5, 11, 22)
        window.navigationBarColor = android.graphics.Color.rgb(5, 11, 22)

        setContent {
            BackHandler(enabled = true) { }

            val appLabel = rememberBlockedAppLabel(blockedPackage)
            val pixelFont = FontFamily(Font(R.font.press_start_2p))

            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFF050B16)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF050B16))
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            "ДОСТУП ЗАКРЫТ",
                            color = Color(0xFFFF6688),
                            fontFamily = pixelFont,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )

                        Spacer(Modifier.height(24.dp))

                        Text(
                            appLabel,
                            color = Color(0xFF70F6FF),
                            fontFamily = pixelFont,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )

                        Spacer(Modifier.height(16.dp))

                        Text(
                            "Для использования приложения необходимо приобрести время в Мастерской.",
                            color = Color(0xFFE4F2FF),
                            fontFamily = pixelFont,
                            fontSize = 8.sp,
                            lineHeight = 17.sp,
                            textAlign = TextAlign.Center
                        )

                        Spacer(Modifier.height(32.dp))

                        Button(
                            onClick = {
                                startActivity(
                                    Intent(
                                        this@AppControlBlockActivity,
                                        MainActivity::class.java
                                    ).addFlags(
                                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                                    )
                                )
                                finish()
                            },
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF70F6FF),
                                contentColor = Color.White
                            )
                        ) {
                            Text(
                                "ВЕРНУТЬСЯ В МАСТЕРСКУЮ",
                                fontFamily = pixelFont,
                                fontSize = 8.sp,
                                textAlign = TextAlign.Center
                            )
                        }

                        Spacer(Modifier.height(16.dp))

                        Text(
                            "Кнопка «Назад» не закрывает блокировку.",
                            color = Color(0xFF9AB4C8),
                            fontFamily = pixelFont,
                            fontSize = 7.sp,
                            lineHeight = 14.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        blockedPackage = intent.getStringExtra(EXTRA_BLOCKED_PACKAGE).orEmpty()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        // Блокирующий экран нельзя закрыть кнопкой «Назад».
    }

    override fun onStop() {
        super.onStop()
        getSharedPreferences("workshop_app_control", MODE_PRIVATE)
            .edit()
            .putBoolean("blocker_launch_pending", false)
            .remove("blocker_launch_pending_at")
            .apply()
    }

    private fun rememberBlockedAppLabel(packageName: String): String {
        if (packageName.isBlank()) return "Приложение"
        return runCatching {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(packageName)
    }
}
