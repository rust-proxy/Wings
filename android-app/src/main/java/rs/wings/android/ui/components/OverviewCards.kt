package rs.wings.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.DeviceHub
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import rs.wings.android.R
import rs.wings.android.formatSize
import rs.wings.shared.data.MemoryUsage
import rs.wings.shared.service.SessionFailure
import rs.wings.shared.service.VpnSessionState

@Composable
internal fun VpnStatusCard(
	session: VpnSessionState,
	mode: String,
	profileName: String?,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val scheme = MaterialTheme.colorScheme
	val failed = session is VpnSessionState.Failed
	val container =
		when {
			failed -> scheme.errorContainer
			session.running -> scheme.primary
			else -> scheme.surfaceContainerHigh
		}
	val ink = contentColorFor(container)
	val buttonColor =
		if (session.running) {
			ink
		} else if (failed) {
			scheme.error
		} else {
			scheme.primary
		}
	Surface(
		onClick = onClick,
		modifier = modifier.fillMaxWidth(),
		shape = MaterialTheme.shapes.extraLarge,
		color = container,
		contentColor = ink,
	) {
		Row(
			modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
			horizontalArrangement = Arrangement.spacedBy(20.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Column(modifier = Modifier.weight(1f)) {
				Text(
					text = if (session.running && profileName != null) "$mode  ·  $profileName" else mode,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					style = MaterialTheme.typography.labelLarge,
				)
				Spacer(Modifier.height(6.dp))
				Text(
					text =
						stringResource(
							when (session) {
								is VpnSessionState.Starting -> R.string.proxy_starting
								is VpnSessionState.Ready -> R.string.stat_vpn_running
								is VpnSessionState.Failed ->
									when (session.reason) {
										SessionFailure.Startup -> R.string.proxy_start_failed
										SessionFailure.UnexpectedExit -> R.string.proxy_unexpected_exit
									}
								VpnSessionState.Stopped -> R.string.stat_vpn_stopped
							},
						),
					style = MaterialTheme.typography.headlineLarge,
					fontWeight = FontWeight.SemiBold,
				)
				Spacer(Modifier.height(8.dp))
				Text(
					text = stringResource(if (session.running) R.string.stat_vpn_hint_stop else R.string.stat_vpn_hint_start),
					style = MaterialTheme.typography.bodySmall,
				)
			}
			Box(
				modifier =
					Modifier
						.size(60.dp)
						.drawBehind {
							for (radius in listOf(39.dp, 52.dp, 69.dp)) {
								drawCircle(ink.copy(alpha = 0.15f), radius.toPx(), style = Stroke(1.dp.toPx()))
							}
						}.background(buttonColor, CircleShape),
				contentAlignment = Alignment.Center,
			) {
				Icon(
					imageVector = Icons.Outlined.PowerSettingsNew,
					contentDescription = null,
					modifier = Modifier.size(30.dp),
					tint = if (session.running) container else contentColorFor(buttonColor),
				)
			}
		}
	}
}

@Composable
internal fun RuntimeCard(
	memory: MemoryUsage?,
	connections: Int,
	onConnectionsClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	Surface(
		modifier = modifier.fillMaxWidth(),
		shape = MaterialTheme.shapes.large,
		color = MaterialTheme.colorScheme.surfaceContainer,
	) {
		Column {
			val cell = Modifier.fillMaxWidth()
			RuntimeRow(
				icon = Icons.Outlined.DeviceHub,
				title = stringResource(R.string.stat_connections),
				detail = null,
				value = connections.toString(),
				modifier = cell.clickable(onClick = onConnectionsClick),
				showChevron = true,
			)
			HorizontalDivider(Modifier.padding(start = 52.dp, end = 16.dp))
			RuntimeRow(
				icon = Icons.Outlined.Memory,
				modifier = cell,
				title = stringResource(R.string.stat_memory),
				detail =
					when {
						memory == null -> stringResource(R.string.refreshing)
						memory.oslimit > 0 -> stringResource(R.string.stat_memory_limit, formatSize(memory.oslimit))
						else -> null
					},
				value = memory?.let { formatSize(it.inuse) } ?: stringResource(R.string.not_available),
			)
		}
	}
}

@Composable
private fun RuntimeRow(
	icon: ImageVector,
	title: String,
	detail: String?,
	value: String,
	modifier: Modifier = Modifier,
	showChevron: Boolean = false,
) {
	Row(
		modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
		horizontalArrangement = Arrangement.spacedBy(12.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
		FlowRow(
			modifier = Modifier.weight(1f),
			horizontalArrangement = Arrangement.SpaceBetween,
			verticalArrangement = Arrangement.spacedBy(4.dp),
			itemVerticalAlignment = Alignment.CenterVertically,
		) {
			Column(modifier = Modifier.padding(end = 8.dp)) {
				Text(title, style = MaterialTheme.typography.titleSmall)
				if (detail != null) {
					Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
				}
			}
			Text(value, style = MaterialTheme.typography.titleMedium)
		}
		if (showChevron) {
			Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(18.dp))
		}
	}
}
