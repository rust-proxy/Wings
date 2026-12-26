package rs.wings.android.theme

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import rs.wings.theme.CatppuccinFlavor

private val DarkColorScheme =
	darkColorScheme(
		primary = Purple80,
		secondary = PurpleGrey80,
		tertiary = Pink80,
	)

private val LightColorScheme =
	lightColorScheme(
		primary = Purple40,
		secondary = PurpleGrey40,
		tertiary = Pink40,
	)

@Composable
fun WingsTheme(
	darkTheme: Boolean = isSystemInDarkTheme(),
	// Dynamic color is available on Android 12+
	dynamicColor: Boolean = true,
	content: @Composable () -> Unit,
) {
	val context = LocalContext.current
	val prefs = remember(context) { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
	var theme by remember(prefs) { mutableStateOf(prefs.appTheme()) }
	var darkFlavor by remember(prefs) { mutableStateOf(prefs.darkFlavor()) }

	// Use state to make theme reactive to preference changes
	var darkModePreference by remember {
		mutableStateOf(prefs.getString("dark_mode", "SYSTEM") ?: "SYSTEM")
	}

	// Listen for preference changes
	DisposableEffect(prefs) {
		val listener =
			SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
				if (key == THEME_KEY) theme = prefs.appTheme()
				if (key == DARK_FLAVOR_KEY) darkFlavor = prefs.darkFlavor()
				if (key == "dark_mode") {
					darkModePreference = prefs.getString("dark_mode", "SYSTEM") ?: "SYSTEM"
				}
			}
		prefs.registerOnSharedPreferenceChangeListener(listener)

		onDispose {
			prefs.unregisterOnSharedPreferenceChangeListener(listener)
		}
	}

	// Determine if dark theme should be used based on user preference
	val useDarkTheme =
		when (darkModePreference) {
			"LIGHT" -> false
			"DARK" -> true
			else -> darkTheme // SYSTEM or default
		}

	MaterialTheme(
		colorScheme = themeColors(theme, useDarkTheme, darkFlavor, dynamicColor),
		typography = Typography,
		content = content,
	)
}

@Composable
internal fun themeColors(
	theme: AppTheme,
	dark: Boolean,
	darkFlavor: CatppuccinFlavor,
	dynamicColor: Boolean = true,
): ColorScheme {
	val context = LocalContext.current
	return when {
		theme == AppTheme.CATPPUCCIN -> darkFlavor.forMode(dark).colors
		dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
			if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
		}

		dark -> DarkColorScheme
		else -> LightColorScheme
	}
}
