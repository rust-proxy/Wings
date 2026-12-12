package rs.wings.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import java.awt.Dimension
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.util.prefs.Preferences
import javax.imageio.ImageIO
import kotlin.math.roundToInt

private const val MIN_WIDTH = 530
private const val MIN_HEIGHT = 390

internal class WindowPreferences(
	private val prefs: Preferences,
) {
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
		val prefs = remember { Preferences.userNodeForPackage(DesktopCore::class.java) }
		val appearance = remember { Appearance(prefs) }
		val profiles =
			remember {
				DesktopProfiles(scope, ProfileStore(File(System.getProperty("user.home"), ".wings/desktop"), prefs.get("profile", null)))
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
				window.iconImage = ImageIO.read(checkNotNull(DesktopPage::class.java.getResource("/wings.png")))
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
							DesktopApp(window, session, profiles, appearance, prefs, visible = !windowState.isMinimized)
						}
					}
				}
			}
		}
	}

@Composable
private fun DesktopApp(
	window: Frame,
	session: DesktopSession,
	profiles: DesktopProfiles,
	appearance: Appearance,
	prefs: Preferences,
	visible: Boolean,
) {
	val profile = profiles.selected
	var preferredTun by remember { mutableStateOf(prefs.getBoolean("tun", false)) }
	val state by session.state.collectAsState()
	val profileName = session.active?.name ?: profile?.name
	val tun = session.active != null || preferredTun
	LaunchedEffect(session.active?.id) {
		if (session.active != null) preferredTun = true
	}
	val editable = !session.busy && !profiles.busy && !state.running
	var page by rememberSaveable { mutableStateOf(DesktopPage.Overview) }
	val chooseFile: () -> Unit = {
		val dialog = FileDialog(window, label("choose"), FileDialog.LOAD)
		try {
			dialog.directory = profile?.let { File(it.filePath).parent }
			dialog.isVisible = true
			dialog.files.firstOrNull()?.let {
				profiles.change { addLocal(it, tun) }
			}
		} finally {
			dialog.dispose()
		}
	}
	DesktopLayout(
		page,
		onNavigate = { page = it },
		error = (profiles.error ?: session.error)?.hideUrls(),
		onDismissError = { if (profiles.error != null) profiles.clearError() else session.clearError() },
	) { landscape ->
		when (page) {
			DesktopPage.Overview ->
				OverviewPage(
					session = session.state,
					controller = session.controller,
					visible = visible,
					tun = tun,
					profileName = profileName?.hideUrls(),
					busy = session.busy || profiles.busy,
					onPower = {
						profiles.clearError()
						if (state.running) {
							session.stop()
						} else if (profile == null) {
							chooseFile()
						} else {
							session.start(File(profile.filePath), tun, profile.name)
						}
					},
					onProfile = { page = DesktopPage.Profile },
					onConnections = { page = DesktopPage.Connections },
				)
			DesktopPage.Proxies -> {
				val controller = session.controller
				if (controller == null) {
					PanelEmpty(state)
				} else {
					key(controller) { ProxyGroups(controller, session.state, visible, landscape) }
				}
			}
			DesktopPage.Connections -> ConnectionsPage(session.controller, session.state, visible)
			DesktopPage.Profile ->
				ProfilePage(
					items = profiles.items,
					busy = profiles.busy,
					onSelect = { profiles.change { select(it.id, tun) } },
					onSubscribe = { name, url, ua, proxy -> profiles.change("subscriptionFailed") { subscribe(name, url, tun, ua, proxy) } },
					onVerify = { profiles.verify(it, tun) },
					onRename = { item, name -> profiles.change("profileEditFailed") { rename(item.id, name) } },
					onEdit = { item, name, ua, proxy ->
						profiles.change("profileEditFailed") { updateSubscription(item.id, name, ua, proxy) }
					},
					notice = profiles.notice,
					onDismissNotice = profiles::clearNotice,
					onRefresh = { profiles.change("subscriptionFailed") { refresh(it.id, tun) } },
					onRemove = { profiles.change("removeFailed") { remove(it.id) } },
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
						profiles.clearNotice()
						preferredTun = it
						prefs.putBoolean("tun", it)
					},
					onManage = {
						profiles.clearError()
						session.manage(it)
					},
					appearance = appearance,
				)
		}
	}
}
