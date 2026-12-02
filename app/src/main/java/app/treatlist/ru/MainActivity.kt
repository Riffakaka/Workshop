package app.treatlist.ru

import android.Manifest
import android.app.AlarmManager
import android.app.DatePickerDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
private data class RewardItem(val id: String = UUID.randomUUID().toString(), val title: String, val price: Int, val limit: Int? = null, val bought: Int = 0, val useEnabled: Boolean = true)
private data class OwnedItem(val id: String = UUID.randomUUID().toString(), val rewardId: String, val title: String, val boughtAt: Long, val usedAt: Long? = null, val useEnabled: Boolean = true)
private data class HistoryItem(val id: String = UUID.randomUUID().toString(), val text: String, val amount: Int, val date: Long, val kind: String)
private data class AppData(val coins: Int = 0, val tasks: List<TaskItem> = emptyList(), val rewards: List<RewardItem> = emptyList(), val owned: List<OwnedItem> = emptyList(), val history: List<HistoryItem> = emptyList())

private fun saveData(context: Context, d: AppData) {
    val root = JSONObject().put("coins", d.coins)
    root.put("tasks", JSONArray().apply { d.tasks.forEach { t -> put(JSONObject().apply {
        put("id",t.id); put("title",t.title); put("coins",t.coins); put("when",t.whenLabel); put("date",t.date ?: JSONObject.NULL)
        put("repeat",t.repeat); put("interval",t.intervalDays); put("times",t.timesPerDay); put("count",t.completedCount)
        put("reminder",t.reminder); put("reminderTime",t.reminderTime); put("cycle",t.cycleStartedAt ?: JSONObject.NULL); put("last",t.lastCompletedAt ?: JSONObject.NULL)
    }) } })
    root.put("rewards", JSONArray().apply { d.rewards.forEach { r -> put(JSONObject().put("id",r.id).put("title",r.title).put("price",r.price).put("limit",r.limit ?: JSONObject.NULL).put("bought",r.bought).put("use",r.useEnabled)) } })
    root.put("owned", JSONArray().apply { d.owned.forEach { o -> put(JSONObject().put("id",o.id).put("rewardId",o.rewardId).put("title",o.title).put("bought",o.boughtAt).put("used",o.usedAt ?: JSONObject.NULL).put("use",o.useEnabled)) } })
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
    ) } }, (0 until rewards.length()).map { i -> rewards.getJSONObject(i).let { o -> RewardItem(o.optString("id"),o.optString("title"),o.optInt("price"),if(o.isNull("limit")) null else o.optInt("limit"),o.optInt("bought"),o.optBoolean("use",true)) } },
        (0 until owned.length()).map { i -> owned.getJSONObject(i).let { o -> OwnedItem(o.optString("id"),o.optString("rewardId"),o.optString("title"),o.optLong("bought"),nullableLong(o,"used"),o.optBoolean("use",true)) } },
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
private fun WorkshopApp() {
    val context = LocalContext.current
    var data by remember { mutableStateOf(loadData(context)) }
    var dark by remember { mutableStateOf(context.getSharedPreferences(PREFS,0).getBoolean("dark",true)) }
    var tab by remember { mutableStateOf("Задачи") }
    var taskDialog by remember { mutableStateOf(false) }
    var rewardDialog by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<TaskItem?>(null) }
    var completing by remember { mutableStateOf<TaskItem?>(null) }
    var completionQty by remember { mutableIntStateOf(1) }
    var deleting by remember { mutableStateOf<TaskItem?>(null) }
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
    val isDark = dark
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
    val bg = if (isDark) DarkBg else LightBg
    val card = if (isDark) DarkCard else LightCard
    val fg = if (isDark) Color(0xFFF3EFFF) else Color(0xFF24143C)
    val muted = if (isDark) Color(0xFFA99CC8) else Color(0xFF74658D)
    MaterialTheme(colorScheme = if (isDark) darkColorScheme(primary=NeonCyan,secondary=NeonViolet,background=bg,surface=card,onSurface=fg,onBackground=fg) else lightColorScheme(primary=Color(0xFF9225C9),background=bg,surface=card,onSurface=fg,onBackground=fg), typography = WorkshopTypography) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(if(isDark) Color(0xFF102A43) else Color(0xFFF2E3FF),bg,bg)))) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal=17.dp)) {
                Row(Modifier.fillMaxWidth().padding(top=16.dp,bottom=16.dp),verticalAlignment=Alignment.CenterVertically) {
                    Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.size(38.dp).background(Brush.linearGradient(listOf(Color(0xFF7022A5),Color(0xFF24105B))),RoundedCornerShape(12.dp)),Alignment.Center) { Icon(Icons.Default.AutoAwesome,null,tint=Color(0xFFA6FAFF)) }
                        Spacer(Modifier.width(10.dp)); Text("Мастерская",fontFamily=PixelFont,fontSize=23.sp,fontWeight=FontWeight.ExtraBold,color=fg)
                    }
                    IconButton(onClick={dark=!dark;context.getSharedPreferences(PREFS,0).edit().putBoolean("dark",dark).apply()}) { Icon(if(dark) Icons.Default.LightMode else Icons.Default.DarkMode,null,tint=Color(0xFF8CF3FF)) }
                    Surface(color=card,shape=RoundedCornerShape(24.dp),border=androidx.compose.foundation.BorderStroke(1.dp,Color(0xFF57418E))) { Row(Modifier.padding(horizontal=12.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) { Icon(Icons.Default.MonetizationOn,null,tint=Purple,modifier=Modifier.size(17.dp)); Spacer(Modifier.width(5.dp)); Text("${data.coins}",fontWeight=FontWeight.Bold,color=Purple) } }
                }
                if (notice.isNotBlank()) Text(notice,color=if(isDark) Color(0xFFE8C5FF) else Color(0xFF57236F),fontSize=12.sp,modifier=Modifier.fillMaxWidth().padding(bottom=10.dp))
                Column(Modifier.fillMaxWidth().padding(bottom=18.dp), verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    listOf("Задачи" to Icons.Default.Checklist,"Магазин" to Icons.Default.CardGiftcard,"Инвентарь" to Icons.Default.Backpack,"История" to Icons.Default.History).chunked(2).forEach { rowItems ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            rowItems.forEach { (label,icon) ->
                                val selected = tab == label
                                Surface(
                                    modifier=Modifier.weight(1f).height(70.dp).clickable { tab=label },
                                    shape=RoundedCornerShape(4.dp),
                                    color=if(selected) Color(0xFF12334D) else card,
                                    border=androidx.compose.foundation.BorderStroke(1.dp,if(selected) NeonCyan else PanelBorder)
                                ) {
                                    Column(horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.Center) {
                                        Icon(icon,null,tint=if(selected) NeonCyan else muted,modifier=Modifier.size(24.dp))
                                        Spacer(Modifier.height(4.dp))
                                        Text(label,fontSize=14.sp,fontWeight=FontWeight.Bold,color=if(selected) NeonCyan else muted,maxLines=1,fontFamily=HandjetFont)
                                    }
                                }
                            }
                        }
                    }
                }
                when(tab) {
                    "Задачи" -> TaskScreen(data,fg,muted,card,{ editing=null;taskDialog=true },{ completing=it;completionQty=1 },{ deleting=it },{ editing=it;taskDialog=true })
                    "Магазин" -> ShopScreen(data,fg,muted,card,{rewardDialog=true},{ r -> if(data.coins>=r.price && (r.limit==null || r.bought<r.limit)) { val now=System.currentTimeMillis(); update(data.copy(coins=data.coins-r.price,rewards=data.rewards.map{if(it.id==r.id)it.copy(bought=it.bought+1) else it},owned=listOf(OwnedItem(rewardId=r.id,title=r.title,boughtAt=now,useEnabled=r.useEnabled),*data.owned.toTypedArray()),history=listOf(HistoryItem(text=r.title,amount=r.price,date=now,kind="spent"),*data.history.toTypedArray()))) } },{ r -> update(data.copy(rewards=data.rewards.filterNot{it.id==r.id})) })
                    "Инвентарь" -> InventoryScreen(data,fg,muted,card,{ stack -> using=stack;useQty=1 })
                    else -> HistoryScreen(data,fg,muted,card,search,{search=it},kind,{kind=it},period,{period=it})
                }
                Spacer(Modifier.height(18.dp))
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
    if (rewardDialog) RewardEditor({ title,price,limit,use -> update(data.copy(rewards=listOf(RewardItem(title=title,price=price,limit=limit,useEnabled=use),*data.rewards.toTypedArray())));rewardDialog=false },{rewardDialog=false})
    completing?.let { task ->
        val maxCount = if(task.repeat=="Никогда") 1 else max(1,task.timesPerDay)
        val remaining = max(1,maxCount-task.completedCount)
        AlertDialog(onDismissRequest={completing=null},title={Text("Подтвердить выполнение?")},text={Column { Text(task.title); if(maxCount>1) { Text("Уже выполнено: ${task.completedCount} из $maxCount",modifier=Modifier.padding(top=12.dp)); Text("$completionQty из $remaining сейчас",fontSize=22.sp,fontWeight=FontWeight.Bold,color=Purple); if(remaining>1) Slider(value=completionQty.toFloat(),onValueChange={completionQty=it.toInt().coerceIn(1,remaining)},valueRange=1f..remaining.toFloat(),steps=(remaining-2).coerceAtLeast(0)) }; Text("Будет начислено: ${task.coins*completionQty} монет",color=Purple,fontWeight=FontWeight.Bold) } },confirmButton={TextButton(onClick={ val qty=completionQty.coerceIn(1,remaining);val now=System.currentTimeMillis();val changed=task.copy(completedCount=task.completedCount+qty,lastCompletedAt=now,cycleStartedAt=task.cycleStartedAt?:now);update(data.copy(coins=data.coins+task.coins*qty,tasks=data.tasks.map{if(it.id==task.id)changed else it},history=listOf(HistoryItem(text=if(qty>1) "${task.title} × $qty" else task.title,amount=task.coins*qty,date=now,kind="earned"),*data.history.toTypedArray())));completing=null }){Text("Подтвердить")}},dismissButton={TextButton(onClick={completing=null}){Text("Отмена")}})
    }
    deleting?.let { task -> AlertDialog(onDismissRequest={deleting=null},title={Text("Удалить задачу?")},text={Text("Ты точно хочешь удалить эту задачу?")},confirmButton={TextButton(onClick={update(data.copy(tasks=data.tasks.filterNot{it.id==task.id}));deleting=null}){Text("Да, удалить")}},dismissButton={TextButton(onClick={deleting=null}){Text("Нет")}}) }
    using?.let { stack -> AlertDialog(onDismissRequest={using=null},title={Text("Использовать награду")},text={Column { Text(stack.first().title); Text("$useQty из ${stack.size}",fontSize=22.sp,fontWeight=FontWeight.Bold,color=Purple); if(stack.size>1) Slider(value=useQty.toFloat(),onValueChange={useQty=it.toInt().coerceIn(1,stack.size)},valueRange=1f..stack.size.toFloat(),steps=(stack.size-2).coerceAtLeast(0)) }},confirmButton={TextButton(onClick={val chosen=stack.take(useQty);val ids=chosen.map{it.id}.toSet();val now=System.currentTimeMillis();update(data.copy(owned=data.owned.map{if(it.id in ids)it.copy(usedAt=now) else it},history=listOf(HistoryItem(text=chosen.first().title,amount=useQty,date=now,kind="used"),*data.history.toTypedArray())));using=null}){Text("Использовать $useQty")}},dismissButton={TextButton(onClick={using=null}){Text("Отмена")}}) }
}

