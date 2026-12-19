package app.treatlist.ru

import app.treatlist.ru.argus.intelligence.ArgusDiagnosticsScreen

import kotlin.math.roundToInt
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.Canvas
import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.max

private const val PREFS = "workshop_local_v1"
private const val DATA_KEY = "data"
private const val CHANNEL_ID = "workshop_reminders"

private data class TaskItem(
    val id: String = UUID.randomUUID().toString(), val title: String, val coins: Int,
    val whenLabel: String = "В любое время", val date: String? = null,
    val repeat: String = "Никогда", val intervalDays: Int = 2, val timesPerDay: Int = 1,
    val completedCount: Int = 0, val reminder: Boolean = false, val reminderTime: String = "09:00",
    val cycleStartedAt: Long? = null, val lastCompletedAt: Long? = null
) { val done get() = completedCount >= if (repeat == "Никогда") 1 else max(1, timesPerDay) }
private data class RewardItem(val id: String = UUID.randomUUID().toString(), val title: String, val price: Int, val limit: Int? = null, val bought: Int = 0, val useEnabled: Boolean = true, val accessMinutes: Int? = null, val accessPackages: Set<String> = emptySet())
private data class OwnedItem(
    val id: String = UUID.randomUUID().toString(),
    val rewardId: String,
    val title: String,
    val boughtAt: Long,
    val usedAt: Long? = null,
    val useEnabled: Boolean = true,
    val accessMinutes: Int? = null,
    val accessPackages: Set<String> = emptySet()
)
private data class HistoryItem(val id: String = UUID.randomUUID().toString(), val text: String, val amount: Int, val date: Long, val kind: String)
private data class AppData(val coins: Int = 0, val tasks: List<TaskItem> = emptyList(), val rewards: List<RewardItem> = emptyList(), val owned: List<OwnedItem> = emptyList(), val history: List<HistoryItem> = emptyList())

private fun formatAccessTime(millis: Long): String {
    val seconds = ((millis.coerceAtLeast(0L) + 999L) / 1000L)
    val hours = seconds / 3600L
    val minutes = (seconds % 3600L) / 60L
    val remainingSeconds = seconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, remainingSeconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, remainingSeconds)
    }
}

private fun isAccessGrantQueued(
    grant: AppAccessGrant?,
    allGrants: Collection<AppAccessGrant>
): Boolean {
    val current = grant ?: return false
    val activationTime = current.activatedAt ?: return false
    if (current.remainingMillis <= 0L) return false

    return allGrants.any { other ->
        other.id != current.id &&
            other.isActivated &&
            other.remainingMillis > 0L &&
            (other.activatedAt ?: Long.MAX_VALUE) < activationTime &&
            other.packages.intersect(current.packages).isNotEmpty()
    }
}

private fun saveData(context: Context, d: AppData) {
    val root = JSONObject().put("coins", d.coins)
    root.put("tasks", JSONArray().apply { d.tasks.forEach { t -> put(JSONObject().apply {
        put("id",t.id); put("title",t.title); put("coins",t.coins); put("when",t.whenLabel); put("date",t.date ?: JSONObject.NULL)
        put("repeat",t.repeat); put("interval",t.intervalDays); put("times",t.timesPerDay); put("count",t.completedCount)
        put("reminder",t.reminder); put("reminderTime",t.reminderTime); put("cycle",t.cycleStartedAt ?: JSONObject.NULL); put("last",t.lastCompletedAt ?: JSONObject.NULL)
    }) } })
    root.put("rewards", JSONArray().apply { d.rewards.forEach { r -> put(JSONObject().put("id",r.id).put("title",r.title).put("price",r.price).put("limit",r.limit ?: JSONObject.NULL).put("bought",r.bought).put("use",r.useEnabled).put("accessMinutes",r.accessMinutes ?: JSONObject.NULL).put("accessPackages",JSONArray(r.accessPackages))) } })
    root.put("owned", JSONArray().apply { d.owned.forEach { o -> put(JSONObject().put("id",o.id).put("rewardId",o.rewardId).put("title",o.title).put("bought",o.boughtAt).put("used",o.usedAt ?: JSONObject.NULL).put("use",o.useEnabled).put("accessMinutes",o.accessMinutes ?: JSONObject.NULL).put("accessPackages",JSONArray(o.accessPackages))) } })
    root.put("history", JSONArray().apply { d.history.forEach { h -> put(JSONObject().put("id",h.id).put("text",h.text).put("amount",h.amount).put("date",h.date).put("kind",h.kind)) } })
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(DATA_KEY, root.toString()).apply()
}
private fun loadData(context: Context): AppData = runCatching {
    val root = JSONObject(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(DATA_KEY, "{}") ?: "{}")
    fun nullableString(o: JSONObject, k: String) = if (o.isNull(k)) null else o.optString(k)
    fun nullableLong(o: JSONObject, k: String) = if (o.isNull(k)) null else o.optLong(k)
    val tasks = root.optJSONArray("tasks") ?: JSONArray()
    val rewards = root.optJSONArray("rewards") ?: JSONArray()
    val owned = root.optJSONArray("owned") ?: JSONArray()
    val history = root.optJSONArray("history") ?: JSONArray()
    AppData(root.optInt("coins"), (0 until tasks.length()).map { i -> tasks.getJSONObject(i).let { o -> TaskItem(
        id=o.optString("id",UUID.randomUUID().toString()), title=o.optString("title"), coins=o.optInt("coins"), whenLabel=o.optString("when","В любое время"), date=nullableString(o,"date"),
        repeat=o.optString("repeat","Никогда"), intervalDays=o.optInt("interval",2), timesPerDay=o.optInt("times",1), completedCount=o.optInt("count"),
        reminder=o.optBoolean("reminder"), reminderTime=o.optString("reminderTime","09:00"), cycleStartedAt=nullableLong(o,"cycle"), lastCompletedAt=nullableLong(o,"last")
    ) } }, (0 until rewards.length()).map { i -> rewards.getJSONObject(i).let { o -> RewardItem(id=o.optString("id"),title=o.optString("title"),price=o.optInt("price"),limit=if(o.isNull("limit")) null else o.optInt("limit"),bought=o.optInt("bought"),useEnabled=o.optBoolean("use",true),accessMinutes=if(o.isNull("accessMinutes")) null else o.optInt("accessMinutes"),accessPackages=(o.optJSONArray("accessPackages") ?: JSONArray()).let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }) } },
        (0 until owned.length()).map { i -> owned.getJSONObject(i).let { o ->
            OwnedItem(
                id = o.optString("id"),
                rewardId = o.optString("rewardId"),
                title = o.optString("title"),
                boughtAt = o.optLong("bought"),
                usedAt = nullableLong(o, "used"),
                useEnabled = o.optBoolean("use", true),
                accessMinutes = if (o.isNull("accessMinutes")) null else o.optInt("accessMinutes"),
                accessPackages = (o.optJSONArray("accessPackages") ?: JSONArray()).let { a ->
                    (0 until a.length()).map { a.optString(it) }.toSet()
                }
            )
        } },
        (0 until history.length()).map { i -> history.getJSONObject(i).let { o -> HistoryItem(o.optString("id"),o.optString("text"),o.optInt("amount"),o.optLong("date"),o.optString("kind")) } })
}.getOrDefault(AppData())

private object ReminderScheduler {
    fun sync(context: Context, tasks: List<TaskItem>) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString("alarm_ids", "")?.split(',')?.filter { it.isNotBlank() }?.forEach { s ->
            val id = s.toIntOrNull() ?: return@forEach
            val pi = PendingIntent.getBroadcast(context, id, Intent(context, ReminderReceiver::class.java), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
            if (pi != null) am.cancel(pi)
        }
        val ids = mutableListOf<Int>()
        val now = Calendar.getInstance()
        tasks.filter { it.reminder && !it.done || it.reminder && it.repeat != "Никогда" }.forEach { task ->
            val (hh, mm) = task.reminderTime.split(":").mapNotNull { it.toIntOrNull() }.let { (it.getOrNull(0) ?: 9) to (it.getOrNull(1) ?: 0) }
            val anchor = Calendar.getInstance().apply {
                val anchorMillis = task.lastCompletedAt ?: task.cycleStartedAt ?: task.date?.let { runCatching { java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(it)?.time }.getOrNull() } ?: now.timeInMillis
                timeInMillis = anchorMillis; set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0)
            }
            val start = Calendar.getInstance().apply { timeInMillis = now.timeInMillis; set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0) }
            for (offset in 0..60) {
                if (ids.size >= 400) break
                val day = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, offset) }
                val elapsed = ((day.timeInMillis - anchor.timeInMillis) / 86400000L).toInt()
                val matches = if (task.repeat == "Никогда") {
                    val due = task.date?.let { runCatching { java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(it) }.getOrNull() }
                    val dueKey = due?.let { java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(it) }
                    val todayAt = (start.clone() as Calendar).apply { set(Calendar.HOUR_OF_DAY,hh);set(Calendar.MINUTE,mm) }.timeInMillis
                    val expectedOffset = if (dueKey == null && todayAt <= System.currentTimeMillis()) 1 else 0
                    !task.done && if (dueKey == null) offset == expectedOffset else dueKey == java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(day.time)
                } else when(task.repeat) {
                    "Каждый день" -> true
                    "По будням" -> day.get(Calendar.DAY_OF_WEEK) !in listOf(Calendar.SATURDAY, Calendar.SUNDAY)
                    "Каждую неделю" -> elapsed >= 0 && elapsed % 7 == 0
                    "Каждые несколько дней" -> elapsed >= 0 && elapsed % max(1,task.intervalDays) == 0
                    else -> false
                }
                if (!matches) continue
                day.set(Calendar.HOUR_OF_DAY,hh); day.set(Calendar.MINUTE,mm); day.set(Calendar.SECOND,0); day.set(Calendar.MILLISECOND,0)
                if (day.timeInMillis <= System.currentTimeMillis()) continue
                val request = (task.id.hashCode() * 31 + offset) and 0x7fffffff
                val intent = Intent(context, ReminderReceiver::class.java).putExtra("title", task.title).putExtra("id", request)
                val pi = PendingIntent.getBroadcast(context, request, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                runCatching { if (Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, day.timeInMillis, pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, day.timeInMillis, pi) }
                ids += request
            }
        }
        prefs.edit().putString("alarm_ids", ids.joinToString(",")).apply()
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel(CHANNEL_ID,"Напоминания задач",NotificationManager.IMPORTANCE_DEFAULT))
        val title = intent.getStringExtra("title") ?: "Твоя задача ждёт"
        val open = PendingIntent.getActivity(context, 0, Intent(context,MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context,CHANNEL_ID).setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Мастерская").setContentText("Пора выполнить задачу: $title").setContentIntent(open).setAutoCancel(true).build()
        if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context,Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) NotificationManagerCompat.from(context).notify(intent.getIntExtra("id",System.currentTimeMillis().toInt()),notification)
    }
}
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { ReminderScheduler.sync(context,loadData(context).tasks) }
}

private val DarkBg = Color(0xFF050B16)
private val DarkCard = Color(0xFF0A1728)
private val Purple = Color(0xFFB66CFF)
private val NeonCyan = Color(0xFF70F6FF)
private val NeonViolet = Color(0xFF9B5CFF)
private val PanelBorder = Color(0xFF315B83)
private val LightBg = Color(0xFFF7F1FF)
private val LightCard = Color(0xFFFFFAFF)
private val HandjetFont = FontFamily(Font(R.font.handjet))
private val PixelFont = FontFamily(Font(R.font.press_start_2p))
private val WorkshopTypography = Typography().run { copy(
    displayLarge = displayLarge.copy(fontFamily = HandjetFont),
    displayMedium = displayMedium.copy(fontFamily = HandjetFont),
    displaySmall = displaySmall.copy(fontFamily = HandjetFont),
    headlineLarge = headlineLarge.copy(fontFamily = HandjetFont),
    headlineMedium = headlineMedium.copy(fontFamily = HandjetFont),
    headlineSmall = headlineSmall.copy(fontFamily = HandjetFont),
    titleLarge = titleLarge.copy(fontFamily = HandjetFont),
    titleMedium = titleMedium.copy(fontFamily = HandjetFont),
    titleSmall = titleSmall.copy(fontFamily = HandjetFont),
    bodyLarge = bodyLarge.copy(fontFamily = HandjetFont),
    bodyMedium = bodyMedium.copy(fontFamily = HandjetFont),
    bodySmall = bodySmall.copy(fontFamily = HandjetFont),
    labelLarge = labelLarge.copy(fontFamily = HandjetFont),
    labelMedium = labelMedium.copy(fontFamily = HandjetFont),
    labelSmall = labelSmall.copy(fontFamily = HandjetFont)
)}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(9,5,28)
        window.navigationBarColor = android.graphics.Color.rgb(9,5,28)
        window.decorView.systemUiVisibility = 0
        setContent { WorkshopApp() }
    }
}


