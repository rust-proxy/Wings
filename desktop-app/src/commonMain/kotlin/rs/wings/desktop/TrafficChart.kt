package rs.wings.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import rs.wings.shared.viewmodel.TrafficSample

private const val MINUTE_NANOS = 60_000_000_000L

internal fun List<TrafficSample>.withSample(sample: TrafficSample?): List<TrafficSample> {
	if (sample == null) return emptyList()
	val last = lastOrNull()
	if (last != null) {
		val reset =
			sample.timeNanos < last.timeNanos ||
				sample.totals.downloadTotal < last.totals.downloadTotal ||
				sample.totals.uploadTotal < last.totals.uploadTotal
		if (reset) return listOf(sample)
	}
	return filter { sample.timeNanos - it.timeNanos in 1..MINUTE_NANOS } + sample
}

@Composable
internal fun trafficColor(download: Boolean): Color {
	val scheme = MaterialTheme.colorScheme
	return when {
		download -> scheme.primary
		scheme.surface.luminance() < 0.5f -> Color(0xFF55DCC7)
		else -> Color(0xFF007968)
	}
}

@Composable
internal fun TrafficChart(
	sample: TrafficSample?,
	running: Boolean,
) {
	var history by remember { mutableStateOf(emptyList<TrafficSample>()) }
	LaunchedEffect(sample) { history = history.withSample(sample) }
	val scheme = MaterialTheme.colorScheme
	val down = trafficColor(true)
	val up = trafficColor(false)
	val peak = history.maxOfOrNull { maxOf(it.down, it.up) } ?: 0L
	Surface(shape = MaterialTheme.shapes.large, color = scheme.surfaceContainerLow) {
		Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
			FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
				Text(label("traffic"), style = MaterialTheme.typography.titleSmall)
				Text(label("lastMinute"), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
				if (history.size >= 2) {
					Text("↓ ${label("download")}", color = down, style = MaterialTheme.typography.labelMedium)
					Text("↑ ${label("upload")}", color = up, style = MaterialTheme.typography.labelMedium)
					Text(
						"${label("peakRate")}  ${bytes(peak)}/s",
						style = MaterialTheme.typography.labelMedium,
						color = scheme.onSurfaceVariant,
					)
				}
			}
			Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
				Canvas(Modifier.matchParentSize()) {
					for (i in 0..3) {
						val y = size.height * i / 3f
						drawLine(scheme.outlineVariant.copy(alpha = 0.42f), Offset(0f, y), Offset(size.width, y))
					}
					val end = history.lastOrNull()?.timeNanos ?: return@Canvas
					if (history.size < 2) return@Canvas

					fun drawSeries(
						color: Color,
						value: (TrafficSample) -> Long,
					) {
						val path = Path()
						val bottom = size.height - 2.dp.toPx()
						var startX = 0f
						for ((index, point) in history.withIndex()) {
							val x = size.width * (1f - (end - point.timeNanos).toFloat() / MINUTE_NANOS)
							val y = bottom * (1f - 0.94f * value(point) / peak.coerceAtLeast(1))
							if (index == 0) {
								startX = x
								path.moveTo(x, y)
							} else {
								path.lineTo(x, y)
							}
						}
						drawPath(path, color, style = Stroke(2.dp.toPx()))
						path.lineTo(size.width, bottom)
						path.lineTo(startX, bottom)
						path.close()
						drawPath(path, Brush.verticalGradient(listOf(color.copy(alpha = 0.18f), Color.Transparent)))
					}
					drawSeries(down) { it.down }
					drawSeries(up) { it.up }
				}
				if (history.size < 2) {
					Text(
						label(if (running) "waitingTraffic" else "trafficStopped"),
						style = MaterialTheme.typography.bodyMedium,
						color = scheme.onSurfaceVariant,
					)
				}
			}
			if (history.size >= 2) {
				Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
					Text("−60 s", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
					Text("−30 s", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
					Text("0 s", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
				}
			}
		}
	}
}
