package rs.wings.desktop

import com.compose.sdl.GpuMode
import com.compose.sdl.Sdl3Backend
import com.compose.sdl.createRenderBackend
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OpenGLTest {
	@Test
	fun skiaCanUseTheCurrentSdlContext() {
		val sdl = Sdl3Backend(width = 64, height = 64, gpuMode = GpuMode.OpenGL, visible = false)
		try {
			// A headless runner may have no display. Once SDL has GL, Skia must work without CPU fallback.
			if (!sdl.init()) {
				println("Skipping OpenGL check because SDL could not create a context")
				return
			}
			sdl.updateWindowSize()
			val renderer = assertNotNull(createRenderBackend(sdl, GpuMode.OpenGL))
			try {
				assertTrue(renderer.ensureSize(sdl.pixelWidth, sdl.pixelHeight))
			} finally {
				renderer.destroy()
			}
		} finally {
			sdl.destroy()
		}
	}
}