@Composable private fun ScreenHeader(title:String,subtitle:String,fg:Color,action:(@Composable ()->Unit)?=null) { Row(Modifier.fillMaxWidth().padding(bottom=15.dp),verticalAlignment=Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(title,fontSize=29.sp,fontWeight=FontWeight.Bold,color=if(fg==Color(0xFFF3EFFF)) NeonCyan else fg,fontFamily=HandjetFont);Text(subtitle,fontSize=16.sp,color=Color(0xFF9AB4C8),fontFamily=HandjetFont) }; if(action!=null) action() } }
@Composable private fun PrimaryButton(text:String,onClick:()->Unit,modifier:Modifier=Modifier) { Button(onClick=onClick,modifier=modifier,colors=ButtonDefaults.buttonColors(containerColor=NeonViolet,contentColor=Color.White),shape=RoundedCornerShape(4.dp),contentPadding=PaddingValues(horizontal=16.dp,vertical=13.dp)) { Icon(Icons.Default.Add,null,modifier=Modifier.size(19.dp));Spacer(Modifier.width(5.dp));Text(text,fontSize=17.sp,fontWeight=FontWeight.Bold,fontFamily=HandjetFont) } }
@Composable private fun EmptyState(icon:String,title:String,subtitle:String,fg:Color,card:Color) { Column(Modifier.fillMaxWidth().padding(vertical=30.dp).border(1.dp,PanelBorder,RoundedCornerShape(4.dp)).background(card.copy(alpha=.8f),RoundedCornerShape(4.dp)).padding(24.dp),horizontalAlignment=Alignment.CenterHorizontally) { Text(icon,fontSize=36.sp);Spacer(Modifier.height(8.dp));Text(title,fontSize=20.sp,fontWeight=FontWeight.Bold,color=fg,fontFamily=HandjetFont);Text(subtitle,color=Color(0xFF9AB4C8),fontSize=15.sp,fontFamily=HandjetFont) } }
@Composable private fun ItemCard(card:Color,content:@Composable RowScope.()->Unit) { Surface(color=card,shape=RoundedCornerShape(4.dp),border=androidx.compose.foundation.BorderStroke(1.dp,PanelBorder),modifier=Modifier.fillMaxWidth().padding(bottom=8.dp)) { Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically,content=content) } }

