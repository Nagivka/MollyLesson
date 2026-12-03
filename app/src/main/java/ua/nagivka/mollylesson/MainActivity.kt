package ua.nagivka.mollylesson

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.nagivka.mollylesson.data.BilimAccount
import ua.nagivka.mollylesson.data.BilimClassClient
import ua.nagivka.mollylesson.data.BilimClassException
import ua.nagivka.mollylesson.data.Lesson
import ua.nagivka.mollylesson.data.ScheduleStore
import ua.nagivka.mollylesson.data.ScheduleLogic
import ua.nagivka.mollylesson.sync.SyncScheduler
import ua.nagivka.mollylesson.widget.NextLessonWidgetReceiver
import ua.nagivka.mollylesson.widget.TodayWidgetReceiver
import ua.nagivka.mollylesson.widget.WidgetUpdater
import ua.nagivka.mollylesson.widget.WidgetPalette
import ua.nagivka.mollylesson.widget.WidgetSettings
import ua.nagivka.mollylesson.widget.WidgetSettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MollyLessonTheme { MollyLessonApp() } }
    }
}

@Composable
private fun MollyLessonTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = if (androidx.compose.foundation.isSystemInDarkTheme()) {
        androidx.compose.material3.dynamicDarkColorScheme(context)
    } else {
        androidx.compose.material3.dynamicLightColorScheme(context)
    }
    MaterialTheme(colorScheme = colors, content = content)
}

private enum class MainPage(val title: String, val symbol: String) {
    TODAY("Сегодня", "◷"),
    WEEK("Неделя", "▦"),
    WIDGETS("Виджеты", "▣"),
    ACCOUNT("BilimClass", "◎"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MollyLessonApp() {
    val context = LocalContext.current
    val store = remember { ScheduleStore(context) }
    val coroutineScope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var pageName by rememberSaveable { mutableStateOf(MainPage.TODAY.name) }
    val page = MainPage.valueOf(pageName)
    var account by remember { mutableStateOf(store.account()) }
    var lessons by remember { mutableStateOf(store.allLessons()) }
    var lastSync by remember { mutableLongStateOf(store.lastSyncMillis()) }
    var syncError by remember { mutableStateOf(store.syncError()) }
    var busy by remember { mutableStateOf(false) }
    val dateSaver = Saver<LocalDate, String>(save = { it.toString() }, restore = LocalDate::parse)
    var selectedDate by rememberSaveable(stateSaver = dateSaver) { mutableStateOf(LocalDate.now()) }
    var editorOpen by rememberSaveable { mutableStateOf(false) }
    var editingLessonId by rememberSaveable { mutableStateOf<String?>(null) }
    var widgetSettings by remember { mutableStateOf(WidgetSettingsStore.read(context)) }

    fun reload() {
        lessons = store.allLessons()
        account = store.account()
        lastSync = store.lastSyncMillis()
        syncError = store.syncError()
        WidgetUpdater.update(context)
    }

    fun refreshSchedule(date: LocalDate = LocalDate.now(), showFeedback: Boolean = true) {
        val savedAccount = account
        if (savedAccount == null) {
            if (showFeedback) coroutineScope.launch { snackbar.showSnackbar("Сначала подключите BilimClass.") }
            return
        }
        coroutineScope.launch {
            busy = true
            syncError = null
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val fresh = BilimClassClient().fetchWeek(savedAccount, date)
                    store.replaceBilimClassLessons(fresh, date)
                    store.markSynced()
                }
            }
            if (outcome.isSuccess) {
                reload()
                if (showFeedback) snackbar.showSnackbar("Расписание обновлено")
            } else {
                val error = outcome.exceptionOrNull()
                val message = error?.message ?: "Не удалось обновить расписание."
                syncError = message
                store.markSyncError(message)
                if (error is BilimClassException && error.needsLogin) {
                    store.disconnect()
                    SyncScheduler.cancel(context)
                    reload()
                    syncError = message
                }
                if (showFeedback) snackbar.showSnackbar(message)
            }
            busy = false
        }
    }

