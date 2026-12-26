@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package rs.wings.desktop

import androidx.compose.ui.graphics.Color
import platform.AppKit.NSColor
import platform.AppKit.NSColorSpace
import platform.Foundation.NSBundle
import platform.posix.mkdir

internal actual val windowHitTest: WindowHitTest? = null

internal actual fun posixMkdir(path: String) {
	mkdir(path, 0x1c0u.toUShort())
}

internal actual fun currentExecutablePath(): String? = NSBundle.mainBundle.executablePath

internal actual suspend fun systemAccentColor(): Color? {
	val color = NSColor.controlAccentColor.colorUsingColorSpace(NSColorSpace.sRGBColorSpace) ?: return null
	return Color(color.redComponent.toFloat(), color.greenComponent.toFloat(), color.blueComponent.toFloat())
}
