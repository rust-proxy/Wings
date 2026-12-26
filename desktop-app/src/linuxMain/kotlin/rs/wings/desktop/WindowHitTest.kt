@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package rs.wings.desktop

import cnames.structs.SDL_Window
import com.compose.sdl.ComposeNativeWindow
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.get
import kotlinx.cinterop.pin
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.staticCFunction
import sdl3.SDL_GetWindowFlags
import sdl3.SDL_GetWindowSize
import sdl3.SDL_HitTestResult
import sdl3.SDL_Point
import sdl3.SDL_SetWindowHitTest
import sdl3.SDL_SetWindowMinimumSize
import sdl3.SDL_WINDOW_FULLSCREEN
import sdl3.SDL_WINDOW_MAXIMIZED

internal actual val windowHitTest: WindowHitTest? = WindowHitTest(::installHitTest)

private fun installHitTest(window: ComposeNativeWindow): (() -> Unit)? {
	val handle = window.rawSdlHandles().window?.reinterpret<SDL_Window>() ?: return null
	// Reuse the size buffer for every pointer motion until the callback is detached.
	val size = IntArray(2).pin()
	if (!SDL_SetWindowHitTest(handle, staticCFunction(::hitTest), size.addressOf(0))) {
		size.unpin()
		return null
	}
	SDL_SetWindowMinimumSize(handle, MIN_WIDTH, MIN_HEIGHT)
	return {
		SDL_SetWindowHitTest(handle, null, null)
		size.unpin()
	}
}

private fun hitTest(
	window: CPointer<SDL_Window>?,
	point: CPointer<SDL_Point>?,
	data: COpaquePointer?,
): SDL_HitTestResult {
	if (window == null || point == null) return SDL_HitTestResult.SDL_HITTEST_NORMAL
	val flags = SDL_GetWindowFlags(window)
	if (flags and SDL_WINDOW_FULLSCREEN != 0uL) return SDL_HitTestResult.SDL_HITTEST_NORMAL
	val size = data?.reinterpret<IntVar>() ?: return SDL_HitTestResult.SDL_HITTEST_NORMAL
	if (!SDL_GetWindowSize(window, size, size + 1)) return SDL_HitTestResult.SDL_HITTEST_NORMAL
	return windowRegion(point.pointed.x, point.pointed.y, size[0], size[1], flags and SDL_WINDOW_MAXIMIZED != 0uL)
}

// SDL hit tests use logical window coordinates. The title bar is outside the app's UI scale.
internal fun windowRegion(
	x: Int,
	y: Int,
	width: Int,
	height: Int,
	maximized: Boolean,
): SDL_HitTestResult {
	if (x !in 0 until width || y !in 0 until height) return SDL_HitTestResult.SDL_HITTEST_NORMAL
	val edge = if (maximized) 0 else 6
	val left = x < edge
	val right = x >= width - edge
	val top = y < edge
	val bottom = y >= height - edge
	return when {
		top && left -> SDL_HitTestResult.SDL_HITTEST_RESIZE_TOPLEFT
		top && right -> SDL_HitTestResult.SDL_HITTEST_RESIZE_TOPRIGHT
		bottom && left -> SDL_HitTestResult.SDL_HITTEST_RESIZE_BOTTOMLEFT
		bottom && right -> SDL_HitTestResult.SDL_HITTEST_RESIZE_BOTTOMRIGHT
		top -> SDL_HitTestResult.SDL_HITTEST_RESIZE_TOP
		bottom -> SDL_HitTestResult.SDL_HITTEST_RESIZE_BOTTOM
		left -> SDL_HitTestResult.SDL_HITTEST_RESIZE_LEFT
		right -> SDL_HitTestResult.SDL_HITTEST_RESIZE_RIGHT
		y < titleBarHeight.value && x < width - captionButtonsWidth.value -> SDL_HitTestResult.SDL_HITTEST_DRAGGABLE
		else -> SDL_HitTestResult.SDL_HITTEST_NORMAL
	}
}
