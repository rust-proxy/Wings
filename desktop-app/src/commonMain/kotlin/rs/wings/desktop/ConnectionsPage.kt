package rs.wings.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.StateFlow
import rs.wings.desktop.resources.Res
import rs.wings.desktop.resources.keyboard_arrow_right
import rs.wings.shared.service.VpnSessionState
import rs.wings.shared.viewmodel.ConnectionsPanel
import kotlin.time.Clock
import kotlin.time.Instant

internal data class DesktopConnectionMetadata(
	val network: String,
	val metadataType: String,
	val sourceIp: String,
	val destinationIp: String,
	val destinationPort: UShort,
	val host: String,
)

internal data class DesktopConnection(
	val id: String,
	val metadata: DesktopConnectionMetadata,
	val upload: Long,
	val download: Long,
	val start: String,
	val chains: List<String>,
	val rule: String,
)

@Composable
internal fun ConnectionsPage(
	controller: DesktopControllerApi,
	session: StateFlow<VpnSessionState>,
	visible: Boolean,
) {
	var paused by remember(controller) { mutableStateOf(false) }
	PageHeading(DesktopPage.Connections) {
		if (controller.supportsConnections) {
			TextButton(onClick = { paused = !paused }) { Text(label(if (paused) "resume" else "pause")) }
		}
	}
	val state by session.collectAsState()
	if (!controller.supportsConnections) {
		Text(label("connectionsUpgrade"))
		return
	}
	val snapshotTime = remember(controller) { mutableStateOf(Clock.System.now()) }
	val panel =
		remember(controller, session, state.coreReady) {
			ConnectionsPanel(session) {
				controller.getDesktopConnectionsSnapshot().also { snapshotTime.value = Clock.System.now() }
			}
		}
	val data by panel.uiState.collectAsState()
	LaunchedEffect(panel, visible, paused) {
		if (visible && !paused) panel.observe(retainSnapshot = true)
	}
	if (data.errorMessage != null) ErrorNotice(label("connectionsFailed"))
	var query by remember { mutableStateOf("") }
	OutlinedTextField(
		value = query,
		onValueChange = { query = it },
		label = { Text(label("filterConnections")) },
		singleLine = true,
		modifier = Modifier.fillMaxWidth(),
	)
	if (!data.hasSnapshot) return
	val entries = data.connections
	val filtered = remember(entries, query) { entries.filter { it.matchesFilter(query.trim()) } }
	val scroll = rememberLazyListState()
	LaunchedEffect(query) { scroll.scrollToItem(0) }
	BoxWithConstraints(Modifier.fillMaxWidth()) {
		val table = maxWidth >= 660.dp
		LazyColumn(Modifier.padding(end = 10.dp), state = scroll) {
			item {
				Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
					Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						Column(Modifier.weight(1f)) {
							Text(label("connections"), style = MaterialTheme.typography.labelMedium)
							Text("${entries.size}  ·  ${label("matched")} ${filtered.size}")
						}
						Column(Modifier.weight(1f)) {
							Text(label("totalDownload"), style = MaterialTheme.typography.labelMedium)
							Text(bytes(data.downloadTotal))
						}
						Column(Modifier.weight(1f)) {
							Text(label("totalUpload"), style = MaterialTheme.typography.labelMedium)
							Text(bytes(data.uploadTotal))
						}
					}
				}
			}
			if (table && filtered.isNotEmpty()) {
				stickyHeader {
					Surface { ConnectionColumns() }
				}
			}
			if (filtered.isEmpty()) {
				item { Text(label(if (query.isBlank()) "noConnections" else "noMatch"), Modifier.padding(12.dp)) }
			}
			items(filtered, key = { it.id }) { entry ->
				ConnectionRow(entry, table, snapshotTime.value)
				HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
			}
		}
		PlatformVerticalScrollbar(scroll, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
	}
}

