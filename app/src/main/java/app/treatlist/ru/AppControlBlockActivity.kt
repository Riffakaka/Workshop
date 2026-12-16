package app.treatlist.ru

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
            BackHandler(enabled = true) {
                // Кнопка «Назад» не снимает блокировку.
            }

            val appLabel = rememberBlockedAppLabel(blockedPackage)
            val pixelFont = FontFamily(Font(R.font.press_start_2p))

            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFF050B16)
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {

                        Image(
                            painter = painterResource(R.drawable.block_screen_background),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.Center)
                                .padding(horizontal = 24.dp, vertical = 28.dp)
                                .verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = "ДОСТУП ЗАКРЫТ",
                                color = Color(0xFFFF6688),
                                fontFamily = pixelFont,
                                fontSize = 12.sp,
                                lineHeight = 20.sp,
                                textAlign = TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(30.dp))

                            Text(
                                text = appLabel,
                                color = Color(0xFF70F6FF),
                                fontFamily = pixelFont,
                                fontSize = 16.sp,
                                lineHeight = 24.sp,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )

                            Spacer(modifier = Modifier.height(22.dp))

                            Text(
                                text = "Для использования приложения необходимо приобрести время в Мастерской.",
                                color = Color(0xFFE4F2FF),
                                fontFamily = pixelFont,
                                fontSize = 8.sp,
                                lineHeight = 17.sp,
                                textAlign = TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(34.dp))

                            Box(
                                modifier = Modifier
                                    .width(300.dp)
                                    .height(66.dp)
                                    .clickable {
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
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.add_button_background),
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.FillBounds
                                )

                                Text(
                                    text = "ВЕРНУТЬСЯ В МАСТЕРСКУЮ",
                                    color = Color(0xFF70F6FF),
                                    fontFamily = pixelFont,
                                    fontSize = 8.sp,
                                    lineHeight = 14.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                )
                            }

                            Spacer(modifier = Modifier.height(24.dp))

                            Text(
                                text = "Кнопка «Назад» не закрывает блокировку.",
                                color = Color(0xFFB8C9D8),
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
