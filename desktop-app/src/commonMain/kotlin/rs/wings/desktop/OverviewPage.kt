package rs.wings.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.DrawableResource
import rs.wings.desktop.resources.Res
import rs.wings.desktop.resources.arrow_downward
import rs.wings.desktop.resources.arrow_upward
import rs.wings.desktop.resources.description
import rs.wings.desktop.resources.device_hub
import rs.wings.desktop.resources.folder_open
import rs.wings.desktop.resources.keyboard_arrow_right
import rs.wings.desktop.resources.lan
import rs.wings.desktop.resources.memory
import rs.wings.desktop.resources.power_settings_new
import rs.wings.shared.data.Overview
import rs.wings.shared.service.SessionFailure
import rs.wings.shared.service.VpnSessionState
import rs.wings.shared.viewmodel.OverviewPanel

@Composable
internal fun OverviewPage(
	session: StateFlow<VpnSessionState>,
	controller: DesktopControllerApi?,
	visible: Boolean,
	tun: Boolean,
	profileName: String?,
	busy: Boolean,
	onPower: () -> Unit,
	onProfile: () -> Unit,
	onConnections: () -> Unit,
	onSubscribe: () -> Unit,
) {
	val overview =
		key(session, controller) {
			val scope = rememberCoroutineScope()
			val panel = remember { OverviewPanel(session, scope) }
			LaunchedEffect(visible) {
				if (visible && controller?.supportsOverview == true) panel.observe(controller)
			}
			panel.uiState.collectAsState().value
		}
	val state = overview.session
	val sample = overview.sample
	val stats = if (state == VpnSessionState.Stopped) Overview() else sample?.totals
	val firstRun = profileName == null && !state.running
	ScrollableColumn {
		PageHeading(DesktopPage.Overview)
		if (firstRun) {
			WelcomeCard(busy, onPower, onSubscribe)
		}
		BoxWithConstraints {
			val wide = maxWidth >= 700.dp
			val traffic: @Composable (Modifier) -> Unit = { modifier ->
				Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
					val cell = Modifier.weight(1f).heightIn(min = if (wide && !firstRun) 128.dp else 104.dp)
					Metric(true, stats?.downloadTotal, sample?.down ?: 0, cell)
					Metric(false, stats?.uploadTotal, sample?.up ?: 0, cell)
				}
			}
			if (firstRun) {
				traffic(Modifier.fillMaxWidth())
			} else if (wide) {
				Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
					PowerCard(state, tun, busy, onPower, Modifier.weight(0.85f))
					traffic(Modifier.weight(1.15f))
				}
			} else {
				Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
					PowerCard(state, tun, busy, onPower, Modifier.fillMaxWidth())
					traffic(Modifier.fillMaxWidth())
				}
			}
		}
		overview.failure?.let { ErrorNotice((it.message ?: it.toString()).hideUrls()) }
		if (controller?.supportsOverview == false) {
			Text(label("statsUpgrade"), style = MaterialTheme.typography.bodySmall)
		} else if (!firstRun) {
			key(controller) { TrafficChart(sample, state.running) }
		}
		Surface(onClick = onConnections, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
			FlowRow(
				Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
				horizontalArrangement = Arrangement.spacedBy(32.dp),
				verticalArrangement = Arrangement.spacedBy(10.dp),
			) {
				RuntimeValue(Res.drawable.device_hub, label("connections"), stats?.connectionCount?.toString() ?: "—")
				RuntimeValue(Res.drawable.memory, label("memory"), bytes(stats?.memory?.inuse))
			}
		}
		if (!firstRun) {
			Surface(onClick = onProfile, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
				Row(
					Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(12.dp),
				) {
					DesktopIcon(Res.drawable.description, label("profile"), tint = MaterialTheme.colorScheme.primary)
					Text(profileName ?: label("manageProfiles"), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
					DesktopIcon(Res.drawable.keyboard_arrow_right, label("manageProfiles"))
				}
			}
		}
		controller?.endpoints.orEmpty().forEach { endpoint ->
			EndpointRow(endpoint, tun, ::copyToClipboard)
		}
	}
}

@Composable
internal fun EndpointRow(
	endpoint: String,
	tun: Boolean,
	copy: (String) -> Unit,
) {
	Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
		DesktopIcon(Res.drawable.lan, null, tint = MaterialTheme.colorScheme.secondary)
		SelectionContainer(Modifier.weight(1f)) { Text(endpoint, style = MaterialTheme.typography.bodyMedium) }
		if (!tun) {
			var feedback by remember(endpoint) { mutableStateOf<String?>(null) }
			LaunchedEffect(feedback) {
				if (feedback != null) {
					delay(1500)
					feedback = null
				}
			}
			TextButton(onClick = {
				feedback =
					try {
						copy(endpoint.substringAfterLast(' '))
						"copied"
					} catch (_: IllegalStateException) {
						"copyFailed"
					}
			}) { Text(label(feedback ?: "copyAddress")) }
		}
	}
}

private fun ColorScheme.heroGradient() = Brush.horizontalGradient(listOf(primary, lerp(primary, secondary, 0.55f)))

