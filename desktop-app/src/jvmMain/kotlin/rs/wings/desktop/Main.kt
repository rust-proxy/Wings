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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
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
import java.util.prefs.Preferences
import javax.imageio.ImageIO
import kotlin.math.roundToInt

private const val MIN_WIDTH = 530
private const val MIN_HEIGHT = 390

internal class WindowPreferences(
	private val prefs: DesktopPreferences,
) {
	constructor(prefs: Preferences) : this(JvmDesktopPreferences(prefs))

	var size = DpSize(prefs.getInt("width", 960).coerceAtLeast(MIN_WIDTH).dp, prefs.getInt("height", 640).coerceAtLeast(MIN_HEIGHT).dp)
	val placement = if (prefs.getBoolean("maximized", false)) WindowPlacement.Maximized else WindowPlacement.Floating

	fun save(current: WindowPlacement) {
		prefs.putInt("width", maxOf(MIN_WIDTH, size.width.value.roundToInt()))
		prefs.putInt("height", maxOf(MIN_HEIGHT, size.height.value.roundToInt()))
		prefs.putBoolean("maximized", current == WindowPlacement.Maximized)
	}
}

fun main() =
	application {
		val scope = rememberCoroutineScope()
		val session = remember { DesktopSession(scope) }
		val prefs = remember { JvmDesktopPreferences(Preferences.userNodeForPackage(DesktopCore::class.java)) }
		val appearance = remember { Appearance(prefs) }
		val profiles =
			remember {
				DesktopProfiles(scope, ProfileStore(File(System.getProperty("user.home"), ".wings/desktop"), prefs.getStringOrNull("profile")))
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
			val dark =
				when (appearance.theme) {
					"light" -> false
					"dark" -> true
					else -> isSystemInDarkTheme()
				}
			MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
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
