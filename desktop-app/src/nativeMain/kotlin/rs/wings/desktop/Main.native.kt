package rs.wings.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.rememberWindowState
import com.compose.sdl.AppWindowIcon
import com.compose.sdl.GpuMode
import com.compose.sdl.Window
import com.compose.sdl.nativeComposeApp
import com.compose.sdl.showOpenFileDialog
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.time.TimeSource

internal const val MIN_WIDTH = 530
internal const val MIN_HEIGHT = 390

internal class NativeWindowPreferences(
	private val prefs: DesktopPreferences,
) {
	var size =
		DpSize(
			prefs.getInt("width", 960).coerceAtLeast(MIN_WIDTH).dp,
			prefs.getInt("height", 640).coerceAtLeast(MIN_HEIGHT).dp,
		)
	val placement = if (prefs.getBoolean("maximized", false)) WindowPlacement.Maximized else WindowPlacement.Floating

	fun save(current: WindowPlacement) {
		prefs.putInt("width", maxOf(MIN_WIDTH, size.width.value.roundToInt()))
		prefs.putInt("height", maxOf(MIN_HEIGHT, size.height.value.roundToInt()))
		prefs.putBoolean("maximized", current == WindowPlacement.Maximized)
	}
}

fun main() {
	val startMark = TimeSource.Monotonic.markNow()
	val benchLog = envVar("WINGS_BENCH_FIRST_FRAME") == "1"
	val benchExitFrames = envVar("WINGS_BENCH_EXIT_FRAMES")?.toIntOrNull()
	var loggedFirstFrame = false

	nativeComposeApp {
		val scope = rememberCoroutineScope()
		val dataDir = remember { joinPath(userHomeDirectory(), ".wings", "desktop") }
		val prefs = remember { JsonDesktopPreferences(joinPath(dataDir, "preferences.json")) }
		val appearance = remember { Appearance(prefs) }
		val ctl = remember { CtlClient(::resolveNativeCorePath) }
		val session =
			remember {
				DesktopSession(
					scope = scope,
					core = NativeDesktopCoreRunner(ctl),
					service = NativeTunGateway(ctl),
				)
			}
		val profiles =
			remember {
				DesktopProfiles(
					scope = scope,
					store = ProfileStore(dataDir, prefs.getStringOrNull("profile"), NativeProfileBackend(ctl)),
				)
			}
		val bounds = remember { NativeWindowPreferences(prefs) }
		val windowState = rememberWindowState(placement = bounds.placement, size = bounds.size)
		LaunchedEffect(windowState) {
			snapshotFlow { windowState.size.takeIf { windowState.placement == WindowPlacement.Floating && !windowState.isMinimized } }
				.collect { if (it != null) bounds.size = it }
		}
		LaunchedEffect(session) { session.observe() }
		val closeWindow: () -> Unit = {
			scope.launch {
				bounds.save(windowState.placement)
				session.closeWindow()
				ctl.close()
				exitApplication()
			}
		}
		val onFrameCallback: ((com.compose.sdl.RenderBackend, Int) -> Boolean)? =
			if (benchLog || benchExitFrames != null) {
				{ _, frameIndex ->
					if (benchLog && !loggedFirstFrame) {
						loggedFirstFrame = true
						println("WINGS_FIRST_FRAME_MS=${startMark.elapsedNow().inWholeMilliseconds}")
					}
					if (benchExitFrames != null && frameIndex + 1 >= benchExitFrames) {
						ctl.close()
						exitApplication()
						false
					} else {
						true
					}
				}
			} else {
				null
			}
		var hitTest by remember { mutableStateOf(windowHitTest) }
		Window(
			onCloseRequest = closeWindow,
			title = "Wings",
			state = windowState,
			gpu = if (appearance.gpuRenderingAtStartup) GpuMode.Auto else GpuMode.CpuRaster,
			undecorated = hitTest != null,
			icon = AppWindowIcon(light = listOf("icon/wings.rgba")),
			onFrame = onFrameCallback,
		) {
			if (benchLog) {
				LaunchedEffect(window) { println("WINGS_RENDERER=${window.rendererName}") }
			}
			val dark =
				when (appearance.theme) {
					"light" -> false
					"dark" -> true
					else -> isSystemInDarkTheme()
				}
			MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
				Surface(Modifier.fillMaxSize()) {
					Column {
						hitTest?.let { NativeTitleBar(window, it, closeWindow, onUnsupported = { hitTest = null }) }
						val density = LocalDensity.current
						CompositionLocalProvider(LocalDensity provides Density(density.density * appearance.scale / 100f, density.fontScale)) {
							DesktopApp(
								session = session,
								profiles = profiles,
								appearance = appearance,
								prefs = prefs,
								visible = !windowState.isMinimized,
								gpuAccelerated = window.gpuMode.isGpuAccelerated,
								onChooseFile = { _, onSelected ->
									showOpenFileDialog { selected ->
										if (selected != null) onSelected(selected)
									}
								},
							)
						}
					}
				}
			}
		}
	}
}
