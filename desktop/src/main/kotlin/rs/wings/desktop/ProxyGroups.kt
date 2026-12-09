package rs.wings.desktop

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.DrawableResource
import rs.wings.android.data.ProxyInfo
import rs.wings.android.service.VpnSessionState
import rs.wings.android.viewmodel.PanelAction
import rs.wings.android.viewmodel.ProxyDelay
import rs.wings.android.viewmodel.ProxyPanel
import rs.wings.desktop.resources.Res
import rs.wings.desktop.resources.arrow_drop_down
import rs.wings.desktop.resources.dashboard
import rs.wings.desktop.resources.refresh
import rs.wings.desktop.resources.speed

@Composable
internal fun PanelEmpty(state: VpnSessionState) {
	Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
		PageHeading(DesktopPage.Proxies)
		PanelMessage(label(if (state.running) "starting" else "stopped"))
	}
}

@Composable
private fun PanelMessage(message: String) {
	Column(
		Modifier.fillMaxSize(),
		horizontalAlignment = Alignment.CenterHorizontally,
		verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
	) {
		DesktopIcon(Res.drawable.dashboard, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.secondary)
		Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
	}
}

@Composable
internal fun ProxyGroups(
	controller: DesktopController,
	session: StateFlow<VpnSessionState>,
	visible: Boolean,
) {
	val scope = rememberCoroutineScope()
	val panel = remember(controller) { ProxyPanel(controller, session, scope) }
	val state by panel.uiState.collectAsState()
	var error by remember(panel) { mutableStateOf<String?>(null) }
	LaunchedEffect(panel, visible) { if (visible) panel.observe() }
	LaunchedEffect(panel) { panel.effects.collect { error = it.detail } }
	var selected by rememberSaveable { mutableStateOf<String?>(null) }
	val groups = state.groups
	val group = groups.firstOrNull { it.name == selected } ?: groups.firstOrNull()
	Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
		PageHeading(DesktopPage.Proxies) {
			if (group != null) {
				PanelButton(Res.drawable.speed, label("testDelay")) { panel.onAction(PanelAction.TestGroupDelay(group.name)) }
			}
			PanelButton(Res.drawable.refresh, label("refresh"), enabled = !state.isRefreshing) {
				error = null
				panel.onAction(PanelAction.Refresh)
			}
		}
		error?.let { ErrorNotice(it) }
		if (group == null) {
			if (state.isLoading) {
				Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
			} else if (error == null) {
				PanelMessage(label("noGroups"))
			}
			return@Column
		}
		BoxWithConstraints(Modifier.fillMaxSize()) {
			val onSelect: (String) -> Unit = { name -> panel.onAction(PanelAction.SelectProxy(group.name, name)) }
			if (maxWidth >= 660.dp) {
				Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
					GroupList(groups, group.name, { selected = it }, Modifier.width(186.dp))
					key(group.name) { Nodes(group, state.delays, onSelect) }
				}
			} else {
				Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
					GroupMenu(groups, group.name, onSelect = { selected = it })
					key(group.name) { Nodes(group, state.delays, onSelect) }
				}
			}
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PanelButton(
	icon: DrawableResource,
	title: String,
	enabled: Boolean = true,
	onClick: () -> Unit,
) {
	TooltipBox(
		positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
		tooltip = { PlainTooltip { Text(title) } },
		state = rememberTooltipState(),
	) {
		IconButton(onClick = onClick, enabled = enabled) { DesktopIcon(icon, title) }
	}
}

@Composable
private fun GroupList(
	groups: List<ProxyInfo>,
	selected: String,
	onSelect: (String) -> Unit,
	modifier: Modifier = Modifier,
) {
	val scroll = rememberLazyListState()
	Box(modifier) {
		LazyColumn(Modifier.selectableGroup().padding(end = 8.dp), state = scroll, verticalArrangement = Arrangement.spacedBy(6.dp)) {
			items(groups, key = { it.name }) { group ->
				Surface(
					selected = group.name == selected,
					onClick = { onSelect(group.name) },
					shape = MaterialTheme.shapes.medium,
					color = if (group.name == selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
				) {
					Text(group.name, Modifier.fillMaxWidth().padding(14.dp), style = MaterialTheme.typography.titleSmall)
				}
			}
		}
		VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
	}
}

@Composable
private fun GroupMenu(
	groups: List<ProxyInfo>,
	selected: String,
	onSelect: (String) -> Unit,
) {
	var expanded by remember { mutableStateOf(false) }
	Box {
		OutlinedButton(onClick = { expanded = true }) {
			Text(selected, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
			DesktopIcon(Res.drawable.arrow_drop_down, null)
		}
		DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
			groups.forEach {
				DropdownMenuItem(text = { Text(it.name) }, onClick = {
					onSelect(it.name)
					expanded = false
				})
			}
		}
	}
}

@Composable
private fun Nodes(
	group: ProxyInfo,
	delays: Map<String, ProxyDelay>,
	onSelect: (String) -> Unit,
) {
	val selectable = group.proxyType.equals("Selector", ignoreCase = true)
	val scroll = rememberLazyGridState()
	Box {
		LazyVerticalGrid(
			columns = GridCells.Adaptive(190.dp),
			modifier = Modifier.selectableGroup().padding(end = 8.dp),
			state = scroll,
			verticalArrangement = Arrangement.spacedBy(8.dp),
			horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			items(group.all) { name ->
				val selected = name == group.now
				Surface(
					shape = MaterialTheme.shapes.medium,
					color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
				) {
					Row(
						Modifier
							.fillMaxWidth()
							.selectable(selected, enabled = selectable, role = Role.RadioButton, onClick = { onSelect(name) })
							.padding(14.dp),
						horizontalArrangement = Arrangement.spacedBy(10.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						RadioButton(selected = selected, onClick = null, enabled = selectable)
						Column(Modifier.weight(1f)) {
							Text(name, style = MaterialTheme.typography.titleSmall)
							val delayLabel =
								when (val delay = delays[name]) {
									is ProxyDelay.Measured -> "${delay.millis} ms"
									ProxyDelay.Testing -> label("testing")
									ProxyDelay.Timeout -> label("timeout")
									null -> null
								}
							if (delayLabel != null) Text(delayLabel, style = MaterialTheme.typography.labelSmall)
						}
					}
				}
			}
		}
		VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
	}
}
