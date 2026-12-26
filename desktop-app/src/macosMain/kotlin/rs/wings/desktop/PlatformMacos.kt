@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package rs.wings.desktop

import platform.Foundation.NSBundle
import platform.posix.mkdir

internal actual val windowHitTest: WindowHitTest? = null

internal actual fun posixMkdir(path: String) {
	mkdir(path, 0x1c0u.toUShort())
}

internal actual fun currentExecutablePath(): String? = NSBundle.mainBundle.executablePath