    fun connectBilimClass(login: String, password: String) {
        coroutineScope.launch {
            busy = true
            syncError = null
            var savedProfile: BilimAccount? = null
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val client = BilimClassClient()
                    val profile = client.login(
                        login = login,
                        password = password,
                        eduYear = ScheduleLogic.academicYear(LocalDate.now()),
                        deviceId = BilimClassClient.newDeviceId(context),
                    )
                    savedProfile = profile
                    store.saveAccount(profile)
                    val date = LocalDate.now()
                    val schedule = client.fetchWeek(profile, date)
                    store.replaceBilimClassLessons(schedule, date)
                    store.markSynced()
                }
            }
            if (outcome.isSuccess) {
                SyncScheduler.enable(context)
                reload()
                snackbar.showSnackbar("BilimClass подключён. Расписание загружено.")
            } else {
                val message = outcome.exceptionOrNull()?.message ?: "Не удалось войти в BilimClass."
                syncError = message
                store.markSyncError(message)
                if (savedProfile != null) {
                    account = store.account()
                    SyncScheduler.enable(context)
                    reload()
                }
                snackbar.showSnackbar(message)
            }
            busy = false
        }
    }

    fun addLesson(lesson: Lesson) {
        store.saveManualLesson(lesson)
        reload()
        editorOpen = false
        editingLessonId = null
        coroutineScope.launch { snackbar.showSnackbar("Урок сохранён") }
    }

    LaunchedEffect(Unit) {
        if (account != null) {
            SyncScheduler.enable(context)
            SyncScheduler.refreshNow(context)
        }
        WidgetUpdater.update(context)
    }

    val weekStart = selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val selectedLessons = ScheduleLogic.lessonsOn(lessons, selectedDate)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                MainPage.entries.forEach { item ->
                    NavigationBarItem(
                        selected = page == item,
                        onClick = { pageName = item.name },
                        icon = { Text(item.symbol, fontSize = 19.sp, fontWeight = FontWeight.SemiBold) },
                        label = { Text(item.title) },
                    )
                }
            }
        },
    ) { padding ->
        Box(
            Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                when (page) {
                MainPage.TODAY -> TodayPage(
                    date = selectedDate,
                    weekStart = weekStart,
                    lessons = selectedLessons,
                    connected = account != null,
                    onDate = { selectedDate = it },
                    onAdd = {
                        editingLessonId = null
                        editorOpen = true
                    },
                    onEdit = { lesson ->
                        editingLessonId = lesson.id
                        editorOpen = true
                    },
                    onConnect = { pageName = MainPage.ACCOUNT.name },
                )

                MainPage.WEEK -> WeekPage(
                    weekStart = weekStart,
                    allLessons = lessons,
                    onShiftWeek = {
                        selectedDate = selectedDate.plusWeeks(it.toLong())
                        if (account != null) refreshSchedule(selectedDate, showFeedback = false)
                    },
                    onPickDay = {
                        selectedDate = it
                        pageName = MainPage.TODAY.name
                    },
                    onEdit = { lesson ->
                        editingLessonId = lesson.id
                        editorOpen = true
                    },
                    onAdd = {
                        editingLessonId = null
                        editorOpen = true
                    },
                )

                MainPage.WIDGETS -> WidgetsPage(
                    todayLessons = ScheduleLogic.lessonsOn(lessons, LocalDate.now()),
                    connected = account != null,
                    settings = widgetSettings,
                    onSettingsChange = { settings ->
                        widgetSettings = settings
                        WidgetSettingsStore.write(context, settings)
                        WidgetUpdater.update(context)
                    },
                    onAddWidget = { receiver ->
                        val added = WidgetUpdater.pin(context, receiver)
                        coroutineScope.launch {
                            snackbar.showSnackbar(
                                if (added) "Подтвердите добавление виджета на главный экран."
                                else "Откройте меню виджетов на главном экране и выберите «Уроки».",
                            )
                        }
                    },
                )

                MainPage.ACCOUNT -> AccountPage(
                    account = account,
                    busy = busy,
                    lastSync = lastSync,
                    error = syncError,
                    onConnect = ::connectBilimClass,
                    onRefresh = { refreshSchedule(selectedDate) },
                    onDisconnect = {
                        store.disconnect()
                        SyncScheduler.cancel(context)
                        reload()
                        coroutineScope.launch { snackbar.showSnackbar("BilimClass отключён") }
                    },
                    onOpenWebsite = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, "https://bilimclass.kz/".toUri()))
                        }.onFailure {
                            coroutineScope.launch { snackbar.showSnackbar("Не удалось открыть сайт BilimClass") }
                        }
                    },
                    onOpenSupport = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, "https://t.me/BilimClassHelpBot".toUri()))
                        }.onFailure {
                            coroutineScope.launch { snackbar.showSnackbar("Не удалось открыть поддержку BilimClass") }
                        }
                    },
                )
                }
            }
        }
    }

    if (editorOpen) {
        LessonEditorDialog(
            initial = editingLessonId?.let { id -> lessons.firstOrNull { it.id == id } },
            defaultDay = selectedDate.dayOfWeek.value,
            onDismiss = {
                editorOpen = false
                editingLessonId = null
            },
            onSave = ::addLesson,
            onDelete = { lesson ->
                store.deleteManualLesson(lesson.id)
                reload()
                editorOpen = false
                editingLessonId = null
                coroutineScope.launch { snackbar.showSnackbar("Урок удалён") }
            },
        )
    }
}

