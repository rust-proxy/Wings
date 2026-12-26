package rs.wings.desktop

import androidx.compose.ui.graphics.Color

// The portal supplies three sRGB channels in [0, 1]. A negative triple means no preference.
internal const val PORTAL_ACCENT_COMMAND =
	"gdbus call --session --timeout 1 --dest org.freedesktop.portal.Desktop " +
		"--object-path /org/freedesktop/portal/desktop --method org.freedesktop.portal.Settings.ReadOne " +
		"org.freedesktop.appearance accent-color"

internal fun parsePortalAccent(reply: String): Color? {
	val components = reply.substringAfter("<(", "").substringBefore(")>", "").split(',')
	if (components.size != 3) return null
	val rgb = components.map { it.trim().toFloatOrNull()?.takeIf { value -> value in 0f..1f } ?: return null }
	return Color(rgb[0], rgb[1], rgb[2])
}
