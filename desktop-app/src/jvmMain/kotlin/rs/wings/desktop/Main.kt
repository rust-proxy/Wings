package rs.wings.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.jetbrains.JBR
import kotlinx.coroutines.launch
import rs.wings.desktop.resources.Res
import java.awt.Dimension
import java.awt.FileDialog
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO

fun main() =
	application {
		val scope = rememberCoroutineScope()
		val session = remember { DesktopSession(scope) }
		val dataDir = remember { File(System.getProperty("user.home"), ".wings/desktop") }
		val prefs = remember { openDesktopPreferences(dataDir) }
		val appearance = remember { Appearance(prefs) }
		val profiles =
			remember {
				DesktopProfiles(scope, ProfileStore(dataDir, prefs.getStringOrNull("profile")))
			}
		val bounds = remember { WindowPreferences(prefs) }
		val windowState = rememberWindowState(placement = bounds.placement, size = bounds.size)
		LaunchedEffect(windowState) {
			snapshotFlow { windowState.size.takeIf { windowState.placement == WindowPlacement.Floating && !windowState.isMinimized } }
				.collect { if (it != null) bounds.size = it }
		}
		val decorations = remember { JBR.getWindowDecorations() }
		LaunchedEffect(session) { session.observe() }
		val closeWindow: () -> Unit = {
			scope.launch {
				bounds.save(windowState.placement)
				session.closeWindow()
				exitApplication()
			}
		}
		Window(
			onCloseRequest = closeWindow,
			title = "Wings",
			state = windowState,
			undecorated = decorations == null,
		) {
			window.minimumSize = Dimension(MIN_WIDTH, MIN_HEIGHT)
			LaunchedEffect(window) {
				val bytes = Res.readBytes("files/wings.png")
				window.iconImage = ImageIO.read(ByteArrayInputStream(bytes))
			}
			DesktopTheme(appearance) {
				Surface(Modifier.fillMaxSize()) {
					Column {
						if (decorations != null) {
							NativeTitleBar(window, decorations)
						} else {
							ComposeTitleBar(windowState, closeWindow)
						}
						val density = LocalDensity.current
						CompositionLocalProvider(LocalDensity provides Density(density.density * appearance.scale / 100f, density.fontScale)) {
							DesktopApp(
								session = session,
								profiles = profiles,
								appearance = appearance,
								prefs = prefs,
								visible = !windowState.isMinimized,
								onChooseFile = { initialDirectory, onSelected ->
									val dialog = FileDialog(window, label("choose"), FileDialog.LOAD)
									try {
										dialog.directory = initialDirectory
										dialog.isVisible = true
										dialog.files.firstOrNull()?.let { onSelected(it.absolutePath) }
									} finally {
										dialog.dispose()
									}
								},
							)
						}
					}
				}
			}
		}
	}
