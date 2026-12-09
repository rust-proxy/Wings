package rs.wings.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.launch
import rs.wings.android.service.VpnSessionState
import java.awt.Dimension
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.util.prefs.Preferences

fun main() =
	application {
		val scope = rememberCoroutineScope()
		val session = remember { DesktopSession(scope) }
		LaunchedEffect(session) { session.observe() }
		Window(
			onCloseRequest = {
				scope.launch {
					session.closeWindow()
					exitApplication()
				}
			},
			title = "Wings",
			state = rememberWindowState(width = 840.dp, height = 620.dp),
		) {
			window.minimumSize = Dimension(530, 390)
			MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
				Surface(Modifier.fillMaxSize()) { DesktopApp(window, session) }
			}
		}
	}

@Composable
private fun DesktopApp(
	window: Frame,
	session: DesktopSession,
) {
	val prefs = remember { Preferences.userNodeForPackage(DesktopCore::class.java) }
	var profile by remember { mutableStateOf(prefs.get("profile", null)?.let(::File)) }
	val state by session.state.collectAsState()
	var tun by remember { mutableStateOf(prefs.getBoolean("tun", false)) }
	LaunchedEffect(session.active?.id) {
		if (session.active != null) tun = true
	}
	Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
		Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			Text(
				when (state) {
					VpnSessionState.Stopped -> label("stopped")
					is VpnSessionState.Starting -> label("starting")
					is VpnSessionState.Ready -> label("running")
				},
				Modifier.weight(1f),
				style = MaterialTheme.typography.headlineSmall,
			)
			Button(
				onClick = {
					if (state.running) session.stop() else profile?.let { session.start(it, tun) }
				},
				enabled = !session.busy && (state.running || profile != null),
			) { Text(label(if (state.running) "stop" else "start")) }
		}
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
			for (mode in listOf(false, true)) {
				FilterChip(
					selected = mode == tun,
					enabled = !session.busy && !state.running,
					onClick = {
						tun = mode
						prefs.putBoolean("tun", mode)
					},
					label = { Text(label(if (mode) "tun" else "manual")) },
				)
			}
		}
		if (tun && !state.running) {
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				TextButton(onClick = { session.manage(true) }, enabled = !session.busy) {
					Text(label(if (session.installed) "upgradeService" else "installService"))
				}
				if (session.installed) {
					TextButton(onClick = { session.manage(false) }, enabled = !session.busy) { Text(label("removeService")) }
				}
			}
		}
		Card {
			Row(
				Modifier.fillMaxWidth().padding(16.dp),
				horizontalArrangement = Arrangement.spacedBy(16.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Column(Modifier.weight(1f)) {
					Text(label("profile"), style = MaterialTheme.typography.labelMedium)
					SelectionContainer { Text(session.active?.name ?: profile?.path ?: label("noProfile")) }
				}
				OutlinedButton(
					enabled = !session.busy && !state.running,
					onClick = {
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
					},
				) { Text(label("choose")) }
			}
		}
		session.error?.let { SelectionContainer { Text(it, color = MaterialTheme.colorScheme.error) } }
		session.controller?.let { api ->
			if (api.endpoints.isNotEmpty()) SelectionContainer { Text(api.endpoints.joinToString("     ")) }
			ProxyGroups(api, session.state)
		}
	}
}
