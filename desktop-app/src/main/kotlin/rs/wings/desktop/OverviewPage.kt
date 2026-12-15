package rs.wings.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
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
import rs.wings.shared.service.coreReadyChanges
import rs.wings.shared.viewmodel.pollWhileServiceRunning
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.text.NumberFormat

internal data class TrafficSample(
	val totals: Overview,
	val timeNanos: Long,
	val down: Long = 0,
	val up: Long = 0,
)

internal fun sampleTraffic(
	previous: TrafficSample?,
	current: Overview,
	now: Long = System.nanoTime(),
): TrafficSample {
	if (previous == null) return TrafficSample(current, now)
	val elapsed = now - previous.timeNanos
	val down = current.downloadTotal - previous.totals.downloadTotal
	val up = current.uploadTotal - previous.totals.uploadTotal
	if (elapsed <= 0 || down < 0 || up < 0) return TrafficSample(current, now)
	return TrafficSample(current, now, (down * 1e9 / elapsed).toLong(), (up * 1e9 / elapsed).toLong())
}

@Composable
internal fun OverviewPage(
	session: StateFlow<VpnSessionState>,
	controller: DesktopController?,
	visible: Boolean,
	tun: Boolean,
	profileName: String?,
	busy: Boolean,
	onPower: () -> Unit,
	onProfile: () -> Unit,
	onConnections: () -> Unit,
) {
	val state by session.collectAsState()
	var sample by remember(controller, visible, state.coreReady) { mutableStateOf<TrafficSample?>(null) }
	var failure by remember(controller) { mutableStateOf<String?>(null) }
	LaunchedEffect(session, controller, visible, state.coreReady) {
		if (controller == null || !controller.supportsOverview || !visible || !state.coreReady) return@LaunchedEffect
		pollWhileServiceRunning(session.coreReadyChanges, intervalMillis = 3000) {
			try {
				val current = controller.getOverview()
				sample = sampleTraffic(sample, current)
				failure = null
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				sample = null
				failure = e.localizedMessage ?: e.toString()
			}
		}
	}
	val stats = if (state == VpnSessionState.Stopped) Overview() else sample?.totals
	Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
		PageHeading(DesktopPage.Overview)
		BoxWithConstraints {
			val wide = maxWidth >= 700.dp
			val power: @Composable (Modifier) -> Unit = { modifier ->
				PowerCard(state, tun, profileName == null, busy, onPower, modifier)
			}
			val traffic: @Composable (Modifier) -> Unit = { modifier ->
				Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					val cell = Modifier.weight(1f).heightIn(min = if (wide) 136.dp else 88.dp)
					Metric(Res.drawable.arrow_downward, label("download"), bytes(stats?.downloadTotal), sample?.down ?: 0, cell)
					Metric(Res.drawable.arrow_upward, label("upload"), bytes(stats?.uploadTotal), sample?.up ?: 0, cell)
				}
			}
			if (wide) {
				Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
					power(Modifier.weight(1.15f))
					traffic(Modifier.weight(1f))
				}
			} else {
				Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
					power(Modifier.fillMaxWidth())
					traffic(Modifier.fillMaxWidth())
				}
			}
		}
		Surface(onClick = onConnections, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
			Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
				RuntimeValue(Res.drawable.device_hub, label("connections"), stats?.connectionCount?.toString() ?: "—", Modifier.weight(1f))
				RuntimeValue(Res.drawable.memory, label("memory"), bytes(stats?.memory?.inuse), Modifier.weight(1f))
			}
		}
		failure?.let { ErrorNotice(it.hideUrls()) }
		if (controller?.supportsOverview == false) Text(label("statsUpgrade"), style = MaterialTheme.typography.bodySmall)
		Surface(onClick = onProfile, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
			Row(
				Modifier.fillMaxWidth().padding(16.dp),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(12.dp),
			) {
				DesktopIcon(Res.drawable.description, label("profile"))
				Text(profileName ?: label("choose"), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
				DesktopIcon(Res.drawable.keyboard_arrow_right, null)
			}
		}
		controller?.endpoints.orEmpty().forEach { endpoint ->
			EndpointRow(endpoint, tun) { address ->
				Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(address), null)
			}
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

@Composable
private fun PowerCard(
	state: VpnSessionState,
	tun: Boolean,
	missingProfile: Boolean,
	busy: Boolean,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val scheme = MaterialTheme.colorScheme
	val container =
		when {
			state.running -> scheme.primary
			scheme.surface.luminance() < 0.5f -> scheme.secondaryContainer
			else -> scheme.inverseSurface
		}
	val ink = contentColorFor(container)
	val choose = missingProfile && !state.running
	val action =
		label(
			if (state.running) {
				"stop"
			} else if (choose) {
				"choose"
			} else {
				"start"
			},
		)
	Surface(
		onClick = onClick,
		enabled = !busy,
		modifier = modifier.semantics { onClick(label = action, action = null) },
		shape = MaterialTheme.shapes.extraLarge,
		color = container,
		contentColor = ink,
	) {
		Row(
			Modifier.heightIn(min = 136.dp).padding(horizontal = 24.dp, vertical = 18.dp),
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
					}.background(ink, CircleShape),
				contentAlignment = Alignment.Center,
			) {
				DesktopIcon(if (choose) Res.drawable.folder_open else Res.drawable.power_settings_new, action, Modifier.size(28.dp), tint = container)
			}
		}
	}
}

@Composable
private fun Metric(
	icon: DrawableResource,
	title: String,
	value: String,
	rate: Long,
	modifier: Modifier = Modifier,
) {
	Surface(modifier = modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
		Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.SpaceBetween) {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				DesktopIcon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
				Text(title, style = MaterialTheme.typography.labelLarge)
			}
			Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
			Text("${bytes(rate)}/s", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
		}
	}
}

@Composable
private fun RuntimeValue(
	icon: DrawableResource,
	title: String,
	value: String,
	modifier: Modifier = Modifier,
) {
	Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		DesktopIcon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.secondary)
		Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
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
	val format = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
	return "${format.format(quantity)} ${units[unit]}"
}
