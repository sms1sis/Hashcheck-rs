package app.hashcheck

import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeSettings.load(this)
        enableEdgeToEdge()
        setContent {
            HashCheckerTheme {
                HashScreen()
            }
        }
    }
}

@Composable
fun HashCheckerTheme(content: @Composable () -> Unit) {
    val mode = ThemeSettings.mode
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark, ThemeMode.Amoled -> true
    }
    val context = LocalContext.current
    val base = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    val colors = if (mode == ThemeMode.Amoled) base.toAmoled() else base

    // The status and navigation bar icons must contrast with the chosen theme,
    // which may differ from the phone's own light/dark setting. The window
    // background is the first thing drawn at start-up, so it follows too.
    val activity = context as? ComponentActivity
    DisposableEffect(activity, dark, colors.background) {
        activity?.let {
            val style = if (dark) {
                SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            } else {
                SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
            }
            it.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            it.window.setBackgroundDrawable(ColorDrawable(colors.background.toArgb()))
        }
        onDispose {}
    }

    MaterialTheme(colorScheme = colors, content = content)
}

/**
 * Pure black page and top surfaces, so OLED pixels are switched off. The card
 * and container layers stay a hair lighter so they remain visible on black.
 */
private fun ColorScheme.toAmoled(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0B0B0B),
    surfaceContainer = Color(0xFF121212),
    surfaceContainerHigh = Color(0xFF191919),
    surfaceContainerHighest = Color(0xFF202020),
    surfaceBright = Color(0xFF2A2A2A),
)
