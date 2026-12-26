package rs.wings.desktop

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationItemIconPosition
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import org.jetbrains.compose.resources.DrawableResource
import rs.wings.desktop.resources.Res
import rs.wings.desktop.resources.dashboard
import rs.wings.desktop.resources.device_hub
import rs.wings.desktop.resources.home
import rs.wings.desktop.resources.menu
import rs.wings.desktop.resources.settings
import rs.wings.desktop.resources.text_snippet

internal fun desktopColors(dark: Boolean) =
	if (dark) {
		darkColorScheme(
			primary = Color(0xFFC3B6FF),
			surface = Color(0xFF15151D),
			surfaceContainerLow = Color(0xFF20202C),
			surfaceContainer = Color(0xFF292939),
			secondaryContainer = Color(0xFF393355),
			primaryContainer = Color(0xFF493E79),
		)
	} else {
		lightColorScheme(
			primary = Color(0xFF604AB6),
			surface = Color(0xFFF6F6FB),
			surfaceContainerLow = Color.White,
			surfaceContainer = Color(0xFFF0EFF9),
			secondaryContainer = Color(0xFFECE8FF),
			primaryContainer = Color(0xFFE5DFFF),
		)
	}

internal enum class DesktopPage(
	val title: String,
	val icon: DrawableResource,
) {
	Overview("overview", Res.drawable.home),
	Proxies("proxies", Res.drawable.dashboard),
	Connections("connectionsPage", Res.drawable.device_hub),
	Profile("profiles", Res.drawable.text_snippet),
	Settings("settings", Res.drawable.settings),
}

@Composable
internal fun DesktopLayout(
	page: DesktopPage,
	onNavigate: (DesktopPage) -> Unit,
	error: String?,
	onDismissError: (() -> Unit)? = null,
	content: @Composable (landscape: Boolean) -> Unit,
) {
	val pages = rememberSaveableStateHolder()
	BoxWithConstraints(Modifier.fillMaxSize()) {
		val sizeClass = WindowSizeClass.BREAKPOINTS_V2.computeWindowSizeClass(maxWidth.value, maxHeight.value)
		val gutter = if (sizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)) 28.dp else 16.dp
		val landscape = maxWidth > maxHeight && maxHeight >= 320.dp && maxWidth >= 480.dp
		val iconsAbove = maxWidth <= 680.dp
		val compact = maxHeight < 300.dp
		Row(Modifier.fillMaxSize()) {
			if (landscape) {
				DesktopNavigationRail(
					page,
					onNavigate,
					canExpand = sizeClass.isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND),
				)
			}
			Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
				Column(
					Modifier
						.weight(1f)
						.widthIn(max = 1160.dp)
						.fillMaxWidth()
						.padding(horizontal = gutter, vertical = if (compact) 6.dp else 14.dp),
					verticalArrangement = Arrangement.spacedBy(12.dp),
				) {
					if (error != null) ErrorNotice(error, onDismissError)
					pages.SaveableStateProvider(page) { content(landscape) }
				}
				if (!landscape) {
					if (compact) CompactNavigation(page, onNavigate) else DesktopBottomNavigation(page, onNavigate, iconsAbove)
				}
			}
		}
	}
}