@Composable
private fun WelcomeCard(
	busy: Boolean,
	onChoose: () -> Unit,
	onSubscribe: () -> Unit,
) {
	BoxWithConstraints {
		val compact = maxWidth < 500.dp
		val scheme = MaterialTheme.colorScheme
		Column(
			Modifier
				.fillMaxWidth()
				.clip(MaterialTheme.shapes.extraLarge)
				.background(scheme.heroGradient())
				.drawBehind {
					if (compact) return@drawBehind
					val w = size.width
					val h = size.height
					for (i in 0..8) {
						val path = Path()
						path.moveTo(w * 0.45f, h * (1.15f + i * 0.04f))
						path.cubicTo(
							w * 0.67f,
							h * (1.10f - i * 0.06f),
							w * 0.69f,
							h * (-0.12f + i * 0.13f),
							w * 1.04f,
							h * (0.43f - i * 0.065f),
						)
						drawPath(path, scheme.onPrimary.copy(alpha = 0.18f), style = Stroke(1.dp.toPx()))
					}
				}.padding(if (compact) 16.dp else 24.dp),
			verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 14.dp),
		) {
			Text(
				label(if (compact) "addProfile" else "getStarted"),
				style = MaterialTheme.typography.titleLarge,
				color = scheme.onPrimary,
				fontWeight = FontWeight.SemiBold,
			)
			if (!compact) {
				Text(
					label("noProfiles"),
					Modifier.fillMaxWidth(0.68f),
					style = MaterialTheme.typography.bodyMedium,
					color = scheme.onPrimary,
				)
			}
			val buttonPadding = if (compact) PaddingValues(horizontal = 10.dp) else ButtonDefaults.ContentPadding
			FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				Button(
					onClick = onChoose,
					enabled = !busy,
					contentPadding = buttonPadding,
					colors = ButtonDefaults.buttonColors(containerColor = scheme.onPrimary, contentColor = scheme.primary),
				) {
					DesktopIcon(Res.drawable.folder_open, null, Modifier.size(18.dp))
					Text(label("choose"), Modifier.padding(start = 8.dp))
				}
				Button(
					onClick = onSubscribe,
					enabled = !busy,
					contentPadding = buttonPadding,
					colors = ButtonDefaults.buttonColors(containerColor = scheme.primaryContainer, contentColor = scheme.onPrimaryContainer),
				) { Text(label("subscribe")) }
			}
		}
	}
}

@Composable
private fun PowerCard(
	state: VpnSessionState,
	tun: Boolean,
	busy: Boolean,
	onClick: () -> Unit,
	modifier: Modifier,
) {
	val scheme = MaterialTheme.colorScheme
	val container = if (state.running) scheme.primary else scheme.surfaceContainerHighest
	val ink = if (state.running) scheme.onPrimary else scheme.onSurface
	val power = if (state.running) scheme.onPrimary else scheme.primary
	val action = label(if (state.running) "stop" else "start")
	Surface(
		onClick = onClick,
		enabled = !busy,
		modifier = modifier.semantics { onClick(label = action, action = null) },
		shape = MaterialTheme.shapes.large,
		color = container,
		contentColor = ink,
	) {
		Row(
			Modifier
				.heightIn(min = 128.dp)
				.then(if (state.running) Modifier.background(scheme.heroGradient()) else Modifier)
				.padding(horizontal = 20.dp, vertical = 14.dp),
			horizontalArrangement = Arrangement.spacedBy(12.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
				Text(label(if (tun) "tun" else "manual"), style = MaterialTheme.typography.labelLarge)
				Text(
					label(
						when (state) {
							VpnSessionState.Stopped -> "stopped"
							is VpnSessionState.Starting -> "starting"
							is VpnSessionState.Ready -> "running"
							is VpnSessionState.Failed -> if (state.reason == SessionFailure.Startup) "startupFailed" else "unexpectedExit"
						},
					),
					style = MaterialTheme.typography.headlineMedium,
					fontWeight = FontWeight.SemiBold,
				)
			}
			Box(
				Modifier
					.size(56.dp)
					.drawBehind {
						for (radius in listOf(39.dp, 52.dp, 69.dp)) {
							drawCircle(ink.copy(alpha = 0.14f), radius.toPx(), style = Stroke(1.dp.toPx()))
						}
					}.background(power, CircleShape),
				contentAlignment = Alignment.Center,
			) {
				DesktopIcon(
					Res.drawable.power_settings_new,
					action,
					Modifier.size(28.dp),
					tint = if (state.running) scheme.primary else scheme.onPrimary,
				)
			}
		}
	}
}

@Composable
private fun Metric(
	download: Boolean,
	total: Long?,
	rate: Long,
	modifier: Modifier,
) {
	val accent = trafficColor(download)
	Surface(modifier = modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
		Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.SpaceBetween) {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				val icon = if (download) Res.drawable.arrow_downward else Res.drawable.arrow_upward
				DesktopIcon(icon, null, Modifier.size(18.dp), tint = accent)
				Text(label(if (download) "download" else "upload"), style = MaterialTheme.typography.labelLarge, color = accent)
			}
			Text(
				"${bytes(rate)}/s",
				style = MaterialTheme.typography.titleLarge,
				fontWeight = FontWeight.SemiBold,
			)
			FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				Text(
					label(if (download) "totalDownload" else "totalUpload"),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
				Text(bytes(total), style = MaterialTheme.typography.labelMedium)
			}
		}
	}
}

@Composable
private fun RuntimeValue(
	icon: DrawableResource,
	title: String,
	value: String,
) {
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		DesktopIcon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.secondary)
		Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
		Text(value, style = MaterialTheme.typography.titleSmall)
	}
}

internal fun bytes(value: Long?): String {
	if (value == null) return "—"
	var quantity = value.toDouble()
	val units = listOf("B", "KiB", "MiB", "GiB", "TiB", "PiB", "EiB")
	var unit = 0
	while (quantity >= 1024 && unit < units.lastIndex) {
		quantity /= 1024
		unit++
	}
	return "${formatByteQuantity(quantity)} ${units[unit]}"
}
