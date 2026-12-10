package rs.wings.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.jetbrains.JBR
import kotlinx.coroutines.launch
import java.awt.Dimension
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.util.prefs.Preferences
import javax.imageio.ImageIO

fun main() =
	application {
		val scope = rememberCoroutineScope()
		val session = remember { DesktopSession(scope) }
		val windowState = rememberWindowState(width = 960.dp, height = 640.dp)
		val decorations = remember { JBR.getWindowDecorations() }
		LaunchedEffect(session) { session.observe() }
		val closeWindow: () -> Unit = {
			scope.launch {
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
			window.minimumSize = Dimension(530, 390)
			LaunchedEffect(window) {
				window.iconImage = ImageIO.read(checkNotNull(DesktopPage::class.java.getResource("/wings.png")))
			}
			MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
				Surface(Modifier.fillMaxSize()) {
					Column {
						if (decorations != null) {
							NativeTitleBar(window, decorations)
						} else {
							ComposeTitleBar(windowState, closeWindow)
						}
						DesktopApp(window, session, visible = !windowState.isMinimized)
					}
				}
			}
		}
	}

@Composable
private fun DesktopApp(
	window: Frame,
	session: DesktopSession,
	visible: Boolean,
) {
	val prefs = remember { Preferences.userNodeForPackage(DesktopCore::class.java) }
	var profile by remember { mutableStateOf(prefs.get("profile", null)?.let(::File)) }
	var preferredTun by remember { mutableStateOf(prefs.getBoolean("tun", false)) }
	val state by session.state.collectAsState()
	val profileName = session.active?.name ?: profile?.name
	val tun = session.active != null || preferredTun
	LaunchedEffect(session.active?.id) {
		if (session.active != null) preferredTun = true
	}
	val editable = !session.busy && !state.running
	var page by rememberSaveable { mutableStateOf(DesktopPage.Overview) }
	val chooseFile: () -> Unit = {
		val dialog = FileDialog(window, label("choose"), FileDialog.LOAD)
		try {
			dialog.directory = profile?.parent
			dialog.isVisible = true
			dialog.files.firstOrNull()?.let {
				profile = it
				prefs.put("profile", it.absolutePath)
			}
		} finally {
			dialog.dispose()
		}
	}
	DesktopLayout(page, onNavigate = { page = it }, error = session.error) { landscape ->
		when (page) {
			DesktopPage.Overview ->
				OverviewPage(
					session = session.state,
					controller = session.controller,
					visible = visible,
					tun = tun,
					profileName = profileName,
					busy = session.busy,
					onPower = {
						if (state.running) {
							session.stop()
						} else {
							val file = profile
							if (file == null) chooseFile() else session.start(file, tun)
						}
					},
					onProfile = { if (profileName == null && editable) chooseFile() else page = DesktopPage.Profile },
				)
			DesktopPage.Proxies -> {
				val controller = session.controller
				if (controller == null) {
					PanelEmpty(state)
				} else {
					key(controller) { ProxyGroups(controller, session.state, visible, landscape) }
				}
			}
			DesktopPage.Profile ->
				ProfilePage(
					name = profileName,
					path = if (session.active == null) profile?.absolutePath else null,
					editable = editable,
					onChoose = chooseFile,
				)
			DesktopPage.Settings ->
				SettingsPage(
					tun = tun,
					editable = editable,
					stopped = !state.running,
					installed = session.installed,
					onMode = {
						preferredTun = it
						prefs.putBoolean("tun", it)
					},
					onManage = session::manage,
				)
		}
	}
}
