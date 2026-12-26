package rs.wings.android.theme

import android.content.SharedPreferences
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import rs.wings.android.R

internal const val THEME_KEY = "color_theme"

internal enum class AppTheme(
	val label: Int,
) {
	MATERIAL_YOU(R.string.theme_material_you),
	CATPPUCCIN(R.string.theme_catppuccin),
	;

	companion object {
		fun fromSetting(value: String?): AppTheme = entries.find { it.name == value } ?: MATERIAL_YOU
	}
}

internal fun SharedPreferences.appTheme() = AppTheme.fromSetting(getString(THEME_KEY, null))

// Catppuccin Latte and Mocha, https://catppuccin.com/palette/
internal val Latte =
	lightColorScheme(
		primary = Color(0xFF8839EF),
		onPrimary = Color.White,
		primaryContainer = Color(0xFFEADDFD),
		onPrimaryContainer = Color(0xFF4C207F),
		secondary = Color(0xFF525F90),
		onSecondary = Color.White,
		secondaryContainer = Color(0xFFDBE3FF),
		onSecondaryContainer = Color(0xFF3D4777),
		tertiary = Color(0xFF087572),
		onTertiary = Color.White,
		tertiaryContainer = Color(0xFFD0F1ED),
		onTertiaryContainer = Color(0xFF175654),
		error = Color(0xFFD20F39),
		background = Color(0xFFEFF1F5),
		onBackground = Color(0xFF4C4F69),
		surface = Color(0xFFEFF1F5),
		onSurface = Color(0xFF4C4F69),
		surfaceVariant = Color(0xFFE6E9EF),
		onSurfaceVariant = Color(0xFF5C5F77),
		outline = Color(0xFF7C7F93),
		outlineVariant = Color(0xFFCCD0DA),
		surfaceContainerLowest = Color.White,
		surfaceContainerLow = Color(0xFFF8F9FC),
		surfaceContainer = Color(0xFFFCFCFE),
		surfaceContainerHigh = Color(0xFFE6E9EF),
		surfaceContainerHighest = Color(0xFFDCE0E8),
		inverseSurface = Color(0xFF4C4F69),
		inverseOnSurface = Color(0xFFEFF1F5),
		inversePrimary = Color(0xFFCBA6F7),
	)

internal val Mocha =
	darkColorScheme(
		primary = Color(0xFFCBA6F7),
		onPrimary = Color(0xFF1E1E2E),
		primaryContainer = Color(0xFF49365E),
		onPrimaryContainer = Color(0xFFEBD9FF),
		secondary = Color(0xFFB4BEFE),
		onSecondary = Color(0xFF1E1E2E),
		secondaryContainer = Color(0xFF394164),
		onSecondaryContainer = Color(0xFFCDD6F4),
		tertiary = Color(0xFF94E2D5),
		onTertiary = Color(0xFF1E1E2E),
		tertiaryContainer = Color(0xFF23464B),
		onTertiaryContainer = Color(0xFF94E2D5),
		error = Color(0xFFF38BA8),
		background = Color(0xFF181825),
		onBackground = Color(0xFFCDD6F4),
		surface = Color(0xFF181825),
		onSurface = Color(0xFFCDD6F4),
		surfaceVariant = Color(0xFF313244),
		onSurfaceVariant = Color(0xFFBAC2DE),
		outline = Color(0xFF9399B2),
		outlineVariant = Color(0xFF45475A),
		surfaceContainerLowest = Color(0xFF11111B),
		surfaceContainerLow = Color(0xFF1E1E2E),
		surfaceContainer = Color(0xFF242437),
		surfaceContainerHigh = Color(0xFF313244),
		surfaceContainerHighest = Color(0xFF45475A),
		inverseSurface = Color(0xFFCDD6F4),
		inverseOnSurface = Color(0xFF1E1E2E),
		inversePrimary = Color(0xFF8839EF),
	)