@Composable private fun TaskScreen(data:AppData,fg:Color,muted:Color,card:Color,onAdd:()->Unit,onComplete:(TaskItem)->Unit,onDelete:(TaskItem)->Unit,onEdit:(TaskItem)->Unit) {
    val pending=data.tasks.filterNot{it.done};val done=data.tasks.filter{it.done}
    ScreenHeader("Задачи","Что нужно сделать?",fg){PrimaryButton("Добавить",onAdd)}
    LazyColumn { if(pending.isEmpty()) item { EmptyState("☁️","Пока нет задач","Добавь первое дело и назначь ему награду.",fg,card) }
        items(pending,key={it.id}) { t -> ItemCard(card) { IconButton(onClick={onComplete(t)}) { Icon(Icons.Default.RadioButtonUnchecked,null,tint=Color(0xFFB96BE6)) };Column(Modifier.weight(1f).clickable{onEdit(t)}) { Text(t.title,color=if(fg==Color(0xFFF3EFFF)) Purple else Color(0xFF24143C),fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis);Text(taskMeta(t),fontSize=10.sp,color=muted) };Text("+${t.coins}",color=if(fg==Color(0xFFF3EFFF)) Purple else Color(0xFF9225C9),fontWeight=FontWeight.ExtraBold);IconButton(onClick={onDelete(t)}){Icon(Icons.Default.DeleteOutline,null,tint=muted,modifier=Modifier.size(18.dp))} } }
        if(done.isNotEmpty()) item { Text("Выполнено",fontWeight=FontWeight.Bold,color=muted,modifier=Modifier.padding(top=15.dp,bottom=8.dp)) }
        items(done,key={it.id}) { t -> ItemCard(card.copy(alpha=.65f)) { Icon(Icons.Default.CheckCircle,null,tint=Color(0xFFD94CF4));Spacer(Modifier.width(12.dp));Column(Modifier.weight(1f).clickable{onEdit(t)}) { Text(t.title,color=muted,fontWeight=FontWeight.Bold);Text(if(t.repeat=="Никогда") "Выполнено" else "Цикл завершён · ${t.completedCount}/${t.timesPerDay}",fontSize=10.sp,color=muted) };Text("+${t.coins}",color=Purple,fontWeight=FontWeight.Bold);IconButton(onClick={onDelete(t)}){Icon(Icons.Default.DeleteOutline,null,tint=muted)} } }
    }
}
private fun taskMeta(t:TaskItem):String {
    val whenText = if (t.whenLabel == "Выбрать дату" && t.date != null) runCatching { SimpleDateFormat("d MMMM", Locale("ru")).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(t.date)!!) }.getOrDefault(t.date) else t.whenLabel
    return buildList { add(whenText);if(t.repeat!="Никогда") { add(t.repeat);if(t.repeat=="Каждые несколько дней")add("${t.intervalDays} дн.");add("${t.completedCount}/${t.timesPerDay} раз") };if(t.reminder)add(t.reminderTime) }.joinToString(" · ")
}

