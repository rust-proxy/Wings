package rs.wings.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.StateFlow
import rs.wings.android.service.VpnSessionState
import rs.wings.android.viewmodel.PanelAction
import rs.wings.android.viewmodel.ProxyDelay
import rs.wings.android.viewmodel.ProxyPanel

@Composable
internal fun ProxyGroups(
	controller: DesktopController,
	session: StateFlow<VpnSessionState>,
) {
	val scope = rememberCoroutineScope()
	val panel = remember(controller) { ProxyPanel(controller, session, scope) }
	val state by panel.uiState.collectAsState()
	var error by remember(panel) { mutableStateOf<String?>(null) }
	LaunchedEffect(panel) { panel.observe() }
	LaunchedEffect(panel) { panel.effects.collect { error = it.detail } }
	var selected by remember { mutableStateOf<String?>(null) }
	val group = state.groups.firstOrNull { it.name == selected } ?: state.groups.firstOrNull()
	Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
		Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			Text(label("groups"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
			TextButton(onClick = {
				error = null
				panel.onAction(PanelAction.Refresh)
			}, enabled = !state.isRefreshing) {
				Text(label("refresh"))
			}
			if (group != null) {
				TextButton(onClick = { panel.onAction(PanelAction.TestGroupDelay(group.name)) }) { Text(label("testDelay")) }
			}
		}
		error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
		if (group == null) {
			Text(label(if (state.isLoading) "loading" else "noGroups"))
			return@Column
		}
		var expanded by remember { mutableStateOf(false) }
		androidx.compose.foundation.layout.Box {
			OutlinedButton(onClick = { expanded = true }) { Text(group.name) }
			DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
				state.groups.forEach {
					DropdownMenuItem(text = { Text(it.name) }, onClick = {
						selected = it.name
						expanded = false
					})
				}
			}
		}
		val selectable = group.proxyType.equals("Selector", ignoreCase = true)
		LazyColumn {
			items(group.all) { name ->
				Row(
					Modifier
						.fillMaxWidth()
						.selectable(
							selected = name == group.now,
							enabled = selectable,
							role = Role.RadioButton,
							onClick = { panel.onAction(PanelAction.SelectProxy(group.name, name)) },
						).padding(vertical = 10.dp, horizontal = 4.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(12.dp),
				) {
					RadioButton(selected = name == group.now, onClick = null, enabled = selectable)
					Text(name, Modifier.weight(1f))
					when (val delay = state.delays[name]) {
						is ProxyDelay.Measured -> Text("${delay.millis} ms")
						ProxyDelay.Testing -> Text(label("testing"))
						ProxyDelay.Timeout -> Text(label("timeout"))
						null -> Unit
					}
				}
			}
		}
	}
}
