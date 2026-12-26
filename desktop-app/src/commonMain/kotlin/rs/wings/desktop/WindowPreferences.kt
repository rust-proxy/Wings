package rs.wings.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

internal const val MIN_WIDTH = 530
internal const val MIN_HEIGHT = 390

internal class WindowPreferences(
	private val prefs: DesktopPreferences,
) {
	var size =
		DpSize(
			prefs.getInt("width", 960).coerceAtLeast(MIN_WIDTH).dp,
			prefs.getInt("height", 640).coerceAtLeast(MIN_HEIGHT).dp,
		)
	private var savedSize = size
	var placement = if (prefs.getBoolean("maximized", false)) WindowPlacement.Maximized else WindowPlacement.Floating
		private set

	fun save(current: WindowPlacement) {
		if (size == savedSize && current == placement) return
		prefs.edit {
			if (size != savedSize) {
				put("width", maxOf(MIN_WIDTH, size.width.value.roundToInt()))
				put("height", maxOf(MIN_HEIGHT, size.height.value.roundToInt()))
			}
			if (current != placement) put("maximized", current == WindowPlacement.Maximized)
		}
		savedSize = size
		placement = current
	}
}
