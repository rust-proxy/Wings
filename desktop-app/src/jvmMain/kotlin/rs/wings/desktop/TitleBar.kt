package rs.wings.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import com.jetbrains.WindowDecorations
import java.awt.Frame

@Composable
internal fun NativeTitleBar(
	window: Frame,
	decorations: WindowDecorations,
) {
	val bar = remember(decorations) { decorations.createCustomTitleBar().apply { height = titleBarHeight.value } }
	val color = MaterialTheme.colorScheme.surfaceContainerLow
	val dark = color.luminance() < 0.5f
	DisposableEffect(window, bar, dark) {
		bar.putProperty("controls.dark", dark)
		decorations.setCustomTitleBar(window, bar)
		onDispose { decorations.setCustomTitleBar(window, null) }
	}
	Box(
		Modifier.fillMaxWidth().height(titleBarHeight).background(color).pointerInput(bar) {
			// This strip has no Compose controls. Let JBR handle its native mouse actions.
			awaitPointerEventScope {
				while (true) {
					awaitPointerEvent()
					bar.forceHitTest(false)
				}
			}
		},
		contentAlignment = Alignment.Center,
	) {
		Text(window.title, style = MaterialTheme.typography.labelLarge)
	}
}

@Composable
internal fun FrameWindowScope.ComposeTitleBar(
	state: WindowState,
	onClose: () -> Unit,
) {
	Row(Modifier.fillMaxWidth().height(titleBarHeight).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
		WindowDraggableArea(Modifier.weight(1f)) {
			Box(
				Modifier.fillMaxWidth().height(titleBarHeight).padding(start = captionButtonsWidth),
				contentAlignment = Alignment.Center,
			) {
				Text(window.title, style = MaterialTheme.typography.labelLarge)
			}
		}
		CaptionButtons(state, onClose)
	}
}

@Composable
internal fun CaptionButtons(
	state: WindowState,
	onClose: () -> Unit,
) {
	val maximized = state.placement == WindowPlacement.Maximized
	CaptionButtons(
		maximized = maximized,
		onMinimize = { state.isMinimized = true },
		onToggleMaximize = { state.placement = if (maximized) WindowPlacement.Floating else WindowPlacement.Maximized },
		onClose = onClose,
	)
}
