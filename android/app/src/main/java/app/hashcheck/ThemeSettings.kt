package app.hashcheck

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Which colours the app uses. [System] follows the phone's light/dark setting. */
enum class ThemeMode(val label: String) {
    System("System default"),
    Light("Light"),
    Dark("Dark"),
    Amoled("AMOLED black"),
}

/** The chosen [ThemeMode], kept in SharedPreferences so it survives restarts. */
object ThemeSettings {
    private const val PREFS = "settings"
    private const val KEY_THEME = "theme"

    /** Observable by Compose: changing it recolours the UI at once. */
    var mode by mutableStateOf(ThemeMode.System)
        private set

    /** Read the saved choice. Call once, before the first frame. */
    fun load(context: Context) {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_THEME, null)
        mode = ThemeMode.entries.firstOrNull { it.name == saved } ?: ThemeMode.System
    }

    fun set(context: Context, newMode: ThemeMode) {
        mode = newMode
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, newMode.name)
            .apply()
    }
}