@Composable private fun ShopScreen(data:AppData,fg:Color,muted:Color,card:Color,onAdd:()->Unit,onBuy:(RewardItem)->Unit,onRemove:(RewardItem)->Unit) {
    ScreenHeader("Магазин","Свежие томаты только у меня",fg){PrimaryButton("Добавить",onAdd)}
    if(data.rewards.isEmpty()) EmptyState("🎁","Магазин пока пуст","Добавь награду, которую захочется получить.",fg,card)
    LazyColumn { items(data.rewards,key={it.id}) { r -> ItemCard(card) { Box(Modifier.size(38.dp).background(Color(0xFF291044),RoundedCornerShape(12.dp)),Alignment.Center){Icon(Icons.Default.CardGiftcard,null,tint=Color(0xFFA6F5FF))};Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f)) { Text(r.title,color=if(fg==Color(0xFFF3EFFF)) Purple else Color(0xFF24143C),fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis);Text(if(r.limit==null) "Без ограничений" else "Куплено ${r.bought} из ${r.limit}",fontSize=10.sp,color=muted) };Column(horizontalAlignment=Alignment.End) { Text("◉ ${r.price}",color=Purple,fontWeight=FontWeight.Bold);Button(onClick={onBuy(r)},enabled=data.coins>=r.price&&(r.limit==null||r.bought<r.limit),colors=ButtonDefaults.buttonColors(containerColor=Color(0xFF8530B8)),contentPadding=PaddingValues(horizontal=10.dp,vertical=4.dp),shape=RoundedCornerShape(9.dp)) { Text(if(r.limit!=null&&r.bought>=r.limit) "Куплено" else "Обменять",fontSize=11.sp) } };IconButton(onClick={onRemove(r)}){Icon(Icons.Default.DeleteOutline,null,tint=muted,modifier=Modifier.size(18.dp))} } } }
}

