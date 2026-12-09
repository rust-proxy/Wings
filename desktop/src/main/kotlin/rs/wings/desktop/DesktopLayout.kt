package rs.wings.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.DrawableResource
import rs.wings.desktop.resources.Res
import rs.wings.desktop.resources.dashboard
import rs.wings.desktop.resources.home
import rs.wings.desktop.resources.settings
import rs.wings.desktop.resources.text_snippet

internal enum class DesktopPage(
	val title: String,
	val icon: DrawableResource,
) {
	Overview("overview", Res.drawable.home),
	Proxies("proxies", Res.drawable.dashboard),
	Profile("profiles", Res.drawable.text_snippet),
	Settings("settings", Res.drawable.settings),
}

@Composable
internal fun DesktopLayout(
	page: DesktopPage,
	onNavigate: (DesktopPage) -> Unit,
	error: String?,
	content: @Composable () -> Unit,
) {
	val pages = rememberSaveableStateHolder()
	BoxWithConstraints(Modifier.fillMaxSize()) {
		val compact = maxWidth < 600.dp
		val gutter = if (compact) 16.dp else 28.dp
		Row {
			if (!compact) {
				NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
					Spacer(Modifier.height(12.dp))
					DesktopPage.entries.forEach { item ->
						NavigationRailItem(
							selected = page == item,
							onClick = { onNavigate(item) },
							icon = { DesktopIcon(item.icon, null) },
							label = { Text(label(item.title)) },
						)
					}
				}
			}
			Column(Modifier.weight(1f).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
				Column(
					Modifier
						.weight(1f)
						.widthIn(max = 1160.dp)
						.fillMaxWidth()
						.padding(horizontal = gutter, vertical = 16.dp),
					verticalArrangement = Arrangement.spacedBy(12.dp),
				) {
					if (error != null) ErrorNotice(error)
					pages.SaveableStateProvider(page) { content() }
				}
				if (compact) {
					NavigationBar {
						DesktopPage.entries.forEach { item ->
							NavigationBarItem(
								selected = page == item,
								onClick = { onNavigate(item) },
								icon = { DesktopIcon(item.icon, null) },
								label = { Text(label(item.title)) },
							)
						}
					}
				}
			}
		}
	}
}

@Composable
internal fun PageHeading(
	page: DesktopPage,
	actions: @Composable () -> Unit = {},
) {
	Row(
		modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Text(label(page.title), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium)
		actions()
	}
}

@Composable
internal fun ErrorNotice(message: String) {
	Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer) {
		Box(
			Modifier
				.fillMaxWidth()
				.heightIn(max = 92.dp)
				.verticalScroll(rememberScrollState())
				.padding(12.dp),
		) {
			SelectionContainer { Text(message, style = MaterialTheme.typography.bodyMedium) }
		}
	}
}
