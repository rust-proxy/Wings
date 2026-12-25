@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package rs.wings.desktop

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.posix.mkdir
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
