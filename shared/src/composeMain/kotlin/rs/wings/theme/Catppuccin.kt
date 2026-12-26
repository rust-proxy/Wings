package rs.wings.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

// Catppuccin palette roles from https://catppuccin.com/palette/
private val Latte =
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

private val Frappe =
	darkFlavor(
		mauve = Color(0xFFCA9EE6),
		lavender = Color(0xFFBABBF1),
		teal = Color(0xFF81C8BE),
		red = Color(0xFFE78284),
		text = Color(0xFFC6D0F5),
		subtext1 = Color(0xFFB5BFE2),
		overlay2 = Color(0xFF949CBB),
		surface1 = Color(0xFF51576D),
		surface0 = Color(0xFF414559),
		base = Color(0xFF303446),
		mantle = Color(0xFF292C3C),
		crust = Color(0xFF232634),
		container = Color(0xFF313548),
		primaryContainer = Color(0xFF563E65),
		onPrimaryContainer = Color(0xFFF1D9FF),
		secondaryContainer = Color(0xFF43496A),
		tertiaryContainer = Color(0xFF2D4D50),
	)

private val Macchiato =
	darkFlavor(
		mauve = Color(0xFFC6A0F6),
		lavender = Color(0xFFB7BDF8),
		teal = Color(0xFF8BD5CA),
		red = Color(0xFFED8796),
		text = Color(0xFFCAD3F5),
		subtext1 = Color(0xFFB8C0E0),
		overlay2 = Color(0xFF939AB7),
		surface1 = Color(0xFF494D64),
		surface0 = Color(0xFF363A4F),
		base = Color(0xFF24273A),
		mantle = Color(0xFF1E2030),
		crust = Color(0xFF181926),
		container = Color(0xFF2A2D41),
		primaryContainer = Color(0xFF4F3965),
		onPrimaryContainer = Color(0xFFECD9FF),
		secondaryContainer = Color(0xFF3D4467),
		tertiaryContainer = Color(0xFF29494F),
	)

private val Mocha =
	darkFlavor(
		mauve = Color(0xFFCBA6F7),
		lavender = Color(0xFFB4BEFE),
		teal = Color(0xFF94E2D5),
		red = Color(0xFFF38BA8),
		text = Color(0xFFCDD6F4),
		subtext1 = Color(0xFFBAC2DE),
		overlay2 = Color(0xFF9399B2),
		surface1 = Color(0xFF45475A),
		surface0 = Color(0xFF313244),
		base = Color(0xFF1E1E2E),
		mantle = Color(0xFF181825),
		crust = Color(0xFF11111B),
		container = Color(0xFF242437),
		primaryContainer = Color(0xFF49365E),
		onPrimaryContainer = Color(0xFFEBD9FF),
		secondaryContainer = Color(0xFF394164),
		tertiaryContainer = Color(0xFF23464B),
	)

private fun darkFlavor(
	mauve: Color,
	lavender: Color,
	teal: Color,
	red: Color,
	text: Color,
	subtext1: Color,
	overlay2: Color,
	surface1: Color,
	surface0: Color,
	base: Color,
	mantle: Color,
	crust: Color,
	container: Color,
	primaryContainer: Color,
	onPrimaryContainer: Color,
	secondaryContainer: Color,
	tertiaryContainer: Color,
) = darkColorScheme(
	primary = mauve,
	onPrimary = base,
	primaryContainer = primaryContainer,
	onPrimaryContainer = onPrimaryContainer,
	secondary = lavender,
	onSecondary = base,
	secondaryContainer = secondaryContainer,
	onSecondaryContainer = text,
	tertiary = teal,
	onTertiary = base,
	tertiaryContainer = tertiaryContainer,
	onTertiaryContainer = teal,
	error = red,
	background = mantle,
	onBackground = text,
	surface = mantle,
	onSurface = text,
	surfaceVariant = surface0,
	onSurfaceVariant = subtext1,
	outline = overlay2,
	outlineVariant = surface1,
	surfaceContainerLowest = crust,
	surfaceContainerLow = base,
	surfaceContainer = container,
	surfaceContainerHigh = surface0,
	surfaceContainerHighest = surface1,
	inverseSurface = text,
	inverseOnSurface = base,
	inversePrimary = Latte.primary,
)

internal enum class CatppuccinFlavor(
	val title: String,
	val colors: ColorScheme,
) {
	LATTE("Latte", Latte),
	FRAPPE("Frappé", Frappe),
	MACCHIATO("Macchiato", Macchiato),
	MOCHA("Mocha", Mocha),
	;

	val dark: Boolean get() = this != LATTE

	fun forMode(darkMode: Boolean): CatppuccinFlavor = if (darkMode) this else LATTE

	companion object {
		fun darkFromSetting(value: String?): CatppuccinFlavor = entries.find { it.dark && it.name == value } ?: MOCHA
	}
}

@Composable
internal fun FlavorSwatch(
	flavor: CatppuccinFlavor,
	modifier: Modifier = Modifier,
) {
	Canvas(modifier.size(20.dp)) {
		val radius = size.minDimension / 2
		drawCircle(flavor.colors.surface)
		drawCircle(flavor.colors.primary, radius * 0.5f)
		drawCircle(flavor.colors.outline, radius - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
	}
}
