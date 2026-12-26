package rs.wings.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rs.wings.android.R
import rs.wings.android.formatSize
import rs.wings.shared.viewmodel.TRAFFIC_WINDOW_NANOS
import rs.wings.shared.viewmodel.TrafficSample

@Composable
internal fun TrafficSummary(history: List<TrafficSample>) {
	Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
		val sample = history.lastOrNull()
		val scheme = MaterialTheme.colorScheme
		val down = scheme.primary
		val up = scheme.tertiary
		val peak = history.maxOfOrNull { maxOf(it.down, it.up) } ?: 0L
		Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
			Text(stringResource(R.string.traffic_summary), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
			Text(stringResource(R.string.traffic_minute), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
		}
		Surface(shape = MaterialTheme.shapes.large, color = scheme.surfaceContainer) {
			Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
				Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
					TrafficValue(true, sample?.down, sample?.totals?.downloadTotal, down, Modifier.weight(1f))
					TrafficValue(false, sample?.up, sample?.totals?.uploadTotal, up, Modifier.weight(1f))
				}
				Box(Modifier.fillMaxWidth().height(84.dp), contentAlignment = Alignment.Center) {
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
								val x = size.width * (1f - (end - point.timeNanos).toFloat() / TRAFFIC_WINDOW_NANOS)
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
						Text(stringResource(R.string.traffic_waiting), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
					}
				}
				Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
					Text(stringResource(R.string.traffic_ago), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
					Text(stringResource(R.string.traffic_now), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
				}
			}
		}
	}
}

@Composable
private fun TrafficValue(
	download: Boolean,
	rate: Long?,
	total: Long?,
	color: Color,
	modifier: Modifier = Modifier,
) {
	Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
			Icon(if (download) Icons.Default.ArrowDownward else Icons.Default.ArrowUpward, null, Modifier.size(18.dp), tint = color)
			Text(
				stringResource(if (download) R.string.traffic_download else R.string.traffic_upload),
				color = color,
				style = MaterialTheme.typography.labelLarge,
			)
		}
		Text(
			text = if (rate == null) "—" else stringResource(R.string.traffic_rate, formatSize(rate)),
			style = MaterialTheme.typography.titleLarge,
			autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = MaterialTheme.typography.titleLarge.fontSize, stepSize = 1.sp),
			maxLines = 1,
			fontWeight = FontWeight.SemiBold,
		)
		Text(
			text = stringResource(R.string.traffic_total, total?.let(::formatSize) ?: "—"),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}