@Composable
private fun PixelSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val halfWidth = with(density) { 8.dp.toPx() }
    val trackHalf = with(density) { 3.dp.toPx() }
    val thumbHalfHeight = with(density) { 10.dp.toPx() }

    fun updateAt(x: Float, width: Float) {
        val left = halfWidth
        val right = (width - halfWidth).coerceAtLeast(left + 1f)
        val fraction = ((x - left) / (right - left)).coerceIn(0f, 1f)
        val intervals = (steps + 1).coerceAtLeast(1)
        val stepSize = (valueRange.endInclusive - valueRange.start) / intervals
        val raw = valueRange.start + fraction * (valueRange.endInclusive - valueRange.start)
        val snapped = valueRange.start +
            (((raw - valueRange.start) / stepSize).roundToInt() * stepSize)
        onValueChange(snapped.coerceIn(valueRange.start, valueRange.endInclusive))
    }

    Canvas(
        modifier = modifier
            .pointerInput(valueRange, steps) {
                detectTapGestures { updateAt(it.x, size.width.toFloat()) }
            }
            .pointerInput(valueRange, steps) {
                detectDragGestures(
                    onDragStart = { updateAt(it.x, size.width.toFloat()) },
                    onDrag = { change, _ ->
                        change.consume()
                        updateAt(change.position.x, size.width.toFloat())
                    }
                )
            }
    ) {
        val left = halfWidth
        val right = (size.width - halfWidth).coerceAtLeast(left)
        val fraction = ((value - valueRange.start) /
            (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.001f))
            .coerceIn(0f, 1f)
        val thumbX = left + (right - left) * fraction
        val centerY = size.height / 2f
        val active = NeonCyan
        val inactive = Color(0xFF29465C)
        val thumb = active
        val outline = Color(0xFF071321)

        // Квадратная дорожка.
        drawRect(
            inactive,
            Offset(left, centerY - trackHalf),
            Size(right - left, trackHalf * 2)
        )
        drawRect(
            active,
            Offset(left, centerY - trackHalf),
            Size((thumbX - left).coerceAtLeast(0f), trackHalf * 2)
        )

        // Пиксельные деления.
        if (steps > 0) {
            for (i in 1..steps) {
                val x = left + (right - left) * i / (steps + 1)
                drawRect(
                    outline,
                    Offset(x - 1.dp.toPx(), centerY - 2.dp.toPx()),
                    Size(2.dp.toPx(), 4.dp.toPx())
                )
            }
        }

        // Прямоугольный бегунок с пиксельной окантовкой.
        drawRect(
            thumb,
            Offset(thumbX - 6.dp.toPx(), centerY - thumbHalfHeight),
            Size(12.dp.toPx(), thumbHalfHeight * 2)
        )
        drawRect(
            thumb,
            Offset(thumbX - 4.dp.toPx(), centerY - 8.dp.toPx()),
            Size(8.dp.toPx(), 16.dp.toPx())
        )
    }
}

