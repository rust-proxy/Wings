package rs.wings.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

@Composable
internal fun DesktopApp(
	session: DesktopSession,
	profiles: DesktopProfiles,
	appearance: Appearance,
	prefs: JsonDesktopPreferences,
	visible: Boolean,
	renderer: RendererInfo? = null,
	onChooseFile: (initialDirectory: String?, onSelected: (String) -> Unit) -> Unit,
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
		onChooseFile(profile?.let { parentDirectory(it.filePath) }) { selectedPath ->
			profiles.change { addLocal(selectedPath, tun) }
		}
	}
	var addingSubscription by remember { mutableStateOf(false) }
	val onSubscribe: (String, String, String, String) -> Unit = { name, url, ua, proxy ->
		profiles.change("subscriptionFailed") { subscribe(name, url, tun, ua, proxy) }
	}
	if (addingSubscription) {
		SubscriptionDialog(null, editable, { addingSubscription = false }, onSubscribe)
	}
	DesktopLayout(
		page,
		onNavigate = { page = it },
		error = (profiles.error ?: session.error)?.hideUrls() ?: if (prefs.storageError) label("preferencesError") else null,
		onDismissError = {
			when {
				profiles.error != null -> profiles.clearError()
				session.error != null -> session.clearError()
				else -> prefs.dismissError()
			}
		},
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
							session.start(profile.filePath, tun, profile.name)
						}
					},
					onProfile = { page = DesktopPage.Profile },
					onConnections = { page = DesktopPage.Connections },
					onSubscribe = { addingSubscription = true },
				)
			DesktopPage.Proxies, DesktopPage.Connections -> {
				val controller = session.controller
				if (controller == null) {
					PanelEmpty(page, state, profile != null) {
						page = if (profile == null) DesktopPage.Profile else DesktopPage.Overview
					}
				} else if (page == DesktopPage.Connections) {
					ConnectionsPage(controller, session.state, visible)
				} else {
					key(controller) { ProxyGroups(controller, session.state, visible, landscape) }
				}
			}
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
					renderer = renderer,
				)
		}
	}
}
