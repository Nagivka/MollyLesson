package ua.nagivka.mollylesson.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import kotlinx.coroutines.launch
import ua.nagivka.mollylesson.MainActivity
import ua.nagivka.mollylesson.data.Lesson
import ua.nagivka.mollylesson.data.ScheduleLogic
import ua.nagivka.mollylesson.data.ScheduleStore
import java.time.LocalDate

class TodayWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayScheduleWidget
}

class NextLessonWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NextLessonWidget
}

object TodayScheduleWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(
        setOf(DpSize(180.dp, 110.dp), DpSize(260.dp, 150.dp), DpSize(320.dp, 210.dp)),
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val date = LocalDate.now()
        val store = ScheduleStore(context)
        val lessons = store.lessonsFor(date)
        val connected = store.account() != null
        val settings = WidgetSettingsStore.read(context)
        provideContent {
            TodayWidgetContent(lessons = lessons, connected = connected, settings = settings)
        }
    }
}

object NextLessonWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(
        setOf(DpSize(150.dp, 110.dp), DpSize(220.dp, 130.dp), DpSize(300.dp, 170.dp)),
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val date = LocalDate.now()
        val store = ScheduleStore(context)
        val lessons = store.lessonsFor(date)
        val timing = ScheduleLogic.currentAndNext(lessons)
        val connected = store.account() != null
        val settings = WidgetSettingsStore.read(context)
        provideContent {
            NextLessonContent(
                lesson = timing.first ?: timing.second,
                connected = connected,
                isCurrent = timing.first != null,
                settings = settings,
            )
        }
    }
}

@Composable
private fun TodayWidgetContent(lessons: List<Lesson>, connected: Boolean, settings: WidgetSettings) {
    val size = LocalSize.current
    val context = LocalContext.current
    val compact = size.height < 145.dp || size.width < 225.dp
    val palette = settings.palette
    Column(
        modifier = GlanceModifier.fillMaxSize()
            .background(ColorProvider(palette.background))
            .clickable(actionStartActivity(Intent(context, MainActivity::class.java)))
            .padding(if (compact) 14.dp else 18.dp),
        verticalAlignment = Alignment.Vertical.Top,
    ) {
        Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
            Text("MOLLYLESSON", style = TextStyle(color = ColorProvider(palette.heading), fontWeight = FontWeight.Bold))
            Spacer(GlanceModifier.width(10.dp))
            Text(
                LocalDate.now().dayOfWeek.localizedDay(),
                style = TextStyle(color = ColorProvider(palette.heading)),
            )
        }
        Spacer(GlanceModifier.height(9.dp))
        if (lessons.isEmpty()) {
            Text(
                if (connected) "На сегодня уроков нет" else "Подключите BilimClass или добавьте уроки",
                style = TextStyle(color = ColorProvider(palette.text), fontWeight = FontWeight.Medium),
                maxLines = 2,
            )
        } else {
            lessons.take(if (compact) 2 else 4).forEach { lesson ->
                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.Vertical.CenterVertically,
                ) {
                    Text(
                        lesson.start.ifBlank { "—" },
                        style = TextStyle(color = ColorProvider(palette.accent), fontWeight = FontWeight.Bold),
                    )
                    Spacer(GlanceModifier.width(10.dp))
                    Text(
                        lesson.subject,
                        style = TextStyle(color = ColorProvider(palette.text)),
                        maxLines = 1,
                    )
                    if (settings.showRoom && lesson.room.isNotBlank()) {
                        Spacer(GlanceModifier.width(10.dp))
                        Text(lesson.room, style = TextStyle(color = ColorProvider(palette.accent)))
                    }
                }
            }
        }
    }
}

@Composable
private fun NextLessonContent(lesson: Lesson?, connected: Boolean, isCurrent: Boolean, settings: WidgetSettings) {
    val compact = LocalSize.current.width < 210.dp
    val context = LocalContext.current
    val palette = settings.palette
    Column(
        modifier = GlanceModifier.fillMaxSize()
            .background(ColorProvider(palette.background))
            .clickable(actionStartActivity(Intent(context, MainActivity::class.java)))
            .padding(if (compact) 14.dp else 18.dp),
        verticalAlignment = Alignment.Vertical.Top,
    ) {
        Text(
            if (isCurrent) "СЕЙЧАС ИДЁТ" else "СЛЕДУЮЩИЙ УРОК",
            style = TextStyle(color = ColorProvider(palette.heading), fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
        Spacer(GlanceModifier.height(8.dp))
        if (lesson == null) {
            Text(
                if (connected) "На сегодня всё!" else "Добавьте расписание",
                style = TextStyle(color = ColorProvider(palette.text), fontWeight = FontWeight.Bold),
                maxLines = 2,
            )
        } else {
            Text(
                lesson.subject,
                style = TextStyle(color = ColorProvider(palette.text), fontWeight = FontWeight.Bold),
                maxLines = if (compact) 1 else 2,
            )
            Spacer(GlanceModifier.height(4.dp))
            Text(
                listOf(lesson.start, lesson.end).filter(String::isNotBlank).joinToString("–").ifBlank { "Время уточняется" },
                style = TextStyle(color = ColorProvider(palette.accent)),
            )
            if (settings.showRoom && lesson.room.isNotBlank()) {
                Text("Кабинет ${lesson.room}", style = TextStyle(color = ColorProvider(palette.accent)))
            }
            if (settings.showTeacher && lesson.teacher.isNotBlank()) {
                Text(lesson.teacher, style = TextStyle(color = ColorProvider(palette.accent)), maxLines = 1)
            }
        }
    }
}

object WidgetUpdater {
    fun update(context: Context) {
        val appContext = context.applicationContext
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { TodayScheduleWidget.updateAll(appContext) }
            runCatching { NextLessonWidget.updateAll(appContext) }
        }
    }

    fun pin(context: Context, receiver: Class<out GlanceAppWidgetReceiver>): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        if (!manager.isRequestPinAppWidgetSupported) return false
        return manager.requestPinAppWidget(ComponentName(context, receiver), null, null)
    }
}

private fun java.time.DayOfWeek.localizedDay(): String = when (this.value) {
    1 -> "ПН"
    2 -> "ВТ"
    3 -> "СР"
    4 -> "ЧТ"
    5 -> "ПТ"
    6 -> "СБ"
    else -> "ВС"
}
