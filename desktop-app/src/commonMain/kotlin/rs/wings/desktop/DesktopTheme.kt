package rs.wings.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalWindowInfo
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.SchemeTonalSpot
import rs.wings.theme.CatppuccinFlavor

internal enum class DesktopPalette(
	val title: String,
) {
	MATERIAL_YOU("Material You"),
	CATPPUCCIN("Catppuccin"),
	;

	companion object {
		fun fromSetting(value: String?): DesktopPalette = entries.find { it.name == value } ?: MATERIAL_YOU
	}
}

internal val wingsPurple = Color(0xFF604AB6)

internal expect suspend fun systemAccentColor(): Color?

@Composable
internal fun DesktopTheme(
	appearance: Appearance,
	content: @Composable () -> Unit,
) {
	val focused = LocalWindowInfo.current.isWindowFocused
	LaunchedEffect(appearance, focused) {
		if (focused) appearance.refreshAccent()
	}
	MaterialTheme(colorScheme = appearance.colors(appearance.palette), content = content)
}

@Composable
internal fun Appearance.colors(option: DesktopPalette): ColorScheme {
	val dark =
		when (theme) {
			"light" -> false
			"dark" -> true
			else -> isSystemInDarkTheme()
		}
	return remember(option, dark, accent, darkFlavor) { desktopColors(option, dark, accent, darkFlavor) }
}

internal fun desktopColors(
	palette: DesktopPalette,
	dark: Boolean,
	accent: Color,
	darkFlavor: CatppuccinFlavor = CatppuccinFlavor.MOCHA,
): ColorScheme {
	if (palette == DesktopPalette.CATPPUCCIN) return darkFlavor.forMode(dark).colors
	val scheme = SchemeTonalSpot(Hct.fromInt(accent.toArgb()), dark, 0.0)
	return ColorScheme(
		primary = Color(scheme.primary),
		onPrimary = Color(scheme.onPrimary),
		primaryContainer = Color(scheme.primaryContainer),
		onPrimaryContainer = Color(scheme.onPrimaryContainer),
		inversePrimary = Color(scheme.inversePrimary),
		secondary = Color(scheme.secondary),
		onSecondary = Color(scheme.onSecondary),
		secondaryContainer = Color(scheme.secondaryContainer),
		onSecondaryContainer = Color(scheme.onSecondaryContainer),
		tertiary = Color(scheme.tertiary),
		onTertiary = Color(scheme.onTertiary),
		tertiaryContainer = Color(scheme.tertiaryContainer),
		onTertiaryContainer = Color(scheme.onTertiaryContainer),
		background = Color(scheme.background),
		onBackground = Color(scheme.onBackground),
		surface = Color(scheme.surface),
		onSurface = Color(scheme.onSurface),
		surfaceVariant = Color(scheme.surfaceVariant),
		onSurfaceVariant = Color(scheme.onSurfaceVariant),
		surfaceTint = Color(scheme.surfaceTint),
		inverseSurface = Color(scheme.inverseSurface),
		inverseOnSurface = Color(scheme.inverseOnSurface),
		error = Color(scheme.error),
		onError = Color(scheme.onError),
		errorContainer = Color(scheme.errorContainer),
		onErrorContainer = Color(scheme.onErrorContainer),
		outline = Color(scheme.outline),
		outlineVariant = Color(scheme.outlineVariant),
		scrim = Color(scheme.scrim),
		surfaceBright = Color(scheme.surfaceBright),
		surfaceDim = Color(scheme.surfaceDim),
		surfaceContainer = Color(scheme.surfaceContainer),
		surfaceContainerHigh = Color(scheme.surfaceContainerHigh),
		surfaceContainerHighest = Color(scheme.surfaceContainerHighest),
		surfaceContainerLow = Color(scheme.surfaceContainerLow),
		surfaceContainerLowest = Color(scheme.surfaceContainerLowest),
		primaryFixed = Color(scheme.primaryFixed),
		primaryFixedDim = Color(scheme.primaryFixedDim),
		onPrimaryFixed = Color(scheme.onPrimaryFixed),
		onPrimaryFixedVariant = Color(scheme.onPrimaryFixedVariant),
		secondaryFixed = Color(scheme.secondaryFixed),
		secondaryFixedDim = Color(scheme.secondaryFixedDim),
		onSecondaryFixed = Color(scheme.onSecondaryFixed),
		onSecondaryFixedVariant = Color(scheme.onSecondaryFixedVariant),
		tertiaryFixed = Color(scheme.tertiaryFixed),
		tertiaryFixedDim = Color(scheme.tertiaryFixedDim),
		onTertiaryFixed = Color(scheme.onTertiaryFixed),
		onTertiaryFixedVariant = Color(scheme.onTertiaryFixedVariant),
	)
}