internal fun connectionDuration(
	start: String,
	now: Instant,
): String {
	val instant = Instant.parseOrNull(start) ?: return "—"
	val seconds = (now - instant).inWholeSeconds.coerceAtLeast(0)
	val hours = seconds / 3600
	val minutes = (seconds / 60 % 60).toString().padStart(2, '0')
	val rest = (seconds % 60).toString().padStart(2, '0')
	return if (hours > 0) "$hours:$minutes:$rest" else "$minutes:$rest"
}

private val DesktopConnection.target: String
	get() {
		val host = metadata.host.ifBlank { metadata.destinationIp }
		val address = if (':' in host) "[$host]" else host
		return "$address:${metadata.destinationPort}"
	}

@Composable
private fun ConnectionColumns(
	entry: DesktopConnection? = null,
	age: String = "",
	expanded: Boolean = false,
) {
	val style = if (entry == null) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium
	val color = if (entry == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
	Row(
		Modifier.fillMaxWidth().heightIn(min = if (entry == null) 36.dp else 52.dp).padding(horizontal = 10.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Text(entry?.target ?: label("host"), Modifier.weight(1.4f), color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
		Text(entry?.metadata?.network?.uppercase() ?: label("protocol"), Modifier.width(64.dp), color, style = style, maxLines = 1)
		Text(
			entry?.chains?.firstOrNull() ?: if (entry == null) label("route") else "—",
			Modifier.weight(1f),
			color,
			style = style,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
		)
		Text(entry?.let { bytes(it.download) } ?: label("download"), Modifier.width(94.dp), color, textAlign = TextAlign.End, style = style)
		Text(entry?.let { bytes(it.upload) } ?: label("upload"), Modifier.width(94.dp), color, textAlign = TextAlign.End, style = style)
		Text(if (entry == null) label("duration") else age, Modifier.width(76.dp), color, textAlign = TextAlign.End, style = style)
		if (entry == null) Spacer(Modifier.width(18.dp)) else DetailsArrow(expanded)
	}
}

@Composable
private fun DetailsArrow(expanded: Boolean) {
	DesktopIcon(
		Res.drawable.keyboard_arrow_right,
		label(if (expanded) "hideDetails" else "details"),
		Modifier.size(18.dp).rotate(if (expanded) 90f else 0f),
		tint = MaterialTheme.colorScheme.onSurfaceVariant,
	)
}

@Composable
private fun ConnectionRow(
	entry: DesktopConnection,
	table: Boolean,
	now: Instant,
) {
	var expanded by remember(entry.id) { mutableStateOf(false) }
	val age = connectionDuration(entry.start, now)
	val meta = entry.metadata
	val route = entry.chains.reversed().joinToString(" → ")
	Surface(
		onClick = { expanded = !expanded },
		color = if (expanded) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
	) {
		if (table) {
			ConnectionColumns(entry, age, expanded)
		} else {
			Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
				Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
					Text(entry.target, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
					Text(
						"${meta.network.uppercase()}  ·  $route",
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
						style = MaterialTheme.typography.bodySmall,
					)
					Text("↓ ${bytes(entry.download)}   ↑ ${bytes(entry.upload)}   ·   $age", style = MaterialTheme.typography.labelMedium)
				}
				DetailsArrow(expanded)
			}
		}
	}
	if (expanded) {
		Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
			SelectionContainer {
				Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
					Text(entry.target, style = MaterialTheme.typography.titleSmall)
					Text(
						listOf(meta.network.uppercase(), meta.metadataType, entry.rule, route).filter(String::isNotBlank).joinToString("  ·  "),
						color = MaterialTheme.colorScheme.primary,
						style = MaterialTheme.typography.bodyMedium,
					)
					Text("${meta.sourceIp} → ${meta.destinationIp}   ·   ${entry.start}", style = MaterialTheme.typography.bodySmall)
				}
			}
		}
	}
}

internal fun DesktopConnection.matchesFilter(query: String): Boolean =
	query.isBlank() ||
		listOf(metadata.host, metadata.destinationIp, metadata.sourceIp, metadata.network, metadata.metadataType, rule).any {
			it.contains(query, ignoreCase = true)
		} ||
		chains.any { it.contains(query, ignoreCase = true) }