@Composable private fun InventoryScreen(data:AppData,fg:Color,muted:Color,card:Color,onUse:(List<OwnedItem>)->Unit) {
    ScreenHeader("Инвентарь","Купленные награды, готовые к использованию",fg)
    val pending=data.owned.filter{it.useEnabled&&it.usedAt==null}.groupBy{it.title};val used=data.owned.filter{it.useEnabled&&it.usedAt!=null}.groupBy{it.title}
    if(pending.isEmpty()&&used.isEmpty()) EmptyState("🎒","Инвентарь пока пуст","Награды с включённой опцией «Переместить в инвентарь» появятся здесь после покупки.",fg,card)
    LazyColumn { if(pending.isNotEmpty()) { item { Text("Ожидают использования · ${pending.values.sumOf{it.size}}",fontWeight=FontWeight.Bold,color=muted,modifier=Modifier.padding(bottom=9.dp)) };items(pending.entries.toList(),key={it.key}) { (title,items) -> ItemCard(card) { Icon(Icons.Default.Inventory2,null,tint=Color(0xFFA6F5FF));Spacer(Modifier.width(12.dp));Column(Modifier.weight(1f)){Text(title,color=if(fg==Color.White) Purple else fg,fontWeight=FontWeight.Bold);Text("В наличии: ${items.size}",color=muted,fontSize=11.sp)};Button(onClick={onUse(items)},colors=ButtonDefaults.buttonColors(containerColor=Color(0xFF8530B8)),shape=RoundedCornerShape(9.dp)){Text("Использовать",fontSize=11.sp)} } } }; if(used.isNotEmpty()) { item { Text("Уже использованы · ${used.values.sumOf{it.size}}",fontWeight=FontWeight.Bold,color=muted,modifier=Modifier.padding(vertical=12.dp)) };items(used.entries.toList(),key={"used-${it.key}"}) { (title,items) -> ItemCard(card.copy(alpha=.65f)){Icon(Icons.Default.CheckCircle,null,tint=Purple);Spacer(Modifier.width(12.dp));Column{Text(title,color=muted,fontWeight=FontWeight.Bold);Text("Использовано: ${items.size}",color=muted,fontSize=11.sp)} } } } }
}

