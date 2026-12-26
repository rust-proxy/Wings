package rs.wings.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.WindowPlacement
import com.compose.sdl.ComposeNativeWindow

internal fun interface WindowHitTest {
	// Return a cleanup action, or null to keep the system title bar.
	fun install(window: ComposeNativeWindow): (() -> Unit)?
}

internal expect val windowHitTest: WindowHitTest?

@Composable
internal fun NativeTitleBar(
	window: ComposeNativeWindow,
	hitTest: WindowHitTest,
	onClose: () -> Unit,
	onUnsupported: () -> Unit,
) {
	DisposableEffect(window) {
		val uninstall = hitTest.install(window)
		if (uninstall == null) onUnsupported()
		onDispose { uninstall?.invoke() }
	}
	Row(Modifier.fillMaxWidth().height(titleBarHeight).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
		Box(Modifier.weight(1f).height(titleBarHeight).padding(start = captionButtonsWidth), contentAlignment = Alignment.Center) {
			Text(window.title, style = MaterialTheme.typography.labelLarge)
		}
		val maximized = window.placement == WindowPlacement.Maximized
		CaptionButtons(
			maximized = maximized,
			onMinimize = { window.isMinimized = true },
			onToggleMaximize = { window.placement = if (maximized) WindowPlacement.Floating else WindowPlacement.Maximized },
			onClose = onClose,
		)
	}
}
