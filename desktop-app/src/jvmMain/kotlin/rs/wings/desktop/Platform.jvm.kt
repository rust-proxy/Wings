package rs.wings.desktop

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.getSystemResourceEnvironment
import java.awt.SystemColor
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.prefs.Preferences

internal class JvmDesktopPreferences(
	private val prefs: Preferences,
) : DesktopPreferences {
	override fun getString(
		key: String,
		default: String,
	): String = prefs.get(key, default)

	override fun getStringOrNull(key: String): String? = prefs.get(key, null)

	override fun putString(
		key: String,
		value: String,
	) = prefs.put(key, value)

	override fun getInt(
		key: String,
		default: Int,
	): Int = prefs.getInt(key, default)

	override fun putInt(
		key: String,
		value: Int,
	) = prefs.putInt(key, value)

	override fun getBoolean(
		key: String,
		default: Boolean,
	): Boolean = prefs.getBoolean(key, default)

	override fun putBoolean(
		key: String,
		value: Boolean,
	) = prefs.putBoolean(key, value)
}

internal actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

internal actual fun copyToClipboard(text: String) {
	Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
}

internal actual fun formatTimestamp(epochMillis: Long): String = DateFormat.getDateTimeInstance().format(Date(epochMillis))

internal actual fun formatByteQuantity(value: Double): String =
	NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(value)

internal actual fun parentDirectory(path: String): String? = File(path).parent

private val environmentLock = Any()

private fun resourceEnvironmentFor(locale: Locale): ResourceEnvironment =
	synchronized(environmentLock) {
		val previous = Locale.getDefault()
		try {
			Locale.setDefault(locale)
			getSystemResourceEnvironment()
		} finally {
			Locale.setDefault(previous)
		}
	}

internal actual fun loadLocalizedStrings(
	language: String,
	resources: Map<String, StringResource>,
): Map<String, String> {
	val environment =
		when (language) {
			"zh" -> resourceEnvironmentFor(Locale.CHINESE)
			"en" -> resourceEnvironmentFor(Locale.ROOT)
			else -> getSystemResourceEnvironment()
		}
	return runBlocking {
		resources.mapValues { (_, resource) -> getString(environment, resource) }
	}
}

@Composable
internal actual fun PlatformVerticalScrollbar(
	state: ScrollState,
	modifier: Modifier,
) {
	VerticalScrollbar(rememberScrollbarAdapter(state), modifier)
}

@Composable
internal actual fun PlatformVerticalScrollbar(
	state: LazyListState,
	modifier: Modifier,
) {
	VerticalScrollbar(rememberScrollbarAdapter(state), modifier)
}

@Composable
internal actual fun PlatformVerticalScrollbar(
	state: LazyGridState,
	modifier: Modifier,
) {
	VerticalScrollbar(rememberScrollbarAdapter(state), modifier)
}

internal actual suspend fun systemAccentColor(): Color? {
	val os = System.getProperty("os.name")
	if (os.startsWith("Mac")) return Color(SystemColor.textHighlight.rgb)
	if (os.startsWith("Windows")) {
		val color = Toolkit.getDefaultToolkit().getDesktopProperty("win.dwm.colorizationColor") as? java.awt.Color
		return color?.let { Color(it.rgb).copy(alpha = 1f) }
	}
	if (!os.startsWith("Linux")) return null
	return withContext(ioDispatcher) {
		try {
			val process = ProcessBuilder(PORTAL_ACCENT_COMMAND.split(' ')).redirectError(ProcessBuilder.Redirect.DISCARD).start()
			try {
				if (!process.waitFor(2, TimeUnit.SECONDS) || process.exitValue() != 0) return@withContext null
				process.inputStream.bufferedReader().use { it.readLine()?.let(::parsePortalAccent) }
			} finally {
				if (process.isAlive) process.destroyForcibly()
			}
		} catch (_: IOException) {
			null
		}
	}
}