@Composable private fun HistoryScreen(data:AppData,fg:Color,muted:Color,card:Color,search:String,onSearch:(String)->Unit,kind:String,onKind:(String)->Unit,period:String,onPeriod:(String)->Unit) {
    ScreenHeader("История","Все изменения баланса и награды",fg)
    OutlinedTextField(value=search,onValueChange=onSearch,modifier=Modifier.fillMaxWidth(),placeholder={Text("Поиск операций")},leadingIcon={Icon(Icons.Default.Search,null)},singleLine=true,shape=RoundedCornerShape(13.dp))
    Row(horizontalArrangement=Arrangement.spacedBy(7.dp),modifier=Modifier.horizontalScroll(rememberScrollState()).padding(top=8.dp,bottom=12.dp)) { FilterChip(selected=kind=="Все операции",onClick={onKind("Все операции")},label={Text("Все")});FilterChip(selected=kind=="Начисления",onClick={onKind("Начисления")},label={Text("Начисления")});FilterChip(selected=kind=="Покупки",onClick={onKind("Покупки")},label={Text("Покупки")});FilterChip(selected=kind=="Использование",onClick={onKind("Использование")},label={Text("Использование")}) }
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp),modifier=Modifier.horizontalScroll(rememberScrollState())) { listOf("За всё время","За 7 дней","За 30 дней","За этот месяц").forEach { FilterChip(selected=period==it,onClick={onPeriod(it)},label={Text(it,fontSize=10.sp)}) } }
    val now=System.currentTimeMillis();val filtered=data.history.filter { h -> h.text.contains(search,true) && (kind=="Все операции" || (kind=="Начисления"&&h.kind=="earned") || (kind=="Покупки"&&h.kind=="spent") || (kind=="Использование"&&h.kind=="used")) && when(period){"За 7 дней"->now-h.date<7*86400000L;"За 30 дней"->now-h.date<30*86400000L;"За этот месяц"->Calendar.getInstance().run { timeInMillis=now;get(Calendar.MONTH)==Calendar.getInstance().apply{timeInMillis=h.date}.get(Calendar.MONTH)&&get(Calendar.YEAR)==Calendar.getInstance().apply{timeInMillis=h.date}.get(Calendar.YEAR) };else->true} }.sortedByDescending{it.date}
    Row(Modifier.fillMaxWidth().padding(vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)) { SummaryTile("${data.tasks.count{it.done}}","Задач выполнено",card,fg,Modifier.weight(1f));SummaryTile("${data.history.filter{it.kind=="earned"}.sumOf{it.amount}}","Монет заработано",card,fg,Modifier.weight(1f));SummaryTile("${data.history.count{it.kind=="spent"}}","Наград куплено",card,fg,Modifier.weight(1f)) }
    if(filtered.isEmpty()) EmptyState("🕰️","Ничего не найдено","Измени поиск или параметры фильтра.",fg,card)
    else LazyColumn { filtered.groupBy{dayLabel(it.date)}.forEach { (day,entries) -> item { Text(day,fontWeight=FontWeight.Bold,color=if(fg==Color(0xFFF3EFFF)) Color(0xFFB9F5FF) else fg,modifier=Modifier.padding(vertical=8.dp)) };items(entries,key={it.id}) { h -> ItemCard(card) { Icon(when(h.kind){"spent"->Icons.Default.ArrowDownward;"used"->Icons.Default.Inventory2;else->Icons.Default.ArrowUpward},null,tint=if(h.kind=="spent")Color(0xFFFF8FBE) else Purple);Column(Modifier.weight(1f)){Text(h.text,color=fg,fontWeight=FontWeight.SemiBold);Text(SimpleDateFormat("HH:mm",Locale("ru")).format(Date(h.date)),color=muted,fontSize=10.sp)};Text(when(h.kind){"spent"->"−${h.amount}";"used"->"Использовано";else->"+${h.amount}"},color=if(h.kind=="spent")Color(0xFFFF8FBE) else Purple,fontWeight=FontWeight.Bold) } } } }
}
@Composable private fun SummaryTile(value:String,label:String,card:Color,fg:Color,modifier:Modifier){Surface(modifier=modifier.height(76.dp),color=card,shape=RoundedCornerShape(4.dp),border=androidx.compose.foundation.BorderStroke(1.dp,PanelBorder)){Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){Text(value,fontSize=24.sp,fontWeight=FontWeight.Bold,color=NeonCyan,fontFamily=HandjetFont);Text(label,fontSize=13.sp,color=fg,fontFamily=HandjetFont)} }}
private fun dayLabel(ms:Long)=SimpleDateFormat("d MMMM, EEE",Locale("ru")).format(Date(ms)).replaceFirstChar{it.uppercase()}

