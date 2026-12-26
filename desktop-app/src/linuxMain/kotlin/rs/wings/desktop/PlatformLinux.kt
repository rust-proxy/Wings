@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package rs.wings.desktop

import androidx.compose.ui.graphics.Color
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.withContext
import platform.posix.fgets
import platform.posix.mkdir
import platform.posix.pclose
import platform.posix.popen
import platform.posix.readlink

internal actual fun posixMkdir(path: String) {
	mkdir(path, 0x1c0u)
}

internal actual fun currentExecutablePath(): String? {
	val buf = ByteArray(4096)
	val len =
		buf.usePinned { pinned ->
			readlink("/proc/self/exe", pinned.addressOf(0), (buf.size - 1).toULong()).toInt()
		}
	return if (len > 0) buf.decodeToString(0, len) else null
}

internal actual suspend fun systemAccentColor(): Color? =
	withContext(ioDispatcher) {
		val stream = popen("$PORTAL_ACCENT_COMMAND 2>/dev/null", "re") ?: return@withContext null
		try {
			memScoped {
				val line = allocArray<ByteVar>(256)
				fgets(line, 256, stream)?.toKString()?.let(::parsePortalAccent)
			}
		} finally {
			pclose(stream)
		}
	}