@Composable
private fun DesktopNavigationRail(
	page: DesktopPage,
	onNavigate: (DesktopPage) -> Unit,
	canExpand: Boolean,
) {
	var open by rememberSaveable { mutableStateOf(false) }
	val expanded = canExpand && open
	val width by animateDpAsState(if (expanded) 184.dp else 92.dp)
	val colors = MaterialTheme.colorScheme
	Surface(Modifier.width(width).fillMaxHeight(), color = colors.surfaceContainerLow) {
		Column(
			Modifier.selectableGroup().padding(horizontal = 8.dp, vertical = 12.dp),
			verticalArrangement = Arrangement.spacedBy(4.dp),
			horizontalAlignment = Alignment.CenterHorizontally,
		) {
			if (canExpand) {
				Box(Modifier.fillMaxWidth().height(54.dp).padding(start = 14.dp)) {
					IconButton(onClick = { open = !open }) {
						DesktopIcon(Res.drawable.menu, label(if (expanded) "collapseNavigation" else "expandNavigation"))
					}
				}
			}
			for (item in DesktopPage.entries) {
				val selected = page == item
				Surface(
					selected = selected,
					onClick = { onNavigate(item) },
					shape = MaterialTheme.shapes.medium,
					color = if (selected) colors.secondaryContainer else colors.surfaceContainerLow,
					contentColor = if (selected) colors.primary else colors.onSurfaceVariant,
				) {
					if (width >= 155.dp) {
						Row(
							Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 14.dp),
							horizontalArrangement = Arrangement.spacedBy(12.dp),
							verticalAlignment = Alignment.CenterVertically,
						) {
							DesktopIcon(item.icon, null)
							Text(label(item.title), style = MaterialTheme.typography.labelLarge)
						}
					} else {
						Column(
							Modifier.fillMaxWidth().height(54.dp),
							verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
							horizontalAlignment = Alignment.CenterHorizontally,
						) {
							DesktopIcon(item.icon, null, Modifier.size(22.dp))
							Text(label(item.title), style = MaterialTheme.typography.labelSmall, maxLines = 1)
						}
					}
				}
			}
		}
	}
}

@Composable
private fun CompactNavigation(
	page: DesktopPage,
	onNavigate: (DesktopPage) -> Unit,
) {
	Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
		Row(Modifier.fillMaxWidth().selectableGroup()) {
			for (item in DesktopPage.entries) {
				Box(
					Modifier
						.weight(1f)
						.height(40.dp)
						.background(if (item == page) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
						.selectable(item == page, role = Role.Tab, onClick = { onNavigate(item) }),
					contentAlignment = Alignment.Center,
				) {
					val color = if (item == page) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
					DesktopIcon(item.icon, label(item.title), Modifier.size(21.dp), tint = color)
				}
			}
		}
	}
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DesktopBottomNavigation(
	page: DesktopPage,
	onNavigate: (DesktopPage) -> Unit,
	iconsAbove: Boolean,
) {
	ShortNavigationBar {
		DesktopPage.entries.forEach { item ->
			ShortNavigationBarItem(
				selected = page == item,
				onClick = { onNavigate(item) },
				iconPosition = if (iconsAbove) NavigationItemIconPosition.Top else NavigationItemIconPosition.Start,
				icon = { DesktopIcon(item.icon, null) },
				label = { Text(label(item.title)) },
			)
		}
	}
}

@Composable
internal fun PageHeading(
	page: DesktopPage,
	title: String = label(page.title),
	leading: @Composable () -> Unit = {},
	actions: @Composable () -> Unit = {},
) {
	Row(
		modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		leading()
		Text(
			title,
			Modifier.weight(1f),
			style = MaterialTheme.typography.headlineSmall,
			fontWeight = FontWeight.SemiBold,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
		)
		actions()
	}
}

@Composable
internal fun ErrorNotice(
	message: String,
	onDismiss: (() -> Unit)? = null,
) {
	NoticeBar(message, onDismiss, error = true)
}

@Composable
internal fun NoticeBar(
	message: String,
	onDismiss: (() -> Unit)?,
	error: Boolean = false,
) {
	val scheme = MaterialTheme.colorScheme
	Surface(shape = MaterialTheme.shapes.medium, color = if (error) scheme.errorContainer else scheme.secondaryContainer) {
		Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
			SelectionContainer(
				Modifier
					.weight(1f)
					.heightIn(max = 92.dp)
					.verticalScroll(rememberScrollState())
					.padding(12.dp),
			) {
				Text(message, style = MaterialTheme.typography.bodyMedium)
			}
			if (onDismiss != null) TextButton(onClick = onDismiss) { Text(label("dismiss")) }
		}
	}
}

@Composable
internal fun ScrollableColumn(
	modifier: Modifier = Modifier,
	content: @Composable ColumnScope.() -> Unit,
) {
	val scroll = rememberScrollState()
	Box(modifier) {
		Column(
			Modifier.fillMaxWidth().padding(end = 10.dp).verticalScroll(scroll),
			verticalArrangement = Arrangement.spacedBy(12.dp),
			content = content,
		)
		Box(Modifier.matchParentSize()) {
			PlatformVerticalScrollbar(scroll, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
		}
	}
}
