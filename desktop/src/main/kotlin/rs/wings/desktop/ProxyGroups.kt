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
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.DrawableResource
import rs.wings.android.data.ProxyInfo
import rs.wings.android.service.VpnSessionState
import rs.wings.android.viewmodel.PanelAction
import rs.wings.android.viewmodel.PanelUiState
import rs.wings.android.viewmodel.ProxyDelay
import rs.wings.android.viewmodel.ProxyPanel
import rs.wings.desktop.resources.Res
import rs.wings.desktop.resources.dashboard
import rs.wings.desktop.resources.keyboard_arrow_right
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
	landscape: Boolean,
) {
	val scope = rememberCoroutineScope()
	val panel = remember(controller) { ProxyPanel(controller, session, scope) }
	val state by panel.uiState.collectAsState()
	var error by remember(panel) { mutableStateOf<String?>(null) }
	LaunchedEffect(panel, visible) { if (visible) panel.observe() }
	LaunchedEffect(panel) { panel.effects.collect { error = it.detail } }
	ProxyGroupsContent(state, error, landscape) { action ->
		if (action == PanelAction.Refresh) error = null
		panel.onAction(action)
	}
}

@Composable
internal fun ProxyGroupsContent(
	state: PanelUiState,
	error: String?,
	landscape: Boolean,
	onAction: (PanelAction) -> Unit,
) {
	var selected by rememberSaveable { mutableStateOf<String?>(null) }
	val groups = state.groups
	val groupScroll = rememberLazyListState()
	BoxWithConstraints(Modifier.fillMaxSize()) {
		val groupWidth = (maxWidth * 0.4f).coerceIn(180.dp, 320.dp)
		val requiredWidth = groupWidth + 280.dp
		val twoPanes = maxWidth >= if (landscape) requiredWidth else requiredWidth * 1.25f
		val selectedGroup = groups.firstOrNull { it.name == selected }
		val group = selectedGroup ?: groups.firstOrNull().takeIf { twoPanes }
		val detailOnly = !twoPanes && group != null
		Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
			PageHeading(
				DesktopPage.Proxies,
				title = if (detailOnly) group.name else label("proxies"),
				leading = {
					if (detailOnly) {
						IconButton(onClick = { selected = null }) {
							DesktopIcon(Res.drawable.keyboard_arrow_right, label("backToGroups"), Modifier.rotate(180f))
						}
					}
				},
			) {
				if (group != null) {
					PanelButton(Res.drawable.speed, label("testDelay")) { onAction(PanelAction.TestGroupDelay(group.name)) }
				}
				PanelButton(Res.drawable.refresh, label("refresh"), enabled = !state.isRefreshing) { onAction(PanelAction.Refresh) }
			}
			if (state.isRefreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
			error?.let { ErrorNotice(it.hideUrls()) }
			if (groups.isEmpty()) {
				if (state.isLoading) {
					Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
				} else if (error == null) {
					PanelMessage(label("noGroups"))
				}
				return@Column
			}
			Row(Modifier.fillMaxSize()) {
				if (!detailOnly) {
					val modifier = if (twoPanes) Modifier.width(groupWidth).padding(end = 12.dp) else Modifier.fillMaxWidth()
					GroupList(groups, group?.name, { selected = it }, groupScroll, modifier)
				}
				if (group != null) {
					key(group.name) {
						Nodes(group, state) { name -> onAction(PanelAction.SelectProxy(group.name, name)) }
					}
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
	selected: String?,
	onSelect: (String) -> Unit,
	scroll: LazyListState,
	modifier: Modifier = Modifier,
) {
	Box(modifier) {
		LazyColumn(Modifier.selectableGroup().padding(end = 8.dp), state = scroll, verticalArrangement = Arrangement.spacedBy(6.dp)) {
			items(groups, key = { it.name }) { group ->
				Surface(
					selected = group.name == selected,
					onClick = { onSelect(group.name) },
					shape = MaterialTheme.shapes.medium,
					color = if (group.name == selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
				) {
					Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
						Text(group.name, style = MaterialTheme.typography.titleSmall)
						val count = group.all.size
						val unit = label(if (count == 1) "node" else "nodes")
						Text("${group.proxyType}  ·  $count $unit", style = MaterialTheme.typography.bodySmall)
						group.now?.takeIf { it.isNotBlank() }?.let {
							Text("${label("currentNode")}  $it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
						}
					}
				}
			}
		}
		VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
	}
}

@Composable
private fun Nodes(
	group: ProxyInfo,
	state: PanelUiState,
	onSelect: (String) -> Unit,
) {
	val selectable = group.proxyType.equals("Selector", ignoreCase = true)
	val delays = state.delays
	val types = remember(state.proxies) { state.proxyTypes }
	var query by rememberSaveable { mutableStateOf("") }
	var sorted by rememberSaveable { mutableStateOf(false) }
	val names =
		remember(group.all, query, sorted, delays) {
			val filtered = group.all.filter { it.contains(query.trim(), ignoreCase = true) }
			if (sorted) filtered.sortedBy { (delays[it] as? ProxyDelay.Measured)?.millis ?: Int.MAX_VALUE } else filtered
		}
	val scroll = rememberLazyGridState()
	LaunchedEffect(query, sorted) { scroll.scrollToItem(0) }
	Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			OutlinedTextField(
				query,
				{ query = it },
				Modifier.weight(1f),
				label = { Text(label("searchNodes")) },
				singleLine = true,
			)
			FilterChip(selected = sorted, onClick = { sorted = !sorted }, label = { Text(label("sortDelay")) })
		}
		if (!selectable) Text(group.proxyType, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
		if (names.isEmpty()) Text(label("noNodes"))
		Box {
			LazyVerticalGrid(
				columns = GridCells.Adaptive(190.dp),
				modifier = Modifier.selectableGroup().padding(end = 8.dp),
				state = scroll,
				verticalArrangement = Arrangement.spacedBy(8.dp),
				horizontalArrangement = Arrangement.spacedBy(8.dp),
			) {
				items(names) { name ->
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
							if (selectable) RadioButton(selected = selected, onClick = null)
							Column(Modifier.weight(1f)) {
								Text(name, style = MaterialTheme.typography.titleSmall)
								types[name]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
								val delay = delays[name]
								val delayLabel =
									when (delay) {
										is ProxyDelay.Measured -> "${delay.millis} ms"
										ProxyDelay.Testing -> label("testing")
										ProxyDelay.Timeout -> label("timeout")
										null -> null
									}
								if (delayLabel != null) Text(delayLabel, style = MaterialTheme.typography.labelMedium, color = delayColor(delay))
							}
						}
					}
				}
			}
			VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
		}
	}
}

@Composable
private fun delayColor(delay: ProxyDelay?): Color {
	val scheme = MaterialTheme.colorScheme
	val dark = scheme.surface.luminance() < 0.5f
	return when {
		delay == ProxyDelay.Timeout -> scheme.error
		delay !is ProxyDelay.Measured -> scheme.onSurfaceVariant
		delay.millis < 300 -> if (dark) Color(0xFF80DBA0) else Color(0xFF126337)
		delay.millis < 600 -> if (dark) Color(0xFFFFC56B) else Color(0xFF805000)
		else -> scheme.error
	}
}
