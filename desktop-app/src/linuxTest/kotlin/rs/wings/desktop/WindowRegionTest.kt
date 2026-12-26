@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package rs.wings.desktop

import sdl3.SDL_HitTestResult
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowRegionTest {
	@Test
	fun onlyTitleOutsideTheButtonsDrags() {
		assertEquals(SDL_HitTestResult.SDL_HITTEST_DRAGGABLE, windowRegion(827, 35, 960, 640, false))
		for (x in listOf(828, 850, 894, 938)) {
			assertEquals(SDL_HitTestResult.SDL_HITTEST_NORMAL, windowRegion(x, 18, 960, 640, false))
		}
		assertEquals(SDL_HitTestResult.SDL_HITTEST_NORMAL, windowRegion(100, 36, 960, 640, false))
		assertEquals(SDL_HitTestResult.SDL_HITTEST_NORMAL, windowRegion(420, 18, 530, 390, false))
	}

	@Test
	fun cornersWinOverEdgesAndTitle() {
		val expected =
			listOf(
				SDL_HitTestResult.SDL_HITTEST_RESIZE_TOPLEFT,
				SDL_HitTestResult.SDL_HITTEST_RESIZE_TOP,
				SDL_HitTestResult.SDL_HITTEST_RESIZE_TOPRIGHT,
				SDL_HitTestResult.SDL_HITTEST_RESIZE_LEFT,
				SDL_HitTestResult.SDL_HITTEST_NORMAL,
				SDL_HitTestResult.SDL_HITTEST_RESIZE_RIGHT,
				SDL_HitTestResult.SDL_HITTEST_RESIZE_BOTTOMLEFT,
				SDL_HitTestResult.SDL_HITTEST_RESIZE_BOTTOM,
				SDL_HitTestResult.SDL_HITTEST_RESIZE_BOTTOMRIGHT,
			)
		val actual = listOf(0, 320, 639).flatMap { y -> listOf(0, 480, 959).map { x -> windowRegion(x, y, 960, 640, false) } }
		assertEquals(expected, actual)
	}

	@Test
	fun maximizedWindowHasNoResizeHandles() {
		assertEquals(SDL_HitTestResult.SDL_HITTEST_DRAGGABLE, windowRegion(0, 0, 960, 640, true))
		assertEquals(SDL_HitTestResult.SDL_HITTEST_NORMAL, windowRegion(959, 0, 960, 640, true))
		assertEquals(SDL_HitTestResult.SDL_HITTEST_NORMAL, windowRegion(959, 639, 960, 640, true))
	}
}
