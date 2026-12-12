package rs.wings.desktop

import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

// Outlined Material Icons from google/material-design-icons. See META-INF/licenses/material-design-icons.txt.
@Composable
internal fun DesktopIcon(
	resource: DrawableResource,
	description: String?,
	modifier: Modifier = Modifier,
	tint: Color = LocalContentColor.current,
) {
	Icon(painterResource(resource), description, modifier, tint)
}
