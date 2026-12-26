package rs.wings.desktop

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.platformClipboard
import com.compose.sdl.res.preferredLocaleProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.MissingResourceException
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.getSystemResourceEnvironment
import kotlin.math.abs
import kotlin.math.round

internal interface CtlProcess : AutoCloseable {
	fun writeLine(line: String)

	fun readLine(): String?
}

internal expect fun formatLocalTimestamp(epochMillis: Long): String

internal expect fun envVar(name: String): String?

internal expect fun userHomeDirectory(): String

internal expect fun currentExecutablePath(): String?

internal expect fun nativeCoreExecutableName(): String

internal expect fun pathSeparator(): Char

internal expect fun isFilePresent(path: String): Boolean

internal expect fun readTextFile(path: String): String?

internal expect fun writeTextFileAtomic(
	path: String,
	content: String,
)

internal expect fun spawnCtlProcess(executablePath: String): CtlProcess

internal actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

internal actual fun copyToClipboard(text: String) {
	runBlocking {
		platformClipboard().setClipEntry(ClipEntry.withPlainText(text))
	}
}

internal actual fun formatTimestamp(epochMillis: Long): String = formatLocalTimestamp(epochMillis)

internal actual fun formatByteQuantity(value: Double): String {
	if (!value.isFinite()) return value.toString()
	val tenths = round(value * 10.0).toLong()
	val whole = tenths / 10L
	val frac = abs(tenths % 10L)
	return if (frac == 0L) "$whole" else "$whole.$frac"
}

internal actual fun parentDirectory(path: String): String? {
	val trimmed =
		path.trimEnd { ch ->
			(ch == '/' || ch == '\\') && path.length > 1
		}
	val index = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
	return when {
		index < 0 -> null
		index == 0 -> trimmed.substring(0, 1)
		else -> trimmed.substring(0, index)
	}
}

internal actual fun loadLocalizedStrings(
	language: String,
	resources: Map<String, StringResource>,
): Map<String, String> {
	val savedProvider = preferredLocaleProvider
	val environment =
		try {
			when (language) {
				"zh" -> {
					preferredLocaleProvider = { "zh" to "" }
					getSystemResourceEnvironment()
				}
				"en" -> {
					preferredLocaleProvider = { "" to "" }
					getSystemResourceEnvironment()
				}
				else -> getSystemResourceEnvironment()
			}
		} finally {
			preferredLocaleProvider = savedProvider
		}
	return runBlocking {
		try {
			resources.mapValues { (_, resource) -> getString(environment, resource) }
		} catch (_: MissingResourceException) {
			resources.keys.associateWith { it }
		}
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

internal fun joinPath(vararg segments: String): String {
	val sep = pathSeparator()
	return buildString {
		for (segment in segments) {
			if (segment.isEmpty()) continue
			if (isNotEmpty() && last() != '/' && last() != '\\' && segment.first() != '/' && segment.first() != '\\') {
				append(sep)
			}
			append(segment)
		}
	}
}

internal fun fileNameOf(path: String): String {
	val trimmed = path.trimEnd('/', '\\')
	val index = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
	return if (index < 0) trimmed else trimmed.substring(index + 1)
}
