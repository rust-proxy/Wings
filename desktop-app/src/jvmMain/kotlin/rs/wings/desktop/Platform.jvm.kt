package rs.wings.desktop

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.getSystemResourceEnvironment
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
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
