package rs.wings.desktop

import androidx.compose.foundation.VerticalScrollbar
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
import androidx.compose.foundation.rememberScrollbarAdapter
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import rs.wings.android.service.VpnSessionState
import rs.wings.android.service.coreReadyChanges
import rs.wings.android.viewmodel.pollWhileServiceRunning
import uniffi.wings_controller.Connection
import uniffi.wings_controller.ConnectionsResponse

@Composable
internal fun ConnectionsPage(
	controller: DesktopController?,
	session: StateFlow<VpnSessionState>,
	visible: Boolean,
) {
	var paused by remember(controller) { mutableStateOf(false) }
	PageHeading(DesktopPage.Connections) {
		if (controller?.supportsConnections == true) {
			TextButton(onClick = { paused = !paused }) { Text(label(if (paused) "resume" else "pause")) }
		}
	}
	if (controller == null) {
		val state by session.collectAsState()
		Text(label(if (state.running) "starting" else "stopped"))
		return
	}
	if (!controller.supportsConnections) {
		Text(label("connectionsUpgrade"))
		return
	}
	var snapshot by remember(controller) { mutableStateOf<ConnectionsResponse?>(null) }
	var error by remember(controller) { mutableStateOf<String?>(null) }
	LaunchedEffect(controller, session, visible, paused) {
		if (!visible || paused) return@LaunchedEffect
		pollWhileServiceRunning(session.coreReadyChanges, intervalMillis = 2000) {
			try {
				snapshot = controller.getConnectionsSnapshot()
				error = null
			} catch (e: CancellationException) {
				throw e
			} catch (_: Exception) {
				snapshot = null
				error = label("connectionsFailed")
			}
		}
	}
	error?.let { ErrorNotice(it) }
	var query by remember { mutableStateOf("") }
	OutlinedTextField(
		value = query,
		onValueChange = { query = it },
		label = { Text(label("filterConnections")) },
		singleLine = true,
		modifier = Modifier.fillMaxWidth(),
	)
	val data = snapshot ?: return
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
		VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
	}
}

internal fun Connection.matchesFilter(query: String): Boolean =
	query.isBlank() ||
		listOf(metadata.host, metadata.destinationIp, metadata.sourceIp, metadata.network, metadata.metadataType, rule).any {
			it.contains(query, ignoreCase = true)
		} ||
		chains.any { it.contains(query, ignoreCase = true) }