@Composable
private fun WorkshopApp() {
    val context = LocalContext.current
    var data by remember { mutableStateOf(loadData(context)) }
    var appResumed by remember { mutableStateOf(false) }
    var taskClock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var inventoryClock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var tab by remember { mutableStateOf("Задачи") }
    var previousTab by remember { mutableStateOf("Задачи") }
    BackHandler(enabled = tab == "Контроль" || tab == "АРГУС") { tab = previousTab }
    var taskDialog by remember { mutableStateOf(false) }
    var rewardDialog by remember { mutableStateOf(false) }
    var editingReward by remember { mutableStateOf<RewardItem?>(null) }
    var editing by remember { mutableStateOf<TaskItem?>(null) }
    var completing by remember { mutableStateOf<TaskItem?>(null) }
    var completionQty by remember { mutableIntStateOf(1) }
    var deleting by remember { mutableStateOf<TaskItem?>(null) }
    var buyingReward by remember { mutableStateOf<RewardItem?>(null) }
    var removingReward by remember { mutableStateOf<RewardItem?>(null) }
    var using by remember { mutableStateOf<List<OwnedItem>?>(null) }
    var useQty by remember { mutableIntStateOf(1) }
    var search by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("Все операции") }
    var period by remember { mutableStateOf("За всё время") }
    var notice by remember { mutableStateOf("") }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notice = if (granted) "Уведомления разрешены." else "Разреши уведомления в настройках Android."
        if (granted && Build.VERSION.SDK_INT >= 31) {
            val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!alarms.canScheduleExactAlarms()) runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
    fun update(next: AppData) { data = next; saveData(context,next); ReminderScheduler.sync(context,next.tasks) }
    DisposableEffect(context) {
        var currentContext: Context = context
        while (currentContext !is ComponentActivity && currentContext is ContextWrapper) {
            currentContext = currentContext.baseContext
        }
        val activity = currentContext as? ComponentActivity
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    appResumed = true
                    taskClock = System.currentTimeMillis()
                }
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> appResumed = false
                else -> Unit
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }
    LaunchedEffect(appResumed, tab) {
        if (appResumed && tab == "Задачи") {
            while (true) {
                taskClock = System.currentTimeMillis()
                delay(60_000)
            }
        }
    }

    LaunchedEffect(appResumed, tab) {
        if (appResumed && tab == "Инвентарь") {
            while (true) {
                inventoryClock = System.currentTimeMillis()
                delay(1000L)
            }
        }
    }

    LaunchedEffect(appResumed) {
        if (appResumed) {
            while (true) {
                val snapshot = loadData(context)
                val outstanding = snapshot.owned.filter {
                    it.accessMinutes != null && it.usedAt == null
                }

                if (outstanding.isEmpty()) {
                    delay(3000L)
                    continue
                }

                // Восстанавливаем запись таймера, если покупка успела
                // сохраниться в инвентаре, но не в хранилище доступа.
                outstanding.forEach { item ->
                    if (AppAccessStore.getGrantForOwnedId(context, item.id) == null) {
                        AppAccessStore.addPendingGrant(
                            context,
                            item.id,
                            item.rewardId,
                            item.title,
                            item.accessPackages,
                            item.accessMinutes ?: 0
                        )
                    }
                }

                val completed = outstanding.filter { item ->
                    val grant = AppAccessStore.getGrantForOwnedId(context, item.id)
                    grant != null && grant.isActivated && grant.remainingMillis <= 0L
                }

                if (completed.isNotEmpty()) {
                    val completedIds = completed.map { it.id }.toSet()
                    val now = System.currentTimeMillis()

                    update(
                        snapshot.copy(
                            owned = snapshot.owned.map {
                                if (it.id in completedIds) it.copy(usedAt = now) else it
                            },
                            history = completed.map {
                                HistoryItem(
                                    text = it.title,
                                    amount = 1,
                                    date = now,
                                    kind = "used"
                                )
                            } + snapshot.history
                        )
                    )
                }

                delay(1000L)
            }
        }
    }
    val latestData by rememberUpdatedState(data)
    LaunchedEffect(Unit) {
        while (true) {
            val current = latestData
            val now = System.currentTimeMillis()
            val retained = current.owned.filterNot { owned ->
                owned.usedAt != null && now - owned.usedAt >= 72L * 60L * 60L * 1000L
            }
            if (retained.size != current.owned.size) {
                update(current.copy(owned = retained))
            }
            delay(60_000L)
        }
    }
    LaunchedEffect(data.tasks) {
        while (true) {
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val refreshed = data.tasks.map { task ->
                val anchor = task.cycleStartedAt ?: task.lastCompletedAt
                val anchorDay = anchor?.let { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(it)) }
                val days = if (anchorDay == null) 0 else runCatching { ((SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(today)!!.time - SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(anchorDay)!!.time) / 86400000L).toInt() }.getOrDefault(0)
                val weekday = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
                val expired = when(task.repeat) {
                    "Каждый день" -> anchorDay != null && today != anchorDay
                    "По будням" -> anchorDay != null && today != anchorDay && weekday !in listOf(Calendar.SATURDAY,Calendar.SUNDAY)
                    "Каждую неделю" -> days >= 7
                    "Каждые несколько дней" -> days >= max(1,task.intervalDays)
                    else -> false
                }
                if(expired) task.copy(completedCount=0,cycleStartedAt=null,lastCompletedAt=null) else task
            }
            if (refreshed != data.tasks) update(data.copy(tasks=refreshed))
            delay(60_000)
        }
    }
    LaunchedEffect(Unit) { ReminderScheduler.sync(context,data.tasks) }
    val bg = DarkBg
    val card = DarkCard
    val fg = Color(0xFFF3EFFF)
    val muted = Color(0xFF9AB4C8)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = NeonCyan,
            onPrimary = Color(0xFF03111C),
            secondary = NeonViolet,
            onSecondary = Color.White,
            primaryContainer = Color(0xFF12334A),
            onPrimaryContainer = NeonCyan,
            secondaryContainer = Color(0xFF30204D),
            onSecondaryContainer = Color(0xFFE8C8FF),
            background = bg,
            surface = card,
            surfaceVariant = Color(0xFF101F32),
            onSurface = fg,
            onSurfaceVariant = muted,
            onBackground = fg,
            outline = PanelBorder,
            outlineVariant = Color(0xFF243D59),
            error = Color(0xFFFF729D)
        ),
        typography = WorkshopTypography
    ) {
        Box(Modifier.fillMaxSize().pixelBackdrop()) {
            if (tab == "Контроль" || tab == "АРГУС") {
                Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 17.dp)) {
                    if (tab == "Контроль") {
                        AppControlScreen()
                    } else {
                        ArgusDiagnosticsScreen(onBack = { tab = previousTab })
                    }
                }
            } else {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal=17.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(top=16.dp,bottom=16.dp),
                    verticalAlignment=Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Мастерская",
                            fontFamily=PixelFont,
                            fontSize=15.sp,
                            fontWeight=FontWeight.ExtraBold,
                            color=NeonCyan,
                            maxLines=1,
                            softWrap=false,
                            overflow=TextOverflow.Clip
                        )
                    }
                    Text(
                        "АРГУС",
                        modifier = Modifier
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                            .clickable {
                                previousTab = tab
                                tab = "АРГУС"
                            },
                        color = NeonCyan,
                        fontFamily = PixelFont,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        Modifier.padding(horizontal=11.dp,vertical=9.dp),
                        verticalAlignment=Alignment.CenterVertically
                    ) {
                        Image(
                            painter = painterResource(R.drawable.skint),
                            contentDescription = "Скинт",
                            modifier = Modifier.size(20.dp),
                            contentScale = ContentScale.Fit
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "${data.coins}",
                            fontFamily=HandjetFont,
                            fontSize=20.sp,
                            fontWeight=FontWeight.Bold,
                            color=Color(0xFF17A5FF)
                        )
                    }
                }
                if (notice.isNotBlank()) Text(notice,color=Color(0xFFE8C5FF),fontSize=12.sp,modifier=Modifier.fillMaxWidth().padding(bottom=10.dp))
                Column(Modifier.fillMaxWidth().padding(bottom=18.dp), verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    listOf(
                        "Задачи" to Icons.Default.Checklist,
                        "Магазин" to Icons.Default.CardGiftcard,
                        "Инвентарь" to Icons.Default.Backpack,
                        "История" to Icons.Default.History,
                    ).chunked(2).forEach { rowItems ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            rowItems.forEach { (label, icon) ->
                                val selected = tab == label
                                Box(
                                    Modifier.weight(1f)
                                        .height(70.dp)
                                        .clickable { tab = label },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Image(
                                        painter = painterResource(R.drawable.section_panel_background),
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.FillBounds
                                    )
                                    Column(horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.Center) {
                                        Spacer(Modifier.height(5.dp))
                                        Icon(icon,null,tint=if(selected) NeonCyan else Color(0xFF9AB4C8),modifier=Modifier.size(24.dp))
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            label,
                                            fontSize=15.sp,
                                            fontWeight=FontWeight.Bold,
                                            color=if(selected) NeonCyan else Color(0xFFB3C5D8),
                                            maxLines=1,
                                            fontFamily=HandjetFont
                                        )
                                    }
                                }
                            }
                        }
                    }
                    }
                when(tab) {
                    "Задачи" -> TaskScreen(data,taskClock,fg,muted,card,{ editing=null;taskDialog=true },{ completing=it;completionQty=1 },{ deleting=it },{ editing=it;taskDialog=true })
                    "Магазин" -> ShopScreen(data,fg,muted,card,{editingReward=null;rewardDialog=true},{ r -> buyingReward=r },{ r -> removingReward=r },{ r -> editingReward=r;rewardDialog=true })
                    "Инвентарь" -> InventoryScreen(
                        data,
                        fg,
                        muted,
                        card,
                        inventoryClock,
                        { stack -> using = stack; useQty = 1 },
                        { item ->
                            val activated = AppAccessStore.activateGrants(context, listOf(item.id))
                            if (item.id in activated) {
                                inventoryClock = System.currentTimeMillis()
                                val launchIntent = item.accessPackages.asSequence()
                                    .mapNotNull { context.packageManager.getLaunchIntentForPackage(it) }
                                    .firstOrNull()

                                if (launchIntent != null) {
                                    runCatching {
                                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        context.startActivity(launchIntent)
                                    }.onFailure {
                                        notice = "Награда активирована, но приложение не удалось открыть."
                                    }
                                } else {
                                    notice = "Награда активирована, но приложение не удалось открыть."
                                }
                            } else {
                                notice = "Не удалось активировать эту награду."
                            }
                        }
                    )
                    else -> HistoryScreen(data,fg,muted,card,search,{search=it},kind,{kind=it},period,{period=it})
                }
                Spacer(Modifier.height(18.dp))
            }
            }

            if (tab == "Контроль" || tab == "АРГУС") {
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .width(28.dp)
                        .pointerInput(tab) {
                            var drag = 0f
                            detectHorizontalDragGestures(
                                onHorizontalDrag = { change, amount ->
                                    change.consume()
                                    drag += amount
                                },
                                onDragEnd = {
                                    if (drag < -72.dp.toPx()) tab = previousTab
                                }
                            )
                        }
                )
            } else {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxHeight()
                        .width(28.dp)
                        .pointerInput(tab) {
                            var drag = 0f
                            detectHorizontalDragGestures(
                                onHorizontalDrag = { change, amount ->
                                    change.consume()
                                    drag += amount
                                },
                                onDragEnd = {
                                    if (drag > 72.dp.toPx()) {
                                        previousTab = tab
                                        tab = "Контроль"
                                    }
                                }
                            )
                        }
                )
            }
        }
    }
    if (taskDialog) TaskEditor(editing, { task ->
        val newTasks = if(editing==null) listOf(task,*data.tasks.toTypedArray()) else data.tasks.map { if(it.id==task.id) task else it }
        update(data.copy(tasks=newTasks));taskDialog=false;editing=null
    }, {taskDialog=false;editing=null}, {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        else if (Build.VERSION.SDK_INT >= 31) {
            val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!alarms.canScheduleExactAlarms()) runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    })
    if (rewardDialog) {
        val controlledPackages = context.getSharedPreferences(
            "workshop_app_control", Context.MODE_PRIVATE
        ).getStringSet("selected_packages", emptySet()).orEmpty()

        val availableAccessApps = getLaunchableApps(context).filter {
            it.packageName in controlledPackages
        }

        RewardEditor(
            existing = editingReward,
            availableApps = availableAccessApps,
            onSave = { title, price, limit, use, accessMinutes, accessPackages ->
                val changed = editingReward?.let { old ->
                    val accessLocked = old.accessMinutes != null && old.bought > 0
                    old.copy(
                        title = title,
                        price = price,
                        limit = limit,
                        useEnabled = if (accessLocked || accessMinutes != null) false else use,
                        accessMinutes = if (accessLocked) accessMinutes ?: old.accessMinutes else accessMinutes,
                        accessPackages = if (accessLocked) old.accessPackages else accessPackages
                    )
                } ?: RewardItem(
                    title = title,
                    price = price,
                    limit = limit,
                    useEnabled = if (accessMinutes != null) false else use,
                    accessMinutes = accessMinutes,
                    accessPackages = accessPackages
                )

                val rewards = if (editingReward == null) {
                    listOf(changed, *data.rewards.toTypedArray())
                } else {
                    data.rewards.map { if (it.id == changed.id) changed else it }
                }

                update(data.copy(rewards = rewards))
                rewardDialog = false
                editingReward = null
            },
            onCancel = {
                rewardDialog = false
                editingReward = null
            }
        )
    }
    buyingReward?.let { reward ->
        var purchaseQty by remember(reward.id) { mutableStateOf(1) }
        val affordable = if (reward.price > 0) data.coins / reward.price else 0
        val remainingLimit = reward.limit?.let {
            (it - reward.bought).coerceAtLeast(0)
        } ?: Int.MAX_VALUE
        val maxQty = minOf(affordable, remainingLimit)
        val safeMax = maxQty.coerceAtLeast(1)
        val qty = purchaseQty.coerceIn(1, safeMax)
        val totalCost = reward.price * qty

        WorkshopActionDialog(
            title = "Обменять награду",
            itemName = reward.title,
            confirmText = "Обменять",
            confirmEnabled = maxQty > 0,
            centerContent = true,
            titleFontSize = 11,
            singleLineTitle = true,
            contentTopGap = 6,
            onCancel = { buyingReward = null },
            onConfirm = {
                val currentAffordable =
                    if (reward.price > 0) data.coins / reward.price else 0
                val currentLimit = reward.limit?.let {
                    (it - reward.bought).coerceAtLeast(0)
                } ?: Int.MAX_VALUE
                val actualQty = minOf(qty, currentAffordable, currentLimit)

                if (actualQty > 0) {
                    val now = System.currentTimeMillis()
                    val cost = reward.price * actualQty

                    val accessMinutesForPurchase = reward.accessMinutes
                    val purchasedItems = List(actualQty) {
                        OwnedItem(
                            rewardId = reward.id,
                            title = reward.title,
                            boughtAt = now,
                            useEnabled = accessMinutesForPurchase != null || reward.useEnabled,
                            accessMinutes = accessMinutesForPurchase,
                            accessPackages = reward.accessPackages
                        )
                    }

                    if (accessMinutesForPurchase != null) {
                        purchasedItems.forEach { item ->
                            AppAccessStore.addPendingGrant(
                                context,
                                item.id,
                                reward.id,
                                reward.title,
                                reward.accessPackages,
                                accessMinutesForPurchase
                            )
                        }
                    }

                    update(data.copy(
                        coins = data.coins - cost,
                        rewards = data.rewards.map {
                            if (it.id == reward.id) {
                                it.copy(bought = it.bought + actualQty)
                            } else it
                        },
                        owned = purchasedItems + data.owned,
                        history = listOf(
                            HistoryItem(
                                text = if (actualQty > 1) {
                                    "${reward.title} × $actualQty"
                                } else reward.title,
                                amount = cost,
                                date = now,
                                kind = "spent"
                            ),
                            *data.history.toTypedArray()
                        )
                    ))
                }
                buyingReward = null
            }
        ) {
            Text(
                "Цена за штуку: ${reward.price}",
                color = Color.White,
                fontSize = 11.sp
            )

            if (maxQty > 1) {
                Text(
                    "$qty шт.",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = NeonCyan,
                    fontFamily = PixelFont
                )
                PixelSlider(
                    value = qty.toFloat(),
                    onValueChange = {
                        purchaseQty = it.toInt().coerceIn(1, maxQty)
                    },
                    valueRange = 1f..maxQty.toFloat(),
                    steps = (maxQty - 2).coerceAtLeast(0),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("1 шт.", fontSize = 9.sp, color = Color(0xFFB7D4E5))
                    Text("$maxQty шт.", fontSize = 9.sp, color = Color(0xFFB7D4E5))
                }
            } else {
                Text(
                    if (maxQty == 1) "Количество: 1 шт."
                    else "Недостаточно скинта или товар закончился",
                    color = if (maxQty == 1) NeonCyan else Color(0xFFFF729D),
                    fontSize = 10.sp
                )
            }

            HorizontalDivider(color = Color(0xFF45677D))

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "Общая стоимость: ${totalCost}",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Text(
                    "Останется: ${data.coins - totalCost}",
                    color = Color(0xFF17A5FF),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                if (reward.limit != null) {
                    Text(
                        "Остаток лимита: $remainingLimit шт.",
                        color = Color(0xFFB7D4E5),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }

    removingReward?.let { reward ->
        DeleteConfirmDialog(
            title = "Удалить награду",
            itemName = reward.title,
            message = "Награда будет удалена из магазина. Уже полученные экземпляры в инвентаре не затрагиваются.",
            onDelete = {
                update(data.copy(rewards = data.rewards.filterNot { it.id == reward.id }))
                removingReward = null
            },
            onCancel = { removingReward = null }
        )
    }

    completing?.let { task ->
        val maxCount = if (task.repeat == "Никогда") 1 else max(1, task.timesPerDay)
        val remaining = max(1, maxCount - task.completedCount)
        val qty = completionQty.coerceIn(1, remaining)

        WorkshopActionDialog(
            title = "Подтвердить выполнение",
            itemName = task.title,
            confirmText = "Подтвердить",
            centerContent = true,
            titleFontSize = 25,
            titleFontFamily = HandjetFont,
            itemNameFontSize = 25,
            itemNameFontFamily = HandjetFont,
            headerGap = 16,
            contentOffsetY = -8,
            contentTopGap = 6,
            singleLineTitle = true,
            onCancel = { completing = null },
            onConfirm = {
                val actualQty = completionQty.coerceIn(1, remaining)
                val now = System.currentTimeMillis()
                val changed = task.copy(
                    completedCount = task.completedCount + actualQty,
                    lastCompletedAt = now,
                    cycleStartedAt = task.cycleStartedAt ?: now
                )
                update(
                    data.copy(
                        coins = data.coins + task.coins * actualQty,
                        tasks = data.tasks.map {
                            if (it.id == task.id) changed else it
                        },
                        history = listOf(
                            HistoryItem(
                                text = if (actualQty > 1) {
                                    "${task.title} × $actualQty"
                                } else task.title,
                                amount = task.coins * actualQty,
                                date = now,
                                kind = "earned"
                            ),
                            *data.history.toTypedArray()
                        )
                    )
                )
                completing = null
            }
        ) {
            if (maxCount > 1) {
                Text(
                    "Уже выполнено: ${task.completedCount} из $maxCount",
                    color = Color(0xFFB7D4E5),
                    fontSize = 25.sp,
                    fontFamily = HandjetFont,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "$qty из $remaining",
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Bold,
                    color = NeonCyan,
                    fontFamily = HandjetFont
                )
                if (remaining > 1) {
                    PixelSlider(
                        value = qty.toFloat(),
                        onValueChange = {
                            completionQty = it.toInt().coerceIn(1, remaining)
                        },
                        valueRange = 1f..remaining.toFloat(),
                        steps = (remaining - 2).coerceAtLeast(0),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(26.dp)
                    )
                }
            }

            if (maxCount > 1) {
                HorizontalDivider(color = Color(0xFF45677D))
            }

            Text(
                "Будет начислено: ${skintAmount(task.coins * qty)}",
                color = Color(0xFF17A5FF),
                fontWeight = FontWeight.Bold,
                fontSize = 25.sp,
                fontFamily = HandjetFont,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(y = (-2).dp)
            )
        }
    }
    deleting?.let { task ->
        DeleteConfirmDialog(
            title = "Удалить задачу",
            itemName = task.title,
            message = "Ты точно хочешь удалить эту задачу?",
            onDelete = {
                update(data.copy(tasks = data.tasks.filterNot { it.id == task.id }))
                deleting = null
            },
            onCancel = { deleting = null }
        )
    }
    using?.let { stack ->
        UseConfirmDialog(
            itemName = stack.first().title,
            quantity = useQty,
            maxQuantity = stack.size,
            onQuantityChange = { useQty = it },
            onCancel = { using = null },
            onUse = {
                val quantity = useQty.coerceIn(1, stack.size)
                val chosen = stack.take(quantity)
                val ids = chosen.map { it.id }.toSet()
                val now = System.currentTimeMillis()
                update(
                    data.copy(
                        owned = data.owned.map {
                            if (it.id in ids) it.copy(usedAt = now) else it
                        },
                        history = listOf(
                            HistoryItem(
                                text = chosen.first().title,
                                amount = quantity,
                                date = now,
                                kind = "used"
                            ),
                            *data.history.toTypedArray()
                        )
                    )
                )
                using = null
            }
        )
    }
}


@Composable
private fun DeleteConfirmDialog(
    title: String,
    itemName: String,
    message: String,
    onDelete: () -> Unit,
    onCancel: () -> Unit
) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            val dialogWidth = minOf(
                maxWidth * 0.90f,
                maxHeight * 0.82f * (508f / 456f),
                360.dp
            )

            Box(
                modifier = Modifier
                    .width(dialogWidth)
                    .aspectRatio(508f / 456f)
            ) {
                Image(
                    painter = painterResource(R.drawable.delete_dialog_background),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.FillBounds
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 28.dp, vertical = 34.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        fontFamily = PixelFont,
                        modifier = Modifier.offset(y = 3.dp),
                        maxLines = 1,
                        softWrap = false
                    )

                    Spacer(Modifier.height(12.dp))

                    Text(
                        text = itemName,
                        color = Color(0xFFA6F5FF),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        fontFamily = PixelFont,
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(Modifier.height(8.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 8.dp)
                            .offset(y = (-8).dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = message,
                            color = Color.White,
                            fontSize = if (message.startsWith("Награда будет удалена")) 9.sp else 10.sp,
                            textAlign = if (message.startsWith("Награда будет удалена")) {
                                TextAlign.Justify
                            } else {
                                TextAlign.Center
                            },
                            fontFamily = PixelFont,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp),
                            lineHeight = 12.sp,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        DeleteDialogImageButton(
                            text = "Отмена",
                            imageRes = R.drawable.cancel_button,
                            onClick = onCancel,
                            modifier = Modifier.weight(1f)
                        )
                        DeleteDialogImageButton(
                            text = "Удалить",
                            imageRes = R.drawable.delete_button,
                            onClick = onDelete,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeleteDialogImageButton(
    text: String,
    imageRes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .aspectRatio(378f / 74f)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(imageRes),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds
        )
        Text(
            text = text,
            color = Color.White,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = PixelFont
        )
    }
}

@Composable
private fun UseConfirmDialog(
    itemName: String,
    quantity: Int,
    maxQuantity: Int,
    onQuantityChange: (Int) -> Unit,
    onCancel: () -> Unit,
    onUse: () -> Unit
) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            val dialogWidth = minOf(
                maxWidth * 0.90f,
                maxHeight * 0.82f * (508f / 456f),
                360.dp
            )

            Box(
                modifier = Modifier
                    .width(dialogWidth)
                    .aspectRatio(508f / 456f)
            ) {
                Image(
                    painter = painterResource(R.drawable.use_dialog_background),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.FillBounds
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 28.dp, vertical = 34.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Использовать награду",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        fontFamily = PixelFont,
                        modifier = Modifier.offset(y = 3.dp),
                        maxLines = 1,
                        softWrap = false
                    )

                    Spacer(Modifier.height(12.dp))

                    Text(
                        text = itemName,
                        color = Color(0xFFA6F5FF),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        fontFamily = PixelFont,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(Modifier.height(12.dp))

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Количество экземпляров",
                                color = Color.White,
                                fontSize = 10.sp,
                                textAlign = TextAlign.Center,
                                fontFamily = PixelFont
                            )

                            Spacer(Modifier.height(5.dp))

                            Text(
                                text = "$quantity из $maxQuantity",
                                color = NeonCyan,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = PixelFont
                            )

                            if (maxQuantity > 1) {
                                PixelSlider(
                                    value = quantity.toFloat(),
                                    onValueChange = {
                                        onQuantityChange(
                                            it.toInt().coerceIn(1, maxQuantity)
                                        )
                                    },
                                    valueRange = 1f..maxQuantity.toFloat(),
                                    steps = (maxQuantity - 2).coerceAtLeast(0),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(26.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        UseDialogImageButton(
                            text = "Отмена",
                            imageRes = R.drawable.cancel_button,
                            onClick = onCancel,
                            modifier = Modifier.weight(1f)
                        )
                        UseDialogImageButton(
                            text = "Использовать",
                            imageRes = R.drawable.use_button,
                            onClick = onUse,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UseDialogImageButton(
    text: String,
    imageRes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Box(
        modifier = modifier
            .aspectRatio(378f / 74f)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(imageRes),
            contentDescription = text,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds
        )
        Text(
            text = text,
            color = Color.White,
            fontSize = 7.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = PixelFont,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun WorkshopActionDialog(
    title: String,
    itemName: String,
    confirmText: String,
    confirmEnabled: Boolean = true,
    centerContent: Boolean = false,
    titleFontSize: Int = 14,
    titleFontFamily: FontFamily = PixelFont,
    itemNameFontSize: Int = 11,
    itemNameFontFamily: FontFamily = PixelFont,
    headerGap: Int = 12,
    contentOffsetY: Int = 0,
    contentTopGap: Int = 10,
    singleLineTitle: Boolean = false,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            val dialogWidth = minOf(
                maxWidth * 0.90f,
                maxHeight * 0.82f * (508f / 456f),
                360.dp
            )

            Box(
                modifier = Modifier
                    .width(dialogWidth)
                    .aspectRatio(508f / 456f)
            ) {
                Image(
                    painter = painterResource(R.drawable.use_dialog_background),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.FillBounds
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 28.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = titleFontSize.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        fontFamily = titleFontFamily,
                        modifier = Modifier.offset(y = (7 + contentOffsetY).dp),
                        maxLines = if (singleLineTitle) 1 else Int.MAX_VALUE,
                        softWrap = !singleLineTitle
                    )

                    Spacer(Modifier.height(headerGap.dp))

                    Text(
                        text = itemName,
                        color = Color(0xFFA6F5FF),
                        fontSize = itemNameFontSize.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        fontFamily = itemNameFontFamily,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.offset(y = contentOffsetY.dp)
                    )

                    Spacer(Modifier.height(contentTopGap.dp))

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .offset(y = contentOffsetY.dp),
                        contentAlignment = if (centerContent) Alignment.Center else Alignment.TopCenter
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            content = {
                                CompositionLocalProvider(
                                    LocalTextStyle provides TextStyle(fontFamily = PixelFont, fontSize = 11.sp)
                                ) {
                                    content()
                                }
                            }
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        UseDialogImageButton(
                            text = "Отмена",
                            imageRes = R.drawable.cancel_button,
                            onClick = onCancel,
                            modifier = Modifier.weight(1f)
                        )
                        UseDialogImageButton(
                            text = confirmText,
                            imageRes = R.drawable.use_button,
                            onClick = onConfirm,
                            modifier = Modifier.weight(1f),
                            enabled = confirmEnabled
                        )
                    }
                }
            }
        }
    }
}

private fun Modifier.pixelBackdrop(): Modifier =
    this
        .background(Color(0xFF000105))
        .drawBehind {
            val u = 1.dp.toPx()
            val w = size.width
            val h = size.height

            val darkA = Color(0xFF040D16)
            val darkB = Color(0xFF01040B)

            // Редкие короткие горизонтальные полосы.
            // Центральная область остаётся визуально спокойной.
            val cellW = 47f * u
            val cellH = 31f * u
            val cols = (w / cellW).toInt() + 1
            val rows = (h / cellH).toInt() + 1

            for (row in 0 until rows) {
                for (col in 0 until cols) {
                    val seed =
                        (col * 73 + row * 137 + col * row * 19) and 0x7FFFFFFF

                    if (seed % 5 == 0 || seed % 7 == 0) {
                        val x = col * cellW + ((seed * 3) % 17) * u
                        val y = row * cellH + ((seed * 7) % 21) * u
                        val length = (4 + seed % 10) * u
                        val color = if (seed % 2 == 0) darkA else darkB

                        if (x + length <= w && y <= h) {
                            drawLine(
                                color = color,
                                start = Offset(x, y),
                                end = Offset(x + length, y),
                                strokeWidth = 1f * u
                            )
                        }

                        // Иногда — вторая короткая полоса рядом.
                        if (seed % 3 == 0) {
                            val secondX = x + (5 + seed % 7) * u
                            val secondY = y + (3 + seed % 5) * u
                            val secondLength = (3 + seed % 6) * u

                            if (secondX + secondLength <= w && secondY <= h) {
                                drawLine(
                                    color = darkB,
                                    start = Offset(secondX, secondY),
                                    end = Offset(secondX + secondLength, secondY),
                                    strokeWidth = 1f * u
                                )
                            }
                        }
                    }
                }
            }
        }

private fun Modifier.infoTileSurface(
    fill: Color,
    accent: Color
): Modifier = this
    .background(fill)
    .drawBehind {
        val u = 1.dp.toPx()
        drawLine(
            accent.copy(alpha = 0.75f),
            Offset(0f, 0f),
            Offset(size.width, 0f),
            1.4f * u
        )
        drawLine(
            accent.copy(alpha = 0.22f),
            Offset(0f, size.height - u),
            Offset(size.width, size.height - u),
            u
        )
    }

private fun Modifier.choiceSurface(selected: Boolean): Modifier =
    this
        .background(
            if (selected) Color(0xFF211039) else Color(0xFF080D18)
        )
        .drawBehind {
            val u = 1.dp.toPx()
            val accent = if (selected) Color(0xFF574CE8) else Color(0xFF172638)
            val bright = if (selected) Color(0xFF32E3EB) else Color(0xFF0C1B2A)

            drawLine(accent, Offset(0f, 0f), Offset(size.width, 0f), u)
            drawLine(
                bright.copy(alpha = if (selected) 0.9f else 0.45f),
                Offset(0f, size.height - u),
                Offset(size.width, size.height - u),
                u
            )

            if (selected) {
                drawLine(accent, Offset(0f, 0f), Offset(0f, size.height), u)
                drawLine(
                    accent,
                    Offset(size.width - u, 0f),
                    Offset(size.width - u, size.height),
                    u
                )
            }
        }

private fun Modifier.fragmentButtonSurface(enabled: Boolean = true): Modifier =
    this.drawBehind {
        val u = 1.dp.toPx()
        val w = size.width
        val h = size.height

        val main = if (enabled) Color(0xFFC91DD1) else Color(0xFF49304F)
        val dark = if (enabled) Color(0xFF480C66) else Color(0xFF24182B)

        val unit = (h * 0.38f).coerceAtLeast(5f * u)
        val inset = unit * 0.76f

        // Боковые квадраты: от крупных внешних к меньшим внутренним.
        val factors = listOf(0.72f, 0.52f, 0.32f)
        val alphas = listOf(0.30f, 0.48f, 0.72f)

        for (i in factors.indices) {
            val side = unit * factors[i]
            val x = unit * (0.72f - factors[i])
            val y = (h - side) / 2f
            val shade = dark.copy(alpha = alphas[i])

            drawRect(
                color = shade,
                topLeft = Offset(x, y),
                size = androidx.compose.ui.geometry.Size(side, side)
            )
            drawRect(
                color = shade,
                topLeft = Offset(w - x - side, y),
                size = androidx.compose.ui.geometry.Size(side, side)
            )
        }

        // Центральная прямоугольная поверхность.
        val mainWidth = (w - inset * 2f).coerceAtLeast(0f)
        if (mainWidth > 0f) {
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(
                        main.copy(alpha = 0.94f),
                        main,
                        Color(0xFF9E16B0)
                    )
                ),
                topLeft = Offset(inset, 0f),
                size = androidx.compose.ui.geometry.Size(mainWidth, h)
            )

            // Тонкие горизонтальные дорожки растворяются к центру.
            val track = Color(0xFF480C66)
            val segment = (10f * u).coerceAtMost(mainWidth * 0.16f)

            if (segment > 0f) {
                for (i in 0..2) {
                    val shift = i * 3f * u
                    val alpha = 0.82f - i * 0.24f
                    val x1 = inset + 3f * u + shift
                    val x2 = w - inset - 3f * u - shift
                    val yTop = (2f + i * 1.5f) * u
                    val yBottom = h - yTop

                    if (x1 + segment <= w - inset) {
                        drawLine(
                            color = track.copy(alpha = alpha),
                            start = Offset(x1, yTop),
                            end = Offset(x1 + segment, yTop),
                            strokeWidth = 1f * u
                        )
                    }

                    if (x2 - segment >= inset) {
                        drawLine(
                            color = track.copy(alpha = alpha),
                            start = Offset(x2 - segment, yBottom),
                            end = Offset(x2, yBottom),
                            strokeWidth = 1f * u
                        )
                    }
                }
            }
        }
    }

private fun Modifier.sectionFrame(selected: Boolean): Modifier =
    this
        .background(Color(0xFF000105))
        .drawBehind {
            val u = 1.dp.toPx()
            val w = size.width
            val h = size.height

            // Геометрия: металлическая рамка здесь не нужна.
            // Фиолетовая рамка отделена от розовой поверхности тёмным зазором.
            val frame = 2.5f * u
            val gap = 2.5f * u
            val inset = frame + gap

            if (w > inset * 4f && h > inset * 4f) {
                val purple = Color(0xFF740FD9)
                val violet = Color(0xFF5E1FF2)
                val surface = Color(0xFFF800DA)
                val dark = Color(0xFF000105)

                val strength = if (selected) 1f else 0.78f

                // Внешняя фиолетовая рамка.
                drawRect(
                    brush = Brush.linearGradient(
                        listOf(
                            violet.copy(alpha = strength),
                            purple,
                            violet.copy(alpha = strength)
                        )
                    )
                )

                // Тёмный технологический зазор.
                drawRect(
                    color = dark,
                    topLeft = Offset(frame, frame),
                    size = androidx.compose.ui.geometry.Size(
                        w - 2f * frame,
                        h - 2f * frame
                    )
                )

                // Основная розовая поверхность.
                drawRect(
                    color = surface,
                    topLeft = Offset(inset, inset),
                    size = androidx.compose.ui.geometry.Size(
                        w - 2f * inset,
                        h - 2f * inset
                    )
                )

                // Тонкий внутренний фиолетовый контур.
                drawRect(
                    color = violet.copy(alpha = if (selected) 0.95f else 0.7f),
                    topLeft = Offset(inset, inset),
                    size = androidx.compose.ui.geometry.Size(
                        w - 2f * inset,
                        h - 2f * inset
                    ),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = 0.8f * u
                    )
                )

                // Верхние дорожки: короткие, расположены у края.
                val topY = inset + 3f * u
                val traceAlpha = if (selected) 0.9f else 0.58f

                drawLine(
                    purple.copy(alpha = traceAlpha),
                    Offset(inset + 5f * u, topY),
                    Offset(inset + 19f * u, topY),
                    1.5f * u
                )
                drawLine(
                    violet.copy(alpha = traceAlpha),
                    Offset(inset + 22f * u, topY),
                    Offset(inset + 22f * u, topY + 5f * u),
                    1.2f * u
                )
                drawLine(
                    purple.copy(alpha = traceAlpha * 0.7f),
                    Offset(w - inset - 5f * u, topY),
                    Offset(w - inset - 18f * u, topY),
                    1.4f * u
                )

                // Нижние дорожки.
                val bottomY = h - inset - 3f * u

                drawLine(
                    violet.copy(alpha = traceAlpha),
                    Offset(inset + 6f * u, bottomY),
                    Offset(inset + 17f * u, bottomY),
                    1.4f * u
                )
                drawLine(
                    purple.copy(alpha = traceAlpha * 0.75f),
                    Offset(inset + 20f * u, bottomY),
                    Offset(inset + 20f * u, bottomY - 5f * u),
                    1.1f * u
                )
                drawLine(
                    violet.copy(alpha = traceAlpha),
                    Offset(w - inset - 6f * u, bottomY),
                    Offset(w - inset - 20f * u, bottomY),
                    1.4f * u
                )

                // Небольшие геометрические фрагменты рамки.
                drawRect(
                    violet,
                    Offset(w * 0.17f, 0f),
                    androidx.compose.ui.geometry.Size(13f * u, 1.5f * u)
                )
                drawRect(
                    purple,
                    Offset(w * 0.76f, h - 1.5f * u),
                    androidx.compose.ui.geometry.Size(11f * u, 1.5f * u)
                )
            }
        }

private fun Modifier.metalGlitchPanel(
    fill: Color = Color(0xFF000105)
): Modifier = this
    .background(fill)
    .drawBehind {
        val u = 1.dp.toPx()
        val w = size.width
        val h = size.height
        val t = 8f * u

        if (w > t * 6f && h > t * 6f) {
            val white = Color(0xFFFFFFFF)
            val metalCyan = Color(0xFF32E3EB)
            val paleCyan = Color(0xFFB1FDFD)
            val deepCyan = Color(0xFF0ECFEE)
            val pink = Color(0xFFCF23DB)
            val cyan = Color(0xFF45C5C8)

            val metal = Brush.verticalGradient(
                listOf(
                    white,
                    paleCyan,
                    metalCyan,
                    deepCyan,
                    paleCyan,
                    white
                )
            )

            // Основной цельный металлический контур.
            drawRect(brush = metal)

            // Внутренняя поверхность строго внутри металлической рамки.
            drawRect(
                color = fill,
                topLeft = Offset(t, t),
                size = androidx.compose.ui.geometry.Size(
                    w - 2f * t,
                    h - 2f * t
                )
            )

            // Дополнительные металлические пластины.
            // Смещения намеренные: контур остаётся визуально цельным.
            drawRect(
                white,
                Offset(w * 0.13f, 0f),
                androidx.compose.ui.geometry.Size(w * 0.16f, 2.2f * u)
            )
            drawRect(
                metalCyan,
                Offset(w * 0.69f, 1.2f * u),
                androidx.compose.ui.geometry.Size(w * 0.13f, 2f * u)
            )
            drawRect(
                paleCyan,
                Offset(w - 2.2f * u, h * 0.22f),
                androidx.compose.ui.geometry.Size(2.2f * u, h * 0.14f)
            )
            drawRect(
                deepCyan,
                Offset(0f, h * 0.63f),
                androidx.compose.ui.geometry.Size(2.2f * u, h * 0.13f)
            )
            drawRect(
                white,
                Offset(w * 0.39f, h - 2.2f * u),
                androidx.compose.ui.geometry.Size(w * 0.17f, 2.2f * u)
            )

            // Второй внутренний контур.
            val topGradient = Brush.horizontalGradient(
                listOf(
                    pink,
                    Color(0xFFE34BEA),
                    pink.copy(alpha = 0.92f)
                ),
                startX = t,
                endX = w - t
            )
            val bottomGradient = Brush.horizontalGradient(
                listOf(
                    cyan.copy(alpha = 0.92f),
                    Color(0xFF69E0DF),
                    cyan
                ),
                startX = t,
                endX = w - t
            )

            drawLine(
                brush = topGradient,
                start = Offset(t + 2f * u, t + 1.5f * u),
                end = Offset(w - t - 2f * u, t + 1.5f * u),
                strokeWidth = 2.2f * u
            )
            drawLine(
                brush = bottomGradient,
                start = Offset(t + 2f * u, h - t - 1.5f * u),
                end = Offset(w - t - 2f * u, h - t - 1.5f * u),
                strokeWidth = 2.2f * u
            )

            // Короткие цветные сегменты на боковых гранях.
            drawLine(
                pink.copy(alpha = 0.9f),
                Offset(t + 1.5f * u, t + 5f * u),
                Offset(t + 1.5f * u, h * 0.24f),
                1.8f * u
            )
            drawLine(
                cyan.copy(alpha = 0.9f),
                Offset(w - t - 1.5f * u, h * 0.72f),
                Offset(w - t - 1.5f * u, h - t - 5f * u),
                1.8f * u
            )

            // Электронные дорожки сверху.
            // Они затухают до входа в центральную область.
            val topY = t + 5f * u
            val topTracks = listOf(
                Triple(0.0f, 0.19f, 2.2f),
                Triple(0.0f, 0.13f, 1.7f),
                Triple(1.0f, 0.09f, 1.3f)
            )

            for ((i, track) in topTracks.withIndex()) {
                val startX = t + (7f + i * 4f) * u
                val endX = w * track.second
                val y = topY + i * 3.5f * u
                val alpha = 0.85f - i * 0.19f
                val color = pink.copy(alpha = alpha)

                drawLine(
                    color,
                    Offset(startX, y),
                    Offset(endX, y),
                    track.third * u
                )
                drawLine(
                    color.copy(alpha = alpha * 0.7f),
                    Offset(endX, y),
                    Offset(endX, y + (5f + i * 2f) * u),
                    1.3f * u
                )
                drawLine(
                    color.copy(alpha = alpha * 0.38f),
                    Offset(endX, y + (5f + i * 2f) * u),
                    Offset(endX + 10f * u, y + (5f + i * 2f) * u),
                    1f * u
                )
            }

            // Зеркальные верхние дорожки справа.
            for (i in 0..1) {
                val startX = w - t - (7f + i * 5f) * u
                val endX = w * (0.84f - i * 0.07f)
                val y = topY + i * 4f * u
                val alpha = 0.78f - i * 0.2f

                drawLine(
                    pink.copy(alpha = alpha),
                    Offset(startX, y),
                    Offset(endX, y),
                    (2f - i * 0.5f) * u
                )
                drawLine(
                    pink.copy(alpha = alpha * 0.55f),
                    Offset(endX, y),
                    Offset(endX, y + 7f * u),
                    1.1f * u
                )
            }

            // Электронные дорожки снизу.
            val bottomY = h - t - 5f * u

            for (i in 0..2) {
                val startX = t + (8f + i * 5f) * u
                val endX = w * (0.15f + i * 0.055f)
                val y = bottomY - i * 3.5f * u
                val alpha = 0.82f - i * 0.19f

                drawLine(
                    cyan.copy(alpha = alpha),
                    Offset(startX, y),
                    Offset(endX, y),
                    (2.2f - i * 0.35f) * u
                )
                drawLine(
                    cyan.copy(alpha = alpha * 0.65f),
                    Offset(endX, y),
                    Offset(endX, y - 7f * u),
                    1.2f * u
                )
                drawLine(
                    cyan.copy(alpha = alpha * 0.3f),
                    Offset(endX, y - 7f * u),
                    Offset(endX + 9f * u, y - 7f * u),
                    1f * u
                )
            }

            // Зеркальные нижние дорожки справа.
            for (i in 0..1) {
                val startX = w - t - (8f + i * 5f) * u
                val endX = w * (0.85f - i * 0.07f)
                val y = bottomY - i * 4f * u
                val alpha = 0.78f - i * 0.2f

                drawLine(
                    cyan.copy(alpha = alpha),
                    Offset(startX, y),
                    Offset(endX, y),
                    (2f - i * 0.5f) * u
                )
                drawLine(
                    cyan.copy(alpha = alpha * 0.55f),
                    Offset(endX, y),
                    Offset(endX, y - 7f * u),
                    1.1f * u
                )
            }

            // Тихие матричные артефакты: только короткие горизонтальные штрихи.
            val darkA = Color(0xFF040D16)
            val darkB = Color(0xFF01040B)
            val cell = 23f * u
            val rows = (h / cell).toInt().coerceAtMost(90)

            for (row in 1 until rows) {
                val seed = (row * 73 + row * row * 19) and 0x7FFFFFFF

                if (seed % 3 == 0 || seed % 7 == 0) {
                    val y = t + (row * cell) % (h - 2f * t)
                    val x = t + (seed % 31) * u
                    val length = (4 + seed % 13) * u

                    if (x + length < w - t) {
                        drawLine(
                            if (seed % 2 == 0) darkA else darkB,
                            Offset(x, y),
                            Offset(x + length, y),
                            1f * u
                        )
                    }
                }
            }
        }
    }

@Composable
private fun ScreenHeader(title:String,subtitle:String,fg:Color,action:(@Composable ()->Unit)?=null) {
    Row(Modifier.fillMaxWidth().padding(bottom=15.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title,fontSize=31.sp,fontWeight=FontWeight.Bold,color=NeonCyan,fontFamily=HandjetFont)
            Text(subtitle,fontSize=16.sp,color=Color(0xFFB3C5D8),fontFamily=HandjetFont)
            Box(Modifier.fillMaxWidth().padding(top=6.dp).height(2.dp).background(Brush.horizontalGradient(listOf(NeonCyan,NeonViolet,Color.Transparent))))
        }
        if(action!=null) action()
    }
}
@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .width(154.dp)
            .height(30.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(R.drawable.add_button_background),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = HandjetFont,
                color = Color.White
            )
        }
    }
}

@Composable
private fun EmptyState(
    title: String,
    subtitle: String,
    fg: Color,
    card: Color
) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(vertical = 30.dp)
    ) {
        val frameMinHeight = maxWidth * (1379f / 2794f)

        Box(
            Modifier.fillMaxWidth().heightIn(min = frameMinHeight),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(id = R.drawable.empty_state_frame),
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.FillBounds
            )

            Column(
                Modifier.fillMaxWidth().padding(
                    horizontal = 34.dp,
                    vertical = 18.dp
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    title,
                    modifier = Modifier.fillMaxWidth(),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = fg,
                    fontFamily = HandjetFont,
                    textAlign = TextAlign.Center
                )
                Text(
                    subtitle,
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFF9AB4C8),
                    fontSize = 15.sp,
                    fontFamily = HandjetFont,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
@Composable
private fun ItemCard(card:Color,content:@Composable RowScope.()->Unit) {
    Box(Modifier.fillMaxWidth().padding(bottom=9.dp)) {
        Image(
            painter = painterResource(R.drawable.item_panel_background),
            contentDescription = null,
            modifier = Modifier.matchParentSize(),
            contentScale = ContentScale.FillBounds
        )
        Row(
            Modifier.fillMaxWidth().padding(13.dp),
            verticalAlignment=Alignment.CenterVertically,
            content=content
        )
    }
}

@Composable
private fun PixelActionButton(text:String,enabled:Boolean=true,onClick:()->Unit) {
    Box(
        Modifier
            .clickable(enabled=enabled,onClick=onClick)
            .widthIn(min=120.dp)
            .height(30.dp),
        contentAlignment=Alignment.Center
    ) {
        Image(
            painter = painterResource(R.drawable.exchange_use_button),
            contentDescription = null,
            modifier = Modifier.matchParentSize(),
            contentScale = ContentScale.FillBounds,
            alpha = if(enabled) 1f else 0.45f
        )
        Text(
            text,
            fontSize=14.sp,
            fontWeight=FontWeight.Bold,
            color=Color.White,
            fontFamily=HandjetFont
        )
    }
}

@Composable
private fun MarqueeTitle(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Bold,
    fontSize: androidx.compose.ui.unit.TextUnit? = null
) {
    val scroll = rememberScrollState()
    val density = androidx.compose.ui.platform.LocalDensity.current

    LaunchedEffect(text, scroll.maxValue) {
        if (scroll.maxValue <= 0) {
            scroll.scrollTo(0)
            return@LaunchedEffect
        }

        val distanceDp = with(density) { scroll.maxValue.toDp().value }
        val duration = ((distanceDp / 34f) * 1000f)
            .toInt()
            .coerceIn(1800, 7000)

        scroll.scrollTo(0)

        while (true) {
            delay(1200)

            scroll.animateScrollTo(
                scroll.maxValue,
                animationSpec = tween(
                    durationMillis = duration,
                    easing = LinearEasing
                )
            )

            delay(1500)

            scroll.animateScrollTo(
                0,
                animationSpec = tween(
                    durationMillis = duration,
                    easing = LinearEasing
                )
            )

            delay(1000)
        }
    }

    Box(modifier.clipToBounds()) {
        Text(
            text = text,
            modifier = Modifier.horizontalScroll(scroll),
            color = color,
            fontWeight = fontWeight,
            fontSize = fontSize ?: LocalTextStyle.current.fontSize,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip
        )
    }
}

@Composable
private fun TaskScreen(
    data: AppData,
    nowMillis: Long,
    fg: Color,
    muted: Color,
    card: Color,
    onAdd: () -> Unit,
    onComplete: (TaskItem) -> Unit,
    onDelete: (TaskItem) -> Unit,
    onEdit: (TaskItem) -> Unit
) {
    val pending = data.tasks.filterNot { it.done }
    val done = data.tasks.filter { it.done }

    val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val todayKey = dateFormat.format(Date(nowMillis))

    val calendar = java.util.Calendar.getInstance().apply { time = Date(nowMillis) }
    calendar.add(java.util.Calendar.DAY_OF_YEAR, 1)
    val tomorrowKey = dateFormat.format(calendar.time)

    calendar.add(java.util.Calendar.DAY_OF_YEAR, -2)
    val yesterdayKey = dateFormat.format(calendar.time)

    val anytime = pending.filter { it.whenLabel == "В любое время" }

    val overdue = pending.filter {
        it.whenLabel != "В любое время" &&
        it.date == yesterdayKey
    }

    val datedTasks = pending.filter {
        it.whenLabel != "В любое время" &&
        !it.date.isNullOrBlank() &&
        it.date!! >= todayKey
    }

    val today = datedTasks.filter { it.date == todayKey }
    val tomorrow = datedTasks.filter { it.date == tomorrowKey }

    val dated = datedTasks
        .filter { it.date!! > tomorrowKey }
        .groupBy { it.date!! }
        .toSortedMap()

    val groups = buildList<Pair<String, List<TaskItem>>> {
        if (today.isNotEmpty()) add("Сегодня" to today)
        if (tomorrow.isNotEmpty()) add("Завтра" to tomorrow)

        dated.forEach { (date, tasks) ->
            val label = runCatching {
                SimpleDateFormat("d MMMM", Locale("ru"))
                    .format(dateFormat.parse(date)!!)
            }.getOrDefault(date)
            add(label to tasks)
        }

        if (overdue.isNotEmpty()) add("Просроченные" to overdue)
        if (anytime.isNotEmpty()) add("В любое время" to anytime)
    }

    ScreenHeader("Задачи", "Что нужно сделать?", fg) {
        PrimaryButton("Добавить", onAdd)
    }

    LazyColumn {
        if (groups.isEmpty()) {
            item {
                EmptyState(
                    "Пока нет задач",
                    "Добавь первое дело и назначь ему награду.",
                    fg,
                    card
                )
            }
        }

        groups.forEachIndexed { index, (label, tasks) ->
            item(key = "task-group-$index-$label") {
                Text(
                    label,
                    fontWeight = FontWeight.Bold,
                    color = muted,
                    modifier = Modifier.padding(
                        top = if (index == 0) 4.dp else 15.dp,
                        bottom = 8.dp
                    )
                )
            }

            items(tasks, key = { it.id }) { t ->
                ItemCard(card) {
                    IconButton(onClick = { onComplete(t) }) {
                        Icon(
                            Icons.Default.RadioButtonUnchecked,
                            null,
                            tint = Color(0xFFB96BE6)
                        )
                    }

                    Column(
                        Modifier.weight(1f).clickable { onEdit(t) }
                    ) {
                        MarqueeTitle(
                            t.title,
                            color = if (fg == Color(0xFFF3EFFF)) Purple else Color(0xFF24143C),
                            modifier = Modifier.fillMaxWidth()
                        )
                        MarqueeTitle(
                            taskMeta(t),
                            color = muted,
                            modifier = Modifier.fillMaxWidth(),
                            fontWeight = FontWeight.Normal,
                            fontSize = 10.sp
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("+${t.coins}", color = Color(0xFF17A5FF), fontWeight = FontWeight.ExtraBold)
                        Spacer(Modifier.width(4.dp))
                        Image(painter = painterResource(R.drawable.skint), contentDescription = "Скинт", modifier = Modifier.size(16.dp), contentScale = ContentScale.Fit)
                    }

                    IconButton(onClick = { onDelete(t) }) {
                        Icon(
                            Icons.Default.DeleteOutline,
                            null,
                            tint = muted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        if (done.isNotEmpty()) {
            item {
                Text(
                    "Выполнено",
                    fontWeight = FontWeight.Bold,
                    color = muted,
                    modifier = Modifier.padding(top = 15.dp, bottom = 8.dp)
                )
            }
        }

        items(done, key = { it.id }) { t ->
            ItemCard(card.copy(alpha = .65f)) {
                Icon(Icons.Default.CheckCircle, null, tint = Color(0xFFD94CF4))
                Spacer(Modifier.width(12.dp))

                Column(
                    Modifier.weight(1f).clickable { onEdit(t) }
                ) {
                    MarqueeTitle(
                        t.title,
                        color = if (fg == Color(0xFFF3EFFF)) Purple else Color(0xFF24143C),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        if (t.repeat == "Никогда") "Выполнено"
                        else "Цикл завершён · ${t.completedCount}/${t.timesPerDay}",
                        fontSize = 10.sp,
                        color = muted
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("+${t.coins}", color = Color(0xFF17A5FF), fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(4.dp))
                    Image(painter = painterResource(R.drawable.skint), contentDescription = "Скинт", modifier = Modifier.size(16.dp), contentScale = ContentScale.Fit)
                }

                IconButton(onClick = { onDelete(t) }) {
                    Icon(Icons.Default.DeleteOutline, null, tint = muted)
                }
            }
        }
    }
}
private fun taskMeta(t:TaskItem):String {
    val whenText = if (t.whenLabel == "Выбрать дату" && t.date != null) runCatching { SimpleDateFormat("d MMMM", Locale("ru")).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(t.date)!!) }.getOrDefault(t.date) else t.whenLabel
    return buildList { add(whenText);if(t.repeat!="Никогда") { add(t.repeat);if(t.repeat=="Каждые несколько дней")add("${t.intervalDays} дн.");add("${t.completedCount}/${t.timesPerDay} раз") };if(t.reminder)add(t.reminderTime) }.joinToString(" · ")
}

@Composable private fun ShopScreen(data:AppData,fg:Color,muted:Color,card:Color,onAdd:()->Unit,onBuy:(RewardItem)->Unit,onRemove:(RewardItem)->Unit,onEdit:(RewardItem)->Unit) {
    ScreenHeader("Магазин","Свежие томаты только у меня",fg){PrimaryButton("Добавить",onAdd)}
    if(data.rewards.isEmpty()) EmptyState("Магазин пока пуст","Добавь награду, которую захочется получить.",fg,card)
    LazyColumn { items(data.rewards,key={it.id}) { r -> ItemCard(card) { Box(Modifier.size(38.dp).background(Color(0xFF291044),RoundedCornerShape(12.dp)),Alignment.Center){Icon(Icons.Default.CardGiftcard,null,tint=Color(0xFFA6F5FF))};Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f).clickable{onEdit(r)}) { MarqueeTitle(r.title,color=if(fg==Color(0xFFF3EFFF)) Purple else Color(0xFF24143C),modifier=Modifier.fillMaxWidth());Text(if(r.limit==null) "Без ограничений" else "Куплено ${r.bought} из ${r.limit}",fontSize=10.sp,color=muted) };Column(horizontalAlignment=Alignment.End) { Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${r.price}", color = Color(0xFF17A5FF), fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(4.dp))
                Image(painter = painterResource(R.drawable.skint), contentDescription = "Скинт", modifier = Modifier.size(16.dp), contentScale = ContentScale.Fit)
            };PixelActionButton(if(r.limit!=null&&r.bought>=r.limit) "Куплено" else "Обменять",enabled=data.coins>=r.price&&(r.limit==null||r.bought<r.limit),onClick={onBuy(r)}) };IconButton(onClick={onRemove(r)}){Icon(Icons.Default.DeleteOutline,null,tint=muted,modifier=Modifier.size(18.dp))} } } }
}

@Composable
private fun InventoryScreen(
    data: AppData,
    fg: Color,
    muted: Color,
    card: Color,
    refreshToken: Long,
    onUse: (List<OwnedItem>) -> Unit,
    onActivateAccess: (OwnedItem) -> Unit
) {
    val context = LocalContext.current
    ScreenHeader("Инвентарь", "Купленные награды, готовые к использованию", fg)

    val regularPending = data.owned
        .filter { it.useEnabled && it.accessMinutes == null && it.usedAt == null }
        .groupBy { it.title }
    val regularUsed = data.owned
        .filter { it.useEnabled && it.accessMinutes == null && it.usedAt != null }
        .groupBy { it.title }

    val accessPending = data.owned.filter {
        it.accessMinutes != null && it.usedAt == null
    }
    val accessUsed = data.owned.filter {
        it.accessMinutes != null && it.usedAt != null
    }

    val accessGrants = remember(data.owned, refreshToken) {
        AppAccessStore.getGrants(context)
            .filter { it.ownedId.isNotBlank() }
            .associateBy { it.ownedId }
    }

    val regularPendingCount = regularPending.values.sumOf { it.size }
    val regularUsedCount = regularUsed.values.sumOf { it.size }

    if (
        regularPending.isEmpty() &&
        regularUsed.isEmpty() &&
        accessPending.isEmpty() &&
        accessUsed.isEmpty()
    ) {
        EmptyState(
            "Инвентарь пока пуст",
            "Купленные награды появятся здесь после покупки.",
            fg,
            card
        )
    }

    LazyColumn {
        if (accessPending.isNotEmpty()) {
            item {
                Text(
                    "Доступ к приложениям · ${accessPending.size}",
                    fontWeight = FontWeight.Bold,
                    color = muted,
                    modifier = Modifier.padding(bottom = 9.dp, top = 4.dp)
                )
            }

            items(accessPending, key = { "access-${it.id}" }) { owned ->
                val grant = accessGrants[owned.id]
                val active = grant?.let { it.isActivated && it.remainingMillis > 0L } == true
                val queued = isAccessGrantQueued(grant, accessGrants.values)

                ItemCard(card) {
                    Icon(Icons.Default.Inventory2, null, tint = Color(0xFFA6F5FF))
                    Spacer(Modifier.width(12.dp))

                    Column(Modifier.weight(1f)) {
                        MarqueeTitle(
                            owned.title,
                            color = if (fg == Color.White) Purple else fg,
                            modifier = Modifier.fillMaxWidth()
                        )

                        when {
                            grant == null -> {
                                Text("Подготавливаем награду...", color = muted, fontSize = 10.sp)
                            }
                            active && queued -> {
                                Text("Активирована · в очереди", color = muted, fontSize = 10.sp)
                            }
                            active -> {
                                Text("Активирована", color = Color(0xFF70F6FF), fontSize = 10.sp)
                            }
                            grant?.isActivated == true -> {
                                Text("Время истрачено", color = muted, fontSize = 10.sp)
                            }
                            else -> {
                                Text(
                                    "Ожидает активации · ${owned.accessMinutes} мин.",
                                    color = muted,
                                    fontSize = 10.sp
                                )
                            }
                        }

                    }
                    if (active && grant != null) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .widthIn(min = 120.dp)
                                .height(30.dp),
                            contentAlignment = Alignment.CenterEnd
                        ) {
                            Text(
                                formatAccessTime(grant.remainingMillis),
                                modifier = Modifier.padding(end = 13.dp),
                                color = NeonCyan,
                                fontFamily = HandjetFont,
                                fontWeight = FontWeight.Bold,
                                fontSize = 19.sp
                            )
                        }
                    } else if (grant != null && !grant.isActivated && grant.remainingMillis > 0L) {
                        PixelActionButton(
                            "Использовать",
                            onClick = { onActivateAccess(owned) }
                        )
                    }
                }
            }
        }

        if (regularPending.isNotEmpty()) {
            item {
                Text(
                    "Ожидают использования · $regularPendingCount",
                    fontWeight = FontWeight.Bold,
                    color = muted,
                    modifier = Modifier.padding(vertical = 9.dp)
                )
            }

            items(regularPending.entries.toList(), key = { it.key }) { (title, items) ->
                ItemCard(card) {
                    Icon(Icons.Default.Inventory2, null, tint = Color(0xFFA6F5FF))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        MarqueeTitle(
                            title,
                            color = if (fg == Color.White) Purple else fg,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("В наличии: ${items.size}", color = muted, fontSize = 11.sp)
                    }
                    PixelActionButton("Использовать", onClick = { onUse(items) })
                }
            }
        }

        if (regularUsed.isNotEmpty() || accessUsed.isNotEmpty()) {
            item {
                Text(
                    "Уже использованы · ${regularUsedCount + accessUsed.size}",
                    fontWeight = FontWeight.Bold,
                    color = muted,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }

            items(regularUsed.entries.toList(), key = { "used-${it.key}" }) { (title, items) ->
                ItemCard(card.copy(alpha = .65f)) {
                    Icon(Icons.Default.CheckCircle, null, tint = Purple)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        MarqueeTitle(title, color = muted, modifier = Modifier.fillMaxWidth())
                        Text("Использовано: ${items.size}", color = muted, fontSize = 11.sp)
                    }
                }
            }

            items(accessUsed, key = { "access-used-${it.id}" }) { owned ->
                ItemCard(card.copy(alpha = .65f)) {
                    Icon(Icons.Default.CheckCircle, null, tint = Purple)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        MarqueeTitle(owned.title, color = muted, modifier = Modifier.fillMaxWidth())
                        Text("Время доступа истрачено", color = muted, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable private fun HistoryScreen(data:AppData,fg:Color,muted:Color,card:Color,search:String,onSearch:(String)->Unit,kind:String,onKind:(String)->Unit,period:String,onPeriod:(String)->Unit) {
    ScreenHeader("История","Все изменения баланса и награды",fg)
    OutlinedTextField(value=search,onValueChange=onSearch,modifier=Modifier.fillMaxWidth(),placeholder={Text("Поиск операций")},leadingIcon={Icon(Icons.Default.Search,null)},singleLine=true,shape=RoundedCornerShape(0.dp),colors=pixelFieldColors())
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        HistoryFilterDropdown(
            selected = kind,
            options = listOf("Все операции", "Начисления", "Покупки", "Использование"),
            onSelect = onKind,
            modifier = Modifier.weight(1f)
        )
        HistoryFilterDropdown(
            selected = period,
            options = listOf("За всё время", "За 7 дней", "За 30 дней", "За этот месяц"),
            onSelect = onPeriod,
            modifier = Modifier.weight(1f)
        )
    }
    val now=System.currentTimeMillis();val filtered=data.history.filter { h -> h.text.contains(search,true) && (kind=="Все операции" || (kind=="Начисления"&&h.kind=="earned") || (kind=="Покупки"&&h.kind=="spent") || (kind=="Использование"&&h.kind=="used")) && when(period){"За 7 дней"->now-h.date<7*86400000L;"За 30 дней"->now-h.date<30*86400000L;"За этот месяц"->Calendar.getInstance().run { timeInMillis=now;get(Calendar.MONTH)==Calendar.getInstance().apply{timeInMillis=h.date}.get(Calendar.MONTH)&&get(Calendar.YEAR)==Calendar.getInstance().apply{timeInMillis=h.date}.get(Calendar.YEAR) };else->true} }.sortedByDescending{it.date}
    Row(Modifier.fillMaxWidth().padding(vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)) { SummaryTile("${data.tasks.count{it.done}}","Задач выполнено",card,fg,Modifier.weight(1f));SummaryTile("${data.history.filter{it.kind=="earned"}.sumOf{it.amount}}","Скинта заработано",card,fg,Modifier.weight(1f));SummaryTile("${data.history.count{it.kind=="spent"}}","Наград куплено",card,fg,Modifier.weight(1f)) }
    if(filtered.isEmpty()) EmptyState("Ничего не найдено","Измени поиск или параметры фильтра.",fg,card)
    else LazyColumn { filtered.groupBy{dayLabel(it.date)}.forEach { (day,entries) -> item { Text(day,fontWeight=FontWeight.Bold,color=if(fg==Color(0xFFF3EFFF)) Color(0xFFB9F5FF) else fg,modifier=Modifier.padding(vertical=8.dp)) };items(entries,key={it.id}) { h -> ItemCard(card) { Icon(when(h.kind){"spent"->Icons.Default.ArrowDownward;"used"->Icons.Default.Inventory2;else->Icons.Default.ArrowUpward},null,tint=if(h.kind=="spent")Color(0xFFFF8FBE) else Purple);Column(Modifier.weight(1f).padding(start = 4.dp)){MarqueeTitle(if (h.kind == "used") "${h.text} × ${h.amount}" else h.text,color=fg,modifier=Modifier.fillMaxWidth(),fontWeight=FontWeight.SemiBold);Text(SimpleDateFormat("HH:mm",Locale("ru")).format(Date(h.date)),color=muted,fontSize=10.sp)};if (h.kind == "used") {
                Text("Использовано", color = muted, fontWeight = FontWeight.Bold, modifier = Modifier.offset(x = (-8).dp))
            } else {
                Row(
                    modifier = Modifier.padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (h.kind == "spent") "−${h.amount}" else "+${h.amount}",
                        color = if (h.kind == "spent") Color(0xFFFF8FBE) else Color(0xFF17A5FF),
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(4.dp))
                    Image(
                        painter = painterResource(R.drawable.skint),
                        contentDescription = "Скинт",
                        modifier = Modifier.size(15.dp),
                        contentScale = ContentScale.Fit
                    )
                }
            } } } } }
}
@Composable
private fun HistoryFilterDropdown(
    selected: String,
    options: List<String>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .choiceSurface(selected != options.first())
                .clickable { expanded = true }
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                selected,
                modifier = Modifier.weight(1f),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (selected != options.first()) NeonCyan else Color(0xFFB1C4D8),
                fontFamily = HandjetFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = "Выбрать фильтр",
                tint = NeonCyan
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(Color(0xFF071321))
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            option,
                            color = if (option == selected) NeonCyan else Color(0xFFB1C4D8),
                            fontFamily = HandjetFont,
                            fontWeight = if (option == selected) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}

@Composable
private fun SummaryTile(value:String,label:String,card:Color,fg:Color,modifier:Modifier,valueColor:Color=NeonCyan,currencyIcon:Boolean=false) {
    Box(modifier.height(76.dp).infoTileSurface(Color(0xFF050A13), Color(0xFF32E3EB)),contentAlignment=Alignment.Center) {
        Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
            if (currencyIcon) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(value,fontSize=25.sp,fontWeight=FontWeight.Bold,color=valueColor,fontFamily=HandjetFont)
                    Spacer(Modifier.width(4.dp))
                    Image(painter=painterResource(R.drawable.skint),contentDescription="Скинт",modifier=Modifier.size(20.dp),contentScale=ContentScale.Fit)
                }
            } else {
                Text(value,fontSize=25.sp,fontWeight=FontWeight.Bold,color=valueColor,fontFamily=HandjetFont)
            }
            Text(label,fontSize=13.sp,color=fg,fontFamily=HandjetFont)
        }
    }
}
private fun dayLabel(ms:Long)=SimpleDateFormat("d MMMM, EEE",Locale("ru")).format(Date(ms)).replaceFirstChar{it.uppercase()}

private fun skintAmount(amount: Int): String =
    "$amount ${if (amount == 1) "скинт" else "скинта"}"

@Composable
private fun pixelFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color(0xFFE4F2FF),
    unfocusedTextColor = Color(0xFFE4F2FF),
    focusedContainerColor = Color(0xFF071321),
    unfocusedContainerColor = Color(0xFF071321),
    focusedBorderColor = NeonCyan,
    unfocusedBorderColor = PanelBorder,
    focusedLabelColor = NeonCyan,
    unfocusedLabelColor = Color(0xFF9AB4C8),
    focusedPlaceholderColor = Color(0xFF8299B2),
    unfocusedPlaceholderColor = Color(0xFF8299B2),
    cursorColor = NeonViolet
)

@Composable
private fun taskTitleFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color(0xFFE4F2FF),
    unfocusedTextColor = Color(0xFFE4F2FF),
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    focusedBorderColor = Color.Transparent,
    unfocusedBorderColor = Color.Transparent,
    focusedPlaceholderColor = Color(0xFF9AB4C8),
    unfocusedPlaceholderColor = Color(0xFF9AB4C8),
    cursorColor = NeonCyan
)

@Composable
private fun PixelChoice(
    selected: Boolean,
    text: String,
    onClick: () -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    Box(
        modifier
            .fillMaxWidth()
            .height(if (compact) 38.dp else 42.dp)
            .choiceSurface(selected)
            .clickable(onClick = onClick)
            .padding(
                horizontal = if (compact) 3.dp else 8.dp,
                vertical = if (compact) 3.dp else 8.dp
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            fontSize = if (compact) 7.sp else 9.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) NeonCyan else Color(0xFFB1C4D8),
            fontFamily = PixelFont,
            lineHeight = if (compact) 9.sp else 11.sp,
            textAlign = TextAlign.Center,
            maxLines = if (compact) 2 else 1
        )
    }
}

@Composable
private fun EditorImageButton(
    text: String,
    imageRes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val imageAlpha = if (enabled) 1f else 0.4f

    Box(
        modifier = modifier
            .aspectRatio(378f / 74f)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(imageRes),
            contentDescription = text,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds,
            alpha = imageAlpha
        )
        Text(
            text = text,
            color = Color.White.copy(alpha = imageAlpha),
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = PixelFont,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun EditorWindowFrame(
    title: String,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    saveEnabled: Boolean,
    saveText: String,
    frameRes: Int = R.drawable.task_editor_frame,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().imePadding(),
            contentAlignment = Alignment.Center
        ) {
            val screenHeight = LocalConfiguration.current.screenHeightDp.dp
            val frameWidth = minOf(
                maxWidth * 0.94f,
                screenHeight * 0.84f * (1060f / 1464f),
                430.dp
            )
            val frameHeight = frameWidth * (1464f / 1060f)
            val oldFrameHeight = frameWidth * (1800f / 1060f)
            val minBodyHeight =
                (frameHeight * 0.795f - 32.dp).coerceAtLeast(80.dp)

            Box(
                modifier = Modifier
                    .width(frameWidth)
                    .height(frameHeight)
            ) {
                Image(
                    painter = painterResource(frameRes),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.FillBounds
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = frameWidth * 0.095f,
                            end = frameWidth * 0.095f,
                            top = frameHeight * 0.085f,
                            bottom = frameHeight * 0.035f
                        ),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        title,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = PixelFont,
                        color = NeonCyan
                    )

                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(NeonCyan, NeonViolet, Color.Transparent)
                                )
                            )
                    )

                    CompositionLocalProvider(
                        LocalTextStyle provides TextStyle(fontFamily = PixelFont, fontSize = 8.sp, lineHeight = 13.sp)
                    ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = minBodyHeight),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            content = content
                        )
                    }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(oldFrameHeight * 0.115f),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        EditorImageButton(
                            text = saveText,
                            imageRes = R.drawable.btn_add_save,
                            onClick = onSave,
                            modifier = Modifier.weight(1f),
                            enabled = saveEnabled
                        )
                        EditorImageButton(
                            text = "Отмена",
                            imageRes = R.drawable.btn_cancel,
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable

private fun TaskEditorWindowFrame(
    title: String,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    saveEnabled: Boolean,
    saveText: String,
    titleField: @Composable () -> Unit,
    rewardContent: @Composable ColumnScope.() -> Unit,
    whenContent: @Composable ColumnScope.() -> Unit,
    repeatContent: @Composable ColumnScope.() -> Unit,
    reminderContent: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().imePadding(),
            contentAlignment = Alignment.Center
        ) {
            // Не пересчитываем ширину рамки по maxHeight, меняющемуся из-за IME.
            val screenHeight = LocalConfiguration.current.screenHeightDp.dp
            val frameWidth = minOf(
                maxWidth * 0.94f,
                screenHeight * 0.84f * (1060f / 1464f),
                430.dp
            )
            val frameHeight = frameWidth * (1464f / 1060f)

            Box(
                modifier = Modifier
                    .width(frameWidth)
                    .aspectRatio(1060f / 1464f)
            ) {
                Image(
                    painter = painterResource(R.drawable.task_editor_frame),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.FillBounds
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = frameWidth * 0.095f,
                            end = frameWidth * 0.095f,
                            top = frameHeight * 0.085f,
                            bottom = frameHeight * 0.035f
                        ),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        title,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = PixelFont,
                        color = NeonCyan
                    )

                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(NeonCyan, NeonViolet, Color.Transparent)
                                )
                            )
                    )

                    CompositionLocalProvider(
                        LocalTextStyle provides TextStyle(fontFamily = PixelFont, fontSize = 8.sp, lineHeight = 13.sp)
                    ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                content = { titleField() }
                            )

                            Spacer(Modifier.height(16.dp))

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    content = rewardContent
                                )

                                Column(
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    content = whenContent
                                )

                                Column(
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    content = repeatContent
                                )

                                Column(
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    content = reminderContent
                                )
                            }
                        }
                    }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        EditorImageButton(
                            text = saveText,
                            imageRes = R.drawable.btn_add_save,
                            onClick = onSave,
                            modifier = Modifier.weight(1f),
                            enabled = saveEnabled
                        )
                        EditorImageButton(
                            text = "Отмена",
                            imageRes = R.drawable.btn_cancel,
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}