@Composable private fun TaskEditor(existing:TaskItem?,onSave:(TaskItem)->Unit,onCancel:()->Unit,onReminder:()->Unit) {
    val context= LocalContext.current
    var title by remember(existing?.id){mutableStateOf(existing?.title?:"")};var worth by remember(existing?.id){mutableStateOf(if(existing==null||existing.coins in listOf(5,10,25)) existing?.coins?.toString()?:"10" else "Своя")};var custom by remember(existing?.id){mutableStateOf(existing?.coins?.toString()?:"10")}
    var whenLabel by remember(existing?.id){mutableStateOf(existing?.whenLabel?:"В любое время")};var date by remember(existing?.id){mutableStateOf(existing?.date)};var repeat by remember(existing?.id){mutableStateOf(existing?.repeat?:"Никогда")};var interval by remember(existing?.id){mutableStateOf((existing?.intervalDays?:2).toString())};var times by remember(existing?.id){mutableStateOf((existing?.timesPerDay?:1).toString())};var reminder by remember(existing?.id){mutableStateOf(existing?.reminder?:false)};var reminderTime by remember(existing?.id){mutableStateOf(existing?.reminderTime?:"09:00")}
    AlertDialog(onDismissRequest=onCancel,title={Text(if(existing==null)"Новая задача" else "Редактировать задачу")},text={Column(Modifier.fillMaxWidth().heightIn(max=570.dp).verticalScroll(rememberScrollState()).padding(top=4.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("Что нужно сделать?",fontWeight=FontWeight.SemiBold);OutlinedTextField(title,{title=it},modifier=Modifier.fillMaxWidth(),placeholder={Text("Например, прочитать главу")},singleLine=true)
        Text("Награда",fontWeight=FontWeight.SemiBold);Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){listOf("5","10","25","Своя").forEach{FilterChip(selected=worth==it,onClick={worth=it},label={Text(if(it=="Своя")"Своя" else "$it монет")})}}
        if(worth=="Своя") OutlinedTextField(custom,{custom=it.filter(Char::isDigit)},label={Text("Количество монет")},singleLine=true)
        Text("Когда",fontWeight=FontWeight.SemiBold);Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){listOf("В любое время","Сегодня","Завтра","Выбрать дату").forEach{label->FilterChip(selected=whenLabel==label,onClick={whenLabel=label;if(label=="Выбрать дату"){val c=Calendar.getInstance();DatePickerDialog(context,{_,y,m,d->date=String.format("%04d-%02d-%02d",y,m+1,d)},c.get(Calendar.YEAR),c.get(Calendar.MONTH),c.get(Calendar.DAY_OF_MONTH)).show()}},label={Text(when(label){"В любое время"->"Любое";"Выбрать дату"->"Дата";else->label},fontSize=10.sp)})}}
        if(date!=null&&whenLabel=="Выбрать дату") Text("Дата: $date",color=Purple)
        Text("Повтор",fontWeight=FontWeight.SemiBold);var expanded by remember{mutableStateOf(false)};Box { OutlinedButton(onClick={expanded=true},modifier=Modifier.fillMaxWidth()){Text(repeat);Icon(Icons.Default.ArrowDropDown,null)};DropdownMenu(expanded,{expanded=false}){listOf("Никогда","Каждый день","По будням","Каждую неделю","Каждые несколько дней").forEach{DropdownMenuItem(text={Text(it)},onClick={repeat=it;expanded=false})}} }
        if(repeat=="Каждые несколько дней") OutlinedTextField(interval,{interval=it.filter(Char::isDigit)},label={Text("Каждые N дней")},singleLine=true)
        if(repeat!="Никогда") OutlinedTextField(times,{times=it.filter(Char::isDigit)},label={Text("Сколько раз за цикл")},singleLine=true)
        Row(verticalAlignment=Alignment.CenterVertically){Text("Напоминание",modifier=Modifier.weight(1f),fontWeight=FontWeight.SemiBold);Switch(reminder,{reminder=it;if(it)onReminder()})}
        if(reminder) OutlinedTextField(reminderTime,{reminderTime=it},label={Text("Время (ЧЧ:ММ)")},singleLine=true)
    }},confirmButton={TextButton(enabled=title.isNotBlank()&&(whenLabel!="Выбрать дату"||date!=null),onClick={val coins=if(worth=="Своя")custom.toIntOrNull()?.coerceAtLeast(1)?:1 else worth.toIntOrNull()?:10;val normalizedDate=when(whenLabel){"Сегодня"->SimpleDateFormat("yyyy-MM-dd",Locale.US).format(Date());"Завтра"->SimpleDateFormat("yyyy-MM-dd",Locale.US).format(Date(System.currentTimeMillis()+86400000));else->date};onSave(TaskItem(id=existing?.id?:UUID.randomUUID().toString(),title=title.trim(),coins=coins,whenLabel=whenLabel,date=normalizedDate,repeat=repeat,intervalDays=interval.toIntOrNull()?.coerceAtLeast(1)?:2,timesPerDay=if(repeat=="Никогда")1 else times.toIntOrNull()?.coerceAtLeast(1)?:1,completedCount=existing?.completedCount?:0,reminder=reminder,reminderTime=reminderTime,cycleStartedAt=existing?.cycleStartedAt,lastCompletedAt=existing?.lastCompletedAt))}){Text("Сохранить")}},dismissButton={TextButton(onClick=onCancel){Text("Отмена")}})
}

