package rs.wings.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.StateFlow
import rs.wings.shared.service.VpnSessionState
import rs.wings.shared.viewmodel.ConnectionsPanel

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
	controller: DesktopControllerApi?,
	session: StateFlow<VpnSessionState>,
	visible: Boolean,
) {
	var paused by remember(controller) { mutableStateOf(false) }
	PageHeading(DesktopPage.Connections) {
		if (controller?.supportsConnections == true) {
			TextButton(onClick = { paused = !paused }) { Text(label(if (paused) "resume" else "pause")) }
		}
	}
	val state by session.collectAsState()
	if (controller == null) {
		Text(label(if (state.running) "starting" else "stopped"))
		return
	}
	if (!controller.supportsConnections) {
		Text(label("connectionsUpgrade"))
		return
	}
	val panel =
		remember(controller, session, state.coreReady) {
			ConnectionsPanel(session) { controller.getDesktopConnectionsSnapshot() }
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
	Box {
		LazyColumn(Modifier.padding(end = 10.dp), state = scroll, verticalArrangement = Arrangement.spacedBy(8.dp)) {
			item {
				Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
					Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
			if (filtered.isEmpty()) item { Text(label(if (query.isBlank()) "noConnections" else "noMatch")) }
			items(filtered, key = { it.id }) { entry ->
				Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
					SelectionContainer {
						Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
							val meta = entry.metadata
							val host = meta.host.ifBlank { meta.destinationIp }
							val target = if (':' in host) "[$host]" else host
							Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
								Text("$target:${meta.destinationPort}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
								Text("↓ ${bytes(entry.download)}   ↑ ${bytes(entry.upload)}", style = MaterialTheme.typography.bodyMedium)
							}
							Text(
								listOf(meta.network.uppercase(), meta.metadataType, entry.rule, entry.chains.reversed().joinToString(" → "))
									.filter(String::isNotBlank)
									.joinToString("  ·  "),
								color = MaterialTheme.colorScheme.primary,
							)
							Text(
								"${meta.sourceIp} → ${meta.destinationIp}   ·   ${entry.start}",
								style = MaterialTheme.typography.bodySmall,
							)
						}
					}
				}
			}
		}
		PlatformVerticalScrollbar(scroll, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
	}
}

internal fun DesktopConnection.matchesFilter(query: String): Boolean =
	query.isBlank() ||
		listOf(metadata.host, metadata.destinationIp, metadata.sourceIp, metadata.network, metadata.metadataType, rule).any {
			it.contains(query, ignoreCase = true)
		} ||
		chains.any { it.contains(query, ignoreCase = true) }