@Composable
private fun PixelDatePickerDialog(
    initialDate: String?,
    onDismiss: () -> Unit,
    onDateSelected: (String) -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val todayKey = remember { dateFormat.format(Date()) }

    var selectedDate by remember(initialDate) {
        mutableStateOf(initialDate ?: todayKey)
    }

    var visibleMonth by remember(initialDate) {
        mutableStateOf(
            Calendar.getInstance().apply {
                val parsed = initialDate?.let {
                    runCatching { dateFormat.parse(it) }.getOrNull()
                }
                if (parsed != null) time = parsed
                set(Calendar.DAY_OF_MONTH, 1)
            }
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            val panelWidth = minOf(maxWidth * 0.92f, 360.dp)

            Column(
                modifier = Modifier
                    .width(panelWidth)
                    .background(Color(0xFF071321), RoundedCornerShape(8.dp))
                    .border(1.5.dp, NeonCyan, RoundedCornerShape(8.dp))
                    .padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "ВЫБОР ДАТЫ",
                    color = NeonCyan,
                    fontSize = 11.sp,
                    fontFamily = PixelFont,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .background(Color(0xFF10263B), RoundedCornerShape(4.dp))
                            .border(1.dp, PanelBorder, RoundedCornerShape(4.dp))
                            .clickable {
                                visibleMonth = (visibleMonth.clone() as Calendar).apply {
                                    add(Calendar.MONTH, -1)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("‹", color = NeonCyan, fontSize = 26.sp)
                    }

                    val monthTitle = SimpleDateFormat(
                        "LLLL yyyy", Locale("ru")
                    ).format(visibleMonth.time).replaceFirstChar { it.uppercase() }

                    Text(
                        monthTitle,
                        color = Color(0xFFE4F2FF),
                        fontSize = 11.sp,
                        fontFamily = PixelFont,
                        textAlign = TextAlign.Center
                    )

                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .background(Color(0xFF10263B), RoundedCornerShape(4.dp))
                            .border(1.dp, PanelBorder, RoundedCornerShape(4.dp))
                            .clickable {
                                visibleMonth = (visibleMonth.clone() as Calendar).apply {
                                    add(Calendar.MONTH, 1)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("›", color = NeonCyan, fontSize = 26.sp)
                    }
                }

                Spacer(Modifier.height(14.dp))

                Row(Modifier.fillMaxWidth()) {
                    listOf("ПН", "ВТ", "СР", "ЧТ", "ПТ", "СБ", "ВС").forEach {
                        Box(
                            modifier = Modifier.weight(1f).height(30.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                it,
                                color = NeonViolet,
                                fontSize = 8.sp,
                                fontFamily = PixelFont
                            )
                        }
                    }
                }

                val firstDay = visibleMonth.clone() as Calendar
                firstDay.set(Calendar.DAY_OF_MONTH, 1)
                val offset = (firstDay.get(Calendar.DAY_OF_WEEK) + 5) % 7
                val daysInMonth = firstDay.getActualMaximum(Calendar.DAY_OF_MONTH)

                repeat(6) { week ->
                    Row(Modifier.fillMaxWidth()) {
                        repeat(7) { weekday ->
                            val day = week * 7 + weekday - offset + 1

                            if (day in 1..daysInMonth) {
                                val dayCalendar = visibleMonth.clone() as Calendar
                                dayCalendar.set(Calendar.DAY_OF_MONTH, day)
                                val dayKey = dateFormat.format(dayCalendar.time)
                                val isSelected = selectedDate == dayKey
                                val isToday = todayKey == dayKey

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(39.dp)
                                        .padding(2.dp)
                                        .background(
                                            if (isSelected) Color(0xFF17445A)
                                            else Color(0xFF0B1C2D),
                                            RoundedCornerShape(4.dp)
                                        )
                                        .border(
                                            if (isSelected || isToday) 1.dp else 0.5.dp,
                                            when {
                                                isSelected -> NeonCyan
                                                isToday -> NeonViolet
                                                else -> Color(0xFF20364A)
                                            },
                                            RoundedCornerShape(4.dp)
                                        )
                                        .clickable { selectedDate = dayKey },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        day.toString(),
                                        color = if (isSelected) NeonCyan
                                            else Color(0xFFE4F2FF),
                                        fontSize = 10.sp,
                                        fontFamily = PixelFont,
                                        fontWeight = if (isSelected) FontWeight.Bold
                                            else FontWeight.Normal
                                    )
                                }
                            } else {
                                Spacer(
                                    Modifier.weight(1f).height(39.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                Text(
                    "Выбрано: $selectedDate",
                    color = Color(0xFFB1C4D8),
                    fontSize = 9.sp,
                    fontFamily = PixelFont
                )

                Spacer(Modifier.height(14.dp))

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .background(Color(0xFF172A40), RoundedCornerShape(4.dp))
                            .border(1.dp, PanelBorder, RoundedCornerShape(4.dp))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "ОТМЕНА",
                            color = Color(0xFFB1C4D8),
                            fontSize = 8.sp,
                            fontFamily = PixelFont
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .background(Color(0xFF123B4B), RoundedCornerShape(4.dp))
                            .border(1.dp, NeonCyan, RoundedCornerShape(4.dp))
                            .clickable {
                                onDateSelected(selectedDate)
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "ВЫБРАТЬ",
                            color = NeonCyan,
                            fontSize = 8.sp,
                            fontFamily = PixelFont
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskEditor(
    existing: TaskItem?,
    onSave: (TaskItem) -> Unit,
    onCancel: () -> Unit,
    onReminder: () -> Unit
) {
    val context = LocalContext.current

    var title by remember(existing?.id) {
        mutableStateOf(existing?.title ?: "")
    }
    var worth by remember(existing?.id) {
        mutableStateOf(
            if (existing == null || existing.coins in listOf(5, 10, 25))
                existing?.coins?.toString() ?: "10"
            else "Своя"
        )
    }
    var custom by remember(existing?.id) {
        mutableStateOf(existing?.coins?.toString() ?: "10")
    }
    var whenLabel by remember(existing?.id) {
        mutableStateOf(existing?.whenLabel ?: "В любое время")
    }
    var date by remember(existing?.id) { mutableStateOf(existing?.date) }
    var showCalendar by remember(existing?.id) { mutableStateOf(false) }
    var repeat by remember(existing?.id) {
        mutableStateOf(existing?.repeat ?: "Никогда")
    }
    var interval by remember(existing?.id) {
        mutableStateOf((existing?.intervalDays ?: 2).toString())
    }
    var times by remember(existing?.id) {
        mutableStateOf((existing?.timesPerDay ?: 1).toString())
    }
    var reminder by remember(existing?.id) {
        mutableStateOf(existing?.reminder ?: false)
    }
    var reminderTime by remember(existing?.id) {
        mutableStateOf(existing?.reminderTime ?: "09:00")
    }

    TaskEditorWindowFrame(
        title = if (existing == null) "НОВАЯ ЗАДАЧА" else "РЕДАКТИРОВАНИЕ ЗАДАЧИ",
        onDismiss = onCancel,
        saveEnabled = title.isNotBlank() &&
            (whenLabel != "Выбрать дату" || date != null),
        saveText = "Сохранить",
        onSave = {
            val coins = if (worth == "Своя")
                custom.toIntOrNull()?.coerceAtLeast(1) ?: 1
            else worth.toIntOrNull() ?: 10

            val normalizedDate = when (whenLabel) {
                "Сегодня" -> SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                "Завтра" -> SimpleDateFormat("yyyy-MM-dd", Locale.US)
                    .format(Date(System.currentTimeMillis() + 86400000))
                else -> date
            }

            onSave(
                TaskItem(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    title = title.trim(),
                    coins = coins,
                    whenLabel = whenLabel,
                    date = normalizedDate,
                    repeat = repeat,
                    intervalDays = interval.toIntOrNull()?.coerceAtLeast(1) ?: 2,
                    timesPerDay = if (repeat == "Никогда") 1
                        else times.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                    completedCount = existing?.completedCount ?: 0,
                    reminder = reminder,
                    reminderTime = reminderTime,
                    cycleStartedAt = existing?.cycleStartedAt,
                    lastCompletedAt = existing?.lastCompletedAt
                )
            )
        },
        titleField = {
        Text("Что нужно сделать?", fontWeight = FontWeight.SemiBold)
        BasicTextField(
            value = title,
            onValueChange = { title = it },
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .border(1.dp, PanelBorder, RoundedCornerShape(0.dp))
                .padding(horizontal = 10.dp),
            singleLine = true,
            textStyle = TextStyle(
                color = Color(0xFFE4F2FF),
                fontSize = 9.sp,
                fontFamily = PixelFont
            ),
            cursorBrush = SolidColor(NeonCyan),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (title.isEmpty()) {
                        Text(
                            "Например, прочитать главу",
                            color = Color(0xFF9AB4C8),
                            fontSize = 8.sp,
                            fontFamily = PixelFont
                        )
                    }
                    innerTextField()
                }
            }
        )
        },
        rewardContent = {
        Text(
            "Награда",
            fontWeight = FontWeight.SemiBold,
            color = NeonCyan
        )
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("5", "10", "25", "Своя").forEach {
                PixelChoice(
                    selected = worth == it,
                    text = if (it == "Своя") "Своя" else "$it\nскинта",
                    onClick = { worth = it },
                    compact = true,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (worth == "Своя") {
            OutlinedTextField(
                custom,
                { custom = it.filter(Char::isDigit) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                textStyle = TextStyle(
                    color = Color(0xFFE4F2FF),
                    fontSize = 8.sp,
                    fontFamily = PixelFont
                ),
                label = { Text("Количество скинта", fontSize = 8.sp, fontFamily = PixelFont) },
                singleLine = true,
                colors = pixelFieldColors(),
                shape = RoundedCornerShape(0.dp)
            )
        }

        },
        whenContent = {
        Text(
            "Когда",
            fontWeight = FontWeight.SemiBold,
            color = NeonCyan
        )
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("В любое время", "Сегодня", "Завтра", "Выбрать дату").forEach { label ->
                PixelChoice(
                    selected = whenLabel == label,
                    text = when (label) {
                        "В любое время" -> "Любое"
                        "Выбрать дату" -> "Дата"
                        else -> label
                    },
                    compact = true,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        whenLabel = label
                        if (label == "Выбрать дату") {
                            showCalendar = true
                        }
                    }
                )
            }
        }

        if (date != null && whenLabel == "Выбрать дату") {
            Spacer(Modifier.height(6.dp))
            Text("Дата: $date", color = Purple)
            Spacer(Modifier.height(6.dp))
        }
        },
        repeatContent = {
            Text(
                "Повтор",
                fontWeight = FontWeight.SemiBold,
                color = NeonCyan
            )

            Spacer(Modifier.height(4.dp))

            val repeatOptions = listOf(
                "Никогда",
                "Каждый день",
                "По будням",
                "Каждую неделю",
                "Каждые несколько дней"
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    repeatOptions.take(3).forEach { option ->
                        PixelChoice(
                            selected = repeat == option,
                            text = option,
                            onClick = { repeat = option },
                            compact = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    repeatOptions.drop(3).forEach { option ->
                        PixelChoice(
                            selected = repeat == option,
                            text = option,
                            onClick = { repeat = option },
                            compact = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        val showInterval = repeat == "Каждые несколько дней"
        val showTimes = repeat != "Никогда"

        if (showInterval && showTimes) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    interval,
                    { interval = it.filter(Char::isDigit) },
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    textStyle = TextStyle(
                        color = Color(0xFFE4F2FF),
                        fontSize = 8.sp,
                        fontFamily = PixelFont
                    ),
                    label = { Text("Интервал, дней", fontSize = 8.sp, fontFamily = PixelFont, maxLines = 1, softWrap = false) },
                    singleLine = true,
                    colors = pixelFieldColors(),
                    shape = RoundedCornerShape(0.dp)
                )

                OutlinedTextField(
                    times,
                    { times = it.filter(Char::isDigit) },
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    textStyle = TextStyle(
                        color = Color(0xFFE4F2FF),
                        fontSize = 8.sp,
                        fontFamily = PixelFont
                    ),
                    label = { Text("Раз за цикл", fontSize = 8.sp, fontFamily = PixelFont) },
                    singleLine = true,
                    colors = pixelFieldColors(),
                    shape = RoundedCornerShape(0.dp)
                )
            }
        } else if (showInterval) {
            OutlinedTextField(
                interval,
                { interval = it.filter(Char::isDigit) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                textStyle = TextStyle(
                    color = Color(0xFFE4F2FF),
                    fontSize = 8.sp,
                    fontFamily = PixelFont
                ),
                label = { Text("Каждые N дней", fontSize = 8.sp, fontFamily = PixelFont) },
                singleLine = true,
                colors = pixelFieldColors(),
                shape = RoundedCornerShape(0.dp)
            )
        } else if (showTimes) {
            OutlinedTextField(
                times,
                { times = it.filter(Char::isDigit) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                textStyle = TextStyle(
                    color = Color(0xFFE4F2FF),
                    fontSize = 8.sp,
                    fontFamily = PixelFont
                ),
                label = { Text("Сколько раз за цикл", fontSize = 8.sp, fontFamily = PixelFont) },
                singleLine = true,
                colors = pixelFieldColors(),
                shape = RoundedCornerShape(0.dp)
            )
        }

        },
        reminderContent = {
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Напоминание",
                modifier = Modifier.weight(1f),
                fontWeight = FontWeight.SemiBold,
                color = NeonCyan
            )
            Switch(
                reminder,
                {
                    reminder = it
                    if (it) onReminder()
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color(0xFF03111C),
                    checkedTrackColor = NeonCyan,
                    checkedBorderColor = NeonCyan,
                    uncheckedThumbColor = Color(0xFF8299B2),
                    uncheckedTrackColor = Color(0xFF172A40),
                    uncheckedBorderColor = PanelBorder
                )
            )
        }

        if (reminder) {
            OutlinedTextField(
                reminderTime,
                { reminderTime = it },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                textStyle = TextStyle(
                    fontFamily = PixelFont,
                    fontSize = 11.sp,
                    lineHeight = 14.sp
                ),
                label = {
                    Text(
                        "Время (ЧЧ:ММ)",
                        fontFamily = PixelFont,
                        fontSize = 9.sp
                    )
                },
                singleLine = true,
                colors = pixelFieldColors(),
                shape = RoundedCornerShape(0.dp)
            )
        }
        }
    )

    if (showCalendar) {
        PixelDatePickerDialog(
            initialDate = date,
            onDismiss = { showCalendar = false },
            onDateSelected = { date = it }
        )
    }
}

@Composable
private fun RewardEditor(
    existing: RewardItem?,
    availableApps: List<ControlAppEntry>,
    onSave: (String, Int, Int?, Boolean, Int?, Set<String>) -> Unit,
    onCancel: () -> Unit
) {
    var title by remember(existing?.id) {
        mutableStateOf(existing?.title ?: "")
    }
    var price by remember(existing?.id) {
        mutableStateOf((existing?.price ?: 30).toString())
    }
    var limited by remember(existing?.id) {
        mutableStateOf(existing?.limit != null)
    }
    var limit by remember(existing?.id) {
        mutableStateOf((existing?.limit ?: 1).toString())
    }
    var use by remember(existing?.id) {
        mutableStateOf(existing?.useEnabled ?: true)
    }
    var accessEnabled by remember(existing?.id) {
        mutableStateOf(existing?.accessMinutes != null)
    }
    var accessMinutes by remember(existing?.id) {
        mutableStateOf((existing?.accessMinutes ?: 30).toString())
    }
    var selectedPackages by remember(existing?.id) {
        mutableStateOf(existing?.accessPackages ?: emptySet())
    }
    val accessPackagesLocked = existing?.let {
        it.accessMinutes != null && it.bought > 0
    } ?: false

    val validMinutes = accessMinutes.toIntOrNull()?.takeIf { it > 0 }
    val canSave = title.isNotBlank() &&
        (!accessEnabled || (validMinutes != null && selectedPackages.isNotEmpty()))

    EditorWindowFrame(
        title = if (existing == null) "НОВАЯ НАГРАДА" else "РЕДАКТИРОВАНИЕ НАГРАДЫ",
        onDismiss = onCancel,
        saveEnabled = canSave,
        saveText = if (existing == null) "Добавить" else "Сохранить",
        onSave = {
            onSave(
                title.trim(),
                price.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                if (limited) limit.toIntOrNull()?.coerceAtLeast(1) ?: 1 else null,
                use,
                if (accessEnabled) validMinutes else null,
                if (accessEnabled) selectedPackages else emptySet()
            )
        }
    ) {
        Spacer(Modifier.height(6.dp))
        Text(
            "Что тебе хочется получить?",
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFFE4F2FF)
        )
        OutlinedTextField(
            title,
            { title = it },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            textStyle = TextStyle(
                color = Color(0xFFE4F2FF),
                fontSize = 8.sp,
                fontFamily = PixelFont
            ),
            placeholder = {
                Text(
                    "Например, одна глава манги",
                    fontSize = 8.sp,
                    fontFamily = PixelFont
                )
            },
            singleLine = true,
            colors = pixelFieldColors(),
            shape = RoundedCornerShape(0.dp)
        )

        Spacer(Modifier.height(6.dp))
        Text(
            "Цена в скинтах",
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFFE4F2FF)
        )
        OutlinedTextField(
            price,
            { price = it.filter(Char::isDigit) },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            singleLine = true,
            colors = pixelFieldColors(),
            shape = RoundedCornerShape(0.dp)
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Лимит покупок",
                    modifier = Modifier.weight(1f),
                    color = Color(0xFFE4F2FF)
                )
                Switch(
                    limited,
                    { limited = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF03111C),
                        checkedTrackColor = NeonCyan,
                        checkedBorderColor = NeonCyan,
                        uncheckedThumbColor = Color(0xFF8299B2),
                        uncheckedTrackColor = Color(0xFF172A40),
                        uncheckedBorderColor = PanelBorder
                    )
                )
            }

            if (limited) {
                OutlinedTextField(
                    limit,
                    { limit = it.filter(Char::isDigit) },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    label = {
                        Text(
                            "Количество покупок",
                            style = TextStyle(
                                fontFamily = PixelFont,
                                fontSize = 8.sp,
                                color = Color(0xFFE4F2FF)
                            )
                        )
                    },
                    singleLine = true,
                    colors = pixelFieldColors(),
                    shape = RoundedCornerShape(0.dp)
                )
            }
        }

        Spacer(Modifier.height(0.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Время доступа",
                modifier = Modifier.weight(1f),
                color = Color(0xFFE4F2FF)
            )
            Switch(
                accessEnabled,
                {
                    if (!accessPackagesLocked) {
                        accessEnabled = it
                        if (it) use = false
                    }
                },
                enabled = !accessPackagesLocked,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color(0xFF03111C),
                    checkedTrackColor = NeonCyan,
                    checkedBorderColor = NeonCyan,
                    uncheckedThumbColor = Color(0xFF8299B2),
                    uncheckedTrackColor = Color(0xFF172A40),
                    uncheckedBorderColor = PanelBorder
                )
            )
        }

        if (accessEnabled) {
            Text(
                "Минут за одну покупку",
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFE4F2FF)
            )
            OutlinedTextField(
                accessMinutes,
                { accessMinutes = it.filter(Char::isDigit) },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                singleLine = true,
                colors = pixelFieldColors(),
                shape = RoundedCornerShape(0.dp)
            )

            Spacer(Modifier.height(8.dp))
            Text(
                if (accessPackagesLocked) {
                    "Набор приложений закреплён: награда уже покупалась."
                } else {
                    "Выбранные приложения делят время этой награды. Другие награды могут использовать те же приложения со своими отдельными таймерами."
                },
                fontSize = 8.sp,
                color = Color(0xFFB1C4D8)
            )

            if (availableApps.isEmpty()) {
                Text(
                    "Нет доступных приложений. Сначала добавь приложения в разделе «Контроль приложений».",
                    fontSize = 8.sp,
                    color = Color(0xFFFFB56B)
                )
            }

            availableApps.forEach { app ->
                val checked = app.packageName in selectedPackages
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !accessPackagesLocked) {
                            selectedPackages = if (checked) {
                                selectedPackages - app.packageName
                            } else {
                                selectedPackages + app.packageName
                            }
                        }
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { value ->
                            if (!accessPackagesLocked) {
                                selectedPackages = if (value) {
                                    selectedPackages + app.packageName
                                } else {
                                    selectedPackages - app.packageName
                                }
                            }
                        },
                        enabled = !accessPackagesLocked,
                        colors = CheckboxDefaults.colors(
                            checkedColor = NeonCyan,
                            uncheckedColor = Color(0xFF8299B2),
                            checkmarkColor = Color(0xFF03111C)
                        )
                    )
                    Text(
                        app.label,
                        modifier = Modifier.weight(1f),
                        color = Color(0xFFE4F2FF),
                        fontSize = 8.sp
                    )
                }
            }

            Text(
                "Одно приложение можно включать в несколько наград. У каждой покупки будет собственный запас времени.",
                fontSize = 8.sp,
                color = Color(0xFFB1C4D8)
            )
        } else {
            Text(
                "Инвентарь",
                modifier = Modifier.padding(top = 8.dp),
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFE4F2FF)
            )
            Text(
                "После покупки награда появится в инвентаре, где можно отметить её использование.",
                fontSize = 8.sp,
                color = Color(0xFFB1C4D8)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Переместить в инвентарь",
                    modifier = Modifier.weight(1f),
                    color = Color(0xFFE4F2FF)
                )
                Switch(
                    use,
                    { use = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF03111C),
                        checkedTrackColor = NeonCyan,
                        checkedBorderColor = NeonCyan,
                        uncheckedThumbColor = Color(0xFF8299B2),
                        uncheckedTrackColor = Color(0xFF172A40),
                        uncheckedBorderColor = PanelBorder
                    )
                )
            }
        }
    }
}