@Composable private fun RewardEditor(onSave:(String,Int,Int?,Boolean)->Unit,onCancel:()->Unit) {
    var title by remember{mutableStateOf("")};var price by remember{mutableStateOf("30")};var limited by remember{mutableStateOf(false)};var limit by remember{mutableStateOf("1")};var use by remember{mutableStateOf(true)}
    AlertDialog(onDismissRequest=onCancel,title={Text("Новая награда")},text={Column(Modifier.heightIn(max=500.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){Text("Что тебе хочется получить?");OutlinedTextField(title,{title=it},modifier=Modifier.fillMaxWidth(),placeholder={Text("Например, одна глава манги")},singleLine=true);Text("Цена в монетах");OutlinedTextField(price,{price=it.filter(Char::isDigit)},singleLine=true);Row(verticalAlignment=Alignment.CenterVertically){Text("Лимит покупок",modifier=Modifier.weight(1f));Switch(limited,{limited=it})};if(limited)OutlinedTextField(limit,{limit=it.filter(Char::isDigit)},label={Text("Количество покупок")},singleLine=true);Text("Инвентарь");Text("После покупки награда появится в инвентаре, где можно отметить её использование.",fontSize=11.sp,color=Color.Gray);Row(verticalAlignment=Alignment.CenterVertically){Text("Переместить в инвентарь",modifier=Modifier.weight(1f));Switch(use,{use=it})}}},confirmButton={TextButton(enabled=title.isNotBlank(),onClick={onSave(title.trim(),price.toIntOrNull()?.coerceAtLeast(1)?:1,if(limited)limit.toIntOrNull()?.coerceAtLeast(1)?:1 else null,use)}){Text("Добавить награду")}},dismissButton={TextButton(onClick=onCancel){Text("Отмена")}})
}