@Composable
private fun TodayPage(
    date: LocalDate,
    weekStart: LocalDate,
    lessons: List<Lesson>,
    connected: Boolean,
    onDate: (LocalDate) -> Unit,
    onAdd: () -> Unit,
    onEdit: (Lesson) -> Unit,
    onConnect: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(18.dp))
        Text(date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", RUSSIAN)), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text("Моё расписание", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(14.dp))
        DaySelector(weekStart, date, onDate)
        Spacer(Modifier.height(18.dp))
        UpcomingCard(lessons)
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Уроки", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("${lessons.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
        }
        Spacer(Modifier.height(10.dp))
        if (lessons.isEmpty()) {
            EmptyScheduleCard(connected, onAdd, onConnect)
        } else {
            lessons.forEach { lesson ->
                LessonCard(lesson, onClick = if (lesson.source == "manual") ({ onEdit(lesson) }) else null)
                Spacer(Modifier.height(9.dp))
            }
        }
        Spacer(Modifier.height(14.dp))
        FilledTonalButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
            Text("＋  Добавить урок вручную")
        }
        Spacer(Modifier.height(26.dp))
    }
}

@Composable
private fun DaySelector(weekStart: LocalDate, selected: LocalDate, onDate: (LocalDate) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        (0L..6L).forEach { offset ->
            val date = weekStart.plusDays(offset)
            FilterChip(
                selected = date == selected,
                onClick = { onDate(date) },
                label = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(date.format(DateTimeFormatter.ofPattern("EE", RUSSIAN)).replaceFirstChar { it.titlecase(RUSSIAN) })
                        Text(date.dayOfMonth.toString(), fontWeight = FontWeight.Bold)
                    }
                },
                shape = RoundedCornerShape(18.dp),
            )
        }
    }
}

