package rs.wings.desktop

import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.DrawableResource
import rs.wings.desktop.resources.Res
import rs.wings.desktop.resources.window_close
import rs.wings.desktop.resources.window_maximize
import rs.wings.desktop.resources.window_minimize
import rs.wings.desktop.resources.window_restore

internal val titleBarHeight = 36.dp
private val captionButtonWidth = 44.dp
internal val captionButtonsWidth = captionButtonWidth * 3

@Composable
internal fun CaptionButtons(
	maximized: Boolean,
	onMinimize: () -> Unit,
	onToggleMaximize: () -> Unit,
	onClose: () -> Unit,
) {
	CaptionButton(Res.drawable.window_minimize, label("minimizeWindow"), onMinimize)
	if (maximized) {
		CaptionButton(Res.drawable.window_restore, label("restoreWindow"), onToggleMaximize)
	} else {
		CaptionButton(Res.drawable.window_maximize, label("maximizeWindow"), onToggleMaximize)
	}
	CaptionButton(Res.drawable.window_close, label("closeWindow"), onClose)
}

@Composable
private fun CaptionButton(
	icon: DrawableResource,
	description: String,
	onClick: () -> Unit,
) {
	IconButton(onClick = onClick, modifier = Modifier.size(width = captionButtonWidth, height = titleBarHeight)) {
		DesktopIcon(icon, description, Modifier.size(16.dp))
	}
}
