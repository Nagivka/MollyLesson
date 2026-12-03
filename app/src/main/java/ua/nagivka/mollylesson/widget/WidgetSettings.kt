package ua.nagivka.mollylesson.widget

import android.content.Context
import androidx.core.content.edit
import androidx.compose.ui.graphics.Color

enum class WidgetPalette(
    val label: String,
    val background: Color,
    val heading: Color,
    val text: Color,
    val accent: Color,
) {
    LAVENDER("Лаванда", Color(0xFFE9E2FF), Color(0xFF514477), Color(0xFF342D4E), Color(0xFF514477)),
    OCEAN("Океан", Color(0xFFDCE8FF), Color(0xFF33496B), Color(0xFF23334F), Color(0xFF33496B)),
    MINT("Мята", Color(0xFFD8F2E8), Color(0xFF315B4B), Color(0xFF203D33), Color(0xFF315B4B)),
    PEACH("Персик", Color(0xFFFFE4D5), Color(0xFF754A35), Color(0xFF503021), Color(0xFF754A35)),
    NIGHT("Ночь", Color(0xFF282535), Color(0xFFE1D9FF), Color(0xFFF2EEFF), Color(0xFFC9B8FF)),
}

data class WidgetSettings(
    val palette: WidgetPalette = WidgetPalette.LAVENDER,
    val showRoom: Boolean = true,
    val showTeacher: Boolean = false,
)

object WidgetSettingsStore {
    private const val PREFS = "mollylesson_widget_settings_v1"

    fun read(context: Context): WidgetSettings {
        val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val palette = runCatching {
            WidgetPalette.valueOf(preferences.getString("palette", null) ?: WidgetPalette.LAVENDER.name)
        }.getOrDefault(WidgetPalette.LAVENDER)
        return WidgetSettings(
            palette = palette,
            showRoom = preferences.getBoolean("show_room", true),
            showTeacher = preferences.getBoolean("show_teacher", false),
        )
    }

    fun write(context: Context, settings: WidgetSettings) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString("palette", settings.palette.name)
            putBoolean("show_room", settings.showRoom)
            putBoolean("show_teacher", settings.showTeacher)
        }
    }
}