@Composable
private fun UpcomingCard(lessons: List<Lesson>) {
    val timing = ScheduleLogic.currentAndNext(lessons)
    val current = timing.first
    val next = timing.second
    val container = MaterialTheme.colorScheme.primaryContainer
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(30.dp),
        colors = CardDefaults.cardColors(containerColor = container),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text(
                if (current != null) "СЕЙЧАС ИДЁТ" else "СЛЕДУЮЩИЙ УРОК",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(7.dp))
            val featured = current ?: next
            if (featured == null) {
                Text("На сегодня всё!", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text("Можно выдохнуть и заняться своими делами.", color = MaterialTheme.colorScheme.onPrimaryContainer)
            } else {
                Text(featured.subject, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Spacer(Modifier.height(3.dp))
                Text(
                    listOf(featured.start, featured.end).filter(String::isNotBlank).joinToString("–").ifBlank { "Время уточняется" },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                val details = listOfNotNull(
                    featured.room.takeIf(String::isNotBlank)?.let { "кабинет $it" },
                    featured.teacher.takeIf(String::isNotBlank),
                ).joinToString(" · ")
                if (details.isNotBlank()) Text(details, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

@Composable
private fun EmptyScheduleCard(connected: Boolean, onAdd: () -> Unit, onConnect: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(26.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text(if (connected) "Свободный день" else "Пока нет расписания", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(5.dp))
            Text(
                if (connected) "На эту дату BilimClass не прислал уроков."
                else "Подключите BilimClass или добавьте уроки вручную.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!connected) {
                Spacer(Modifier.height(12.dp))
                Button(onClick = onConnect) { Text("Подключить BilimClass") }
                TextButton(onClick = onAdd) { Text("Добавить вручную") }
            }
        }
    }
}

@Composable
private fun LessonCard(lesson: Lesson, onClick: (() -> Unit)? = null) {
    val scheme = MaterialTheme.colorScheme
    val container = when (kotlin.math.abs(lesson.subject.hashCode() % 4)) {
        0 -> scheme.secondaryContainer
        1 -> scheme.tertiaryContainer
        2 -> scheme.primaryContainer
        else -> scheme.surfaceContainerHigh
    }
    Card(
        onClick = { onClick?.invoke() },
        enabled = onClick != null,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(23.dp),
        colors = CardDefaults.cardColors(containerColor = container),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(64.dp)) {
                Text(lesson.start.ifBlank { "—" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(lesson.end.ifBlank { "" }, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            }
            Box(Modifier.padding(horizontal = 12.dp).size(8.dp).background(scheme.primary, CircleShape))
            Column(Modifier.weight(1f)) {
                Text(lesson.subject, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val metadata = listOfNotNull(
                    lesson.room.takeIf(String::isNotBlank)?.let { "каб. $it" },
                    lesson.teacher.takeIf(String::isNotBlank),
                ).joinToString(" · ")
                if (metadata.isNotBlank()) Text(metadata, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1)
                if (lesson.homework.isNotBlank()) Text("Д/З: ${lesson.homework}", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 2)
                if (onClick != null) Text("Нажмите, чтобы изменить", style = MaterialTheme.typography.labelSmall, color = scheme.primary)
            }
        }
    }
}

@Composable
private fun WeekPage(
    weekStart: LocalDate,
    allLessons: List<Lesson>,
    onShiftWeek: (Int) -> Unit,
    onPickDay: (LocalDate) -> Unit,
    onEdit: (Lesson) -> Unit,
    onAdd: () -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(18.dp))
        Text("Расписание", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onShiftWeek(-1) }) { Text("‹") }
            Text(
                "${weekStart.format(DateTimeFormatter.ofPattern("d MMM", RUSSIAN))} — ${weekStart.plusDays(6).format(DateTimeFormatter.ofPattern("d MMM", RUSSIAN))}",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            TextButton(onClick = { onShiftWeek(1) }) { Text("›") }
        }
        Spacer(Modifier.height(7.dp))
        (0L..6L).forEach { offset ->
            val date = weekStart.plusDays(offset)
            val items = ScheduleLogic.lessonsOn(allLessons, date)
            Card(
                modifier = Modifier.fillMaxWidth().clickable { onPickDay(date) },
                shape = RoundedCornerShape(25.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(Modifier.padding(15.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text(date.format(DateTimeFormatter.ofPattern("EEEE", RUSSIAN)).replaceFirstChar { it.titlecase(RUSSIAN) }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(date.format(DateTimeFormatter.ofPattern("d MMMM", RUSSIAN)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.weight(1f))
                        Text(if (items.isEmpty()) "—" else "${items.size} урок.", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    }
                    if (items.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        items.forEach { lesson ->
                            CompactLessonRow(lesson, onEdit = if (lesson.source == "manual") ({ onEdit(lesson) }) else null)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        FilledTonalButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text("＋  Добавить урок вручную") }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun CompactLessonRow(lesson: Lesson, onEdit: (() -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .then(if (onEdit != null) Modifier.clickable(onClick = onEdit) else Modifier)
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(lesson.start.ifBlank { "—" }, modifier = Modifier.width(54.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Text(lesson.subject, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        if (lesson.room.isNotBlank()) Text(lesson.room, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun WidgetsPage(
    todayLessons: List<Lesson>,
    connected: Boolean,
    settings: WidgetSettings,
    onSettingsChange: (WidgetSettings) -> Unit,
    onAddWidget: (Class<out androidx.glance.appwidget.GlanceAppWidgetReceiver>) -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(18.dp))
        Text("Твой главный экран", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Text("Выбери виджет и держи расписание под рукой.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        WidgetPreviewCard(
            title = "Сегодня",
            color = settings.palette.background,
            titleColor = settings.palette.heading,
            contentColor = settings.palette.text,
        ) {
            todayLessons.take(3).forEach { lesson ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(lesson.start.ifBlank { "—" }, modifier = Modifier.width(60.dp), fontWeight = FontWeight.Bold, color = settings.palette.accent)
                    Text(lesson.subject, modifier = Modifier.weight(1f), maxLines = 1, fontWeight = FontWeight.SemiBold)
                    if (settings.showRoom && lesson.room.isNotBlank()) Text(lesson.room, style = MaterialTheme.typography.labelSmall)
                }
            }
            if (todayLessons.isEmpty()) Text(if (connected) "На сегодня уроков нет" else "Подключи BilimClass или добавь уроки")
        }
        Button(onClick = { onAddWidget(TodayWidgetReceiver::class.java) }, modifier = Modifier.fillMaxWidth()) {
            Text("Добавить «Сегодня»")
        }
        Spacer(Modifier.height(12.dp))
        val timing = ScheduleLogic.currentAndNext(todayLessons)
        val featured = timing.first ?: timing.second
        WidgetPreviewCard(
            title = if (timing.first != null) "Сейчас идёт" else "Следующий урок",
            color = settings.palette.background,
            titleColor = settings.palette.heading,
            contentColor = settings.palette.text,
        ) {
            if (featured == null) {
                Text(if (connected) "На сегодня всё!" else "Добавь расписание", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            } else {
                Text(featured.subject, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(listOf(featured.start, featured.end).filter(String::isNotBlank).joinToString("–").ifBlank { "Время уточняется" })
                if (settings.showRoom && featured.room.isNotBlank()) Text("Кабинет ${featured.room}")
                if (settings.showTeacher && featured.teacher.isNotBlank()) Text(featured.teacher)
            }
        }
        OutlinedButton(onClick = { onAddWidget(NextLessonWidgetReceiver::class.java) }, modifier = Modifier.fillMaxWidth()) {
            Text("Добавить «Следующий урок»")
        }
        Spacer(Modifier.height(18.dp))
        Text("Настройка виджетов", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Выбери цветовую тему и какие детали показывать.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WidgetPalette.entries.forEach { palette ->
                FilterChip(
                    selected = settings.palette == palette,
                    onClick = { onSettingsChange(settings.copy(palette = palette)) },
                    label = { Text(palette.label) },
                )
            }
        }
        WidgetSettingRow("Показывать кабинет", settings.showRoom) {
            onSettingsChange(settings.copy(showRoom = it))
        }
        WidgetSettingRow("Показывать учителя в виджете следующего урока", settings.showTeacher) {
            onSettingsChange(settings.copy(showTeacher = it))
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Если запуск добавления не поддерживается лаунчером: удерживай свободное место на главном экране → «Виджеты» → «Уроки».",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun WidgetSettingRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun WidgetPreviewCard(
    title: String,
    color: Color,
    titleColor: Color,
    contentColor: Color,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = color, contentColor = contentColor),
        shape = RoundedCornerShape(30.dp),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text(title.uppercase(RUSSIAN), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = titleColor)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun AccountPage(
    account: BilimAccount?,
    busy: Boolean,
    lastSync: Long,
    error: String?,
    onConnect: (String, String) -> Unit,
    onRefresh: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenWebsite: () -> Unit,
    onOpenSupport: () -> Unit,
) {
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(18.dp))
        Text("Подключение", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Text("Синхронизируй расписание из BilimClass.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        if (account != null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = RoundedCornerShape(28.dp),
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text("✓  BILIMCLASS ПОДКЛЮЧЁН", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    Text(account.studentName.ifBlank { "Ученик" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    if (account.groupName.isNotBlank()) Text(account.groupName, style = MaterialTheme.typography.titleMedium)
                    if (account.schoolName.isNotBlank()) Text(account.schoolName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(5.dp))
                    Text(
                        if (lastSync > 0) "Обновлено ${DateTimeFormatter.ofPattern("d MMM, HH:mm", RUSSIAN).withZone(ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(lastSync))}"
                        else "Расписание ещё не обновлялось",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onRefresh, enabled = !busy) { Text(if (busy) "Обновляем…" else "Обновить") }
                        OutlinedButton(onClick = onDisconnect, enabled = !busy) { Text("Отключить") }
                    }
                }
            }
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                shape = RoundedCornerShape(28.dp),
            ) {
                Column(Modifier.padding(18.dp)) {
                    Text("Вход ученика", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text("После входа подгрузим предметы, время, кабинеты и учителей.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = login,
                        onValueChange = { login = it },
                        label = { Text("Логин BilimClass") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Пароль") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            TextButton(onClick = { showPassword = !showPassword }) { Text(if (showPassword) "Скрыть" else "Показать") }
                        },
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = {
                            onConnect(login, password)
                            password = ""
                            showPassword = false
                        },
                        enabled = !busy && login.isNotBlank() && password.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (busy) "Подключаем…" else "Войти и загрузить расписание")
                    }
                }
            }
        }
        if (!error.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                shape = RoundedCornerShape(20.dp),
            ) {
                Text(error, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
        Spacer(Modifier.height(14.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            shape = RoundedCornerShape(24.dp),
        ) {
            Column(Modifier.padding(17.dp)) {
                Text("Данные остаются на устройстве", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Пароль не сохраняется. Токен и расписание шифруются Android Keystore. Запросы идут напрямую на api.bilimclass.kz по HTTPS.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onOpenWebsite) { Text("Открыть BilimClass") }
                    TextButton(onClick = onOpenSupport) { Text("Поддержка") }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun LessonEditorDialog(
    initial: Lesson?,
    defaultDay: Int,
    onDismiss: () -> Unit,
    onSave: (Lesson) -> Unit,
    onDelete: (Lesson) -> Unit,
) {
    var subject by rememberSaveable(initial?.id) { mutableStateOf(initial?.subject.orEmpty()) }
    var start by rememberSaveable(initial?.id) { mutableStateOf(initial?.start ?: "08:00") }
    var end by rememberSaveable(initial?.id) { mutableStateOf(initial?.end ?: "08:45") }
    var room by rememberSaveable(initial?.id) { mutableStateOf(initial?.room.orEmpty()) }
    var teacher by rememberSaveable(initial?.id) { mutableStateOf(initial?.teacher.orEmpty()) }
    var homework by rememberSaveable(initial?.id) { mutableStateOf(initial?.homework.orEmpty()) }
    var day by rememberSaveable(initial?.id) { mutableIntStateOf(initial?.dayOfWeek ?: defaultDay) }
    val validTimes = runCatching {
        LocalTime.parse(start).isBefore(LocalTime.parse(end))
    }.getOrDefault(false)
    val valid = subject.isNotBlank() && TIME_PATTERN.matches(start) && TIME_PATTERN.matches(end) && validTimes

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Новый урок" else "Изменить урок") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(subject, { subject = it }, label = { Text("Предмет") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(start, { start = it }, label = { Text("Начало") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                    OutlinedTextField(end, { end = it }, label = { Text("Конец") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(room, { room = it }, label = { Text("Кабинет · необязательно") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(teacher, { teacher = it }, label = { Text("Учитель · необязательно") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(homework, { homework = it }, label = { Text("Домашнее задание · необязательно") })
                Spacer(Modifier.height(10.dp))
                Text("День недели", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    (1..7).forEach { value ->
                        FilterChip(
                            selected = day == value,
                            onClick = { day = value },
                            label = { Text(dayLabel(value)) },
                        )
                    }
                }
                if (!validTimes && (start.isNotBlank() || end.isNotBlank())) {
                    Text("Введи время в формате 08:00–08:45.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (initial != null && initial.source == ScheduleStore.SOURCE_BILIMCLASS) {
                    Text("Урок из BilimClass нельзя изменить здесь. Добавь отдельный ручной урок или измени его в BilimClass.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (initial?.source == "manual") {
                    TextButton(onClick = { onDelete(initial) }) { Text("Удалить урок", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val lesson = Lesson(
                        id = initial?.id ?: UUID.randomUUID().toString(),
                        subject = subject.trim(),
                        dayOfWeek = day,
                        start = start.trim(),
                        end = end.trim(),
                        room = room.trim(),
                        teacher = teacher.trim(),
                        homework = homework.trim(),
                        source = "manual",
                    )
                    onSave(lesson)
                },
                enabled = valid && initial?.source != ScheduleStore.SOURCE_BILIMCLASS,
            ) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

private fun dayLabel(day: Int): String = when (day) {
    1 -> "Пн"
    2 -> "Вт"
    3 -> "Ср"
    4 -> "Чт"
    5 -> "Пт"
    6 -> "Сб"
    else -> "Вс"
}

private val RUSSIAN: Locale = Locale.forLanguageTag("ru-RU")
private val TIME_PATTERN = Regex("([01]\\d|2[0-3]):[0-5]\\d")
