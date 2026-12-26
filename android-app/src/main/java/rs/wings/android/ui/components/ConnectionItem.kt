package rs.wings.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import rs.wings.android.R
import rs.wings.android.formatSize
import uniffi.wings_controller.Connection

@Composable
fun ConnectionItem(
	connection: Connection,
	modifier: Modifier = Modifier,
) {
	var expanded by rememberSaveable(connection.id) { mutableStateOf(false) }
	val scheme = MaterialTheme.colorScheme
	Card(
		modifier = modifier.fillMaxWidth(),
		onClick = { expanded = !expanded },
		shape = MaterialTheme.shapes.large,
		colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainer),
	) {
		Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Text(
					text = connection.metadata.host.ifEmpty { connection.metadata.destinationIp },
					style = MaterialTheme.typography.titleSmall,
					maxLines = if (expanded) Int.MAX_VALUE else 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.weight(1f),
				)
				Text(connection.metadata.network.uppercase(), style = MaterialTheme.typography.labelMedium, color = scheme.secondary)
				Icon(
					if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
					contentDescription = stringResource(if (expanded) R.string.collapse else R.string.expand),
					modifier = Modifier.size(20.dp),
					tint = scheme.onSurfaceVariant,
				)
			}
			FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
				Text(
					text = stringResource(R.string.connections_download, formatSize(connection.download)),
					style = MaterialTheme.typography.bodySmall,
					color = scheme.primary,
				)
				Text(
					text = stringResource(R.string.connections_upload, formatSize(connection.upload)),
					style = MaterialTheme.typography.bodySmall,
					color = scheme.tertiary,
				)
			}
			if (expanded) {
				HorizontalDivider()
				val destination = connection.metadata.destinationIp.ifEmpty { connection.metadata.host }
				val address = if (':' in destination) "[$destination]" else destination
				val details =
					listOfNotNull(
						"$address:${connection.metadata.destinationPort}",
						stringResource(R.string.connections_source, connection.metadata.sourceIp),
						connection.chains.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.connections_chain, it.reversed().joinToString(" → ")) },
						connection.rule.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.connections_rule, it) },
					)
				details.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant) }
			}
		}
	}
}
