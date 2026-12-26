package rs.wings.android.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.window.core.layout.WindowSizeClass
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import rs.wings.android.R
import rs.wings.android.ui.snackbar.SnackbarController.Companion.showMessage
import rs.wings.android.viewmodel.PanelViewModel
import rs.wings.shared.data.ProxyInfo
import rs.wings.shared.viewmodel.PanelAction
import rs.wings.shared.viewmodel.PanelLoad
import rs.wings.shared.viewmodel.PanelUiState
import rs.wings.shared.viewmodel.ProxyDelay

// Constants
private const val DELAY_EXCELLENT_MS = 300
private const val DELAY_GOOD_MS = 600

@Destination<RootGraph>
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PanelScreen(
	windowSizeClass: WindowSizeClass,
	navigator: DestinationsNavigator,
	modifier: Modifier = Modifier,
	viewModel: PanelViewModel = viewModel(),
) {
	val uiState by viewModel.uiState.collectAsStateWithLifecycle()
	val context = LocalContext.current
	val lifecycleOwner = LocalLifecycleOwner.current
	LaunchedEffect(viewModel, lifecycleOwner) {
		lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
			launch { viewModel.observe() }
			launch {
				viewModel.effects.collect { showMessage(context.getString(it.resource, it.detail)) }
			}
		}
	}

	Scaffold(
		modifier = modifier,
		topBar = {
			TopAppBar(
				title = { Text(stringResource(R.string.panel_screen)) },
				actions = {
					IconButton(onClick = { viewModel.onAction(PanelAction.Refresh) }, enabled = uiState.isVpnRunning && !uiState.isLoading) {
						Icon(
							imageVector = Icons.Default.Refresh,
							contentDescription = stringResource(R.string.refresh),
						)
					}
				},
				windowInsets = WindowInsets(),
			)
		},
	) { padding ->
		ProxyTab(
			state = uiState,
			columns =
				when {
					windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_LARGE_LOWER_BOUND) -> 4
					windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) -> 3
					windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) -> 2
					else -> 1
				},
			onSelectProxy = { groupName, proxyName -> viewModel.onAction(PanelAction.SelectProxy(groupName, proxyName)) },
			onTestGroupDelay = { group -> viewModel.onAction(PanelAction.TestGroupDelay(group)) },
			modifier = Modifier.padding(padding).fillMaxSize(),
		)
	}
}

@Composable
private fun ProxyTab(
	state: PanelUiState,
	columns: Int,
	onSelectProxy: (String, String) -> Unit,
	onTestGroupDelay: (String) -> Unit,
	modifier: Modifier = Modifier,
) {
	var query by rememberSaveable { mutableStateOf("") }
	var byLatency by rememberSaveable { mutableStateOf(false) }
	var expanded by rememberSaveable { mutableStateOf(emptyList<String>()) }
	val groups = remember(state.proxies, query) { filterProxyGroups(state.groups, query) }
	val types = remember(state.proxies) { state.proxyTypes }
	val searching = query.isNotBlank()
	val scheme = MaterialTheme.colorScheme
	Column(modifier) {
		if (state.proxies.isNotEmpty() && (groups.isNotEmpty() || searching)) {
			Row(
				Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(8.dp),
			) {
				TextField(
					value = query,
					onValueChange = { query = it },
					modifier = Modifier.weight(1f),
					placeholder = { Text(stringResource(R.string.proxy_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
					leadingIcon = { Icon(Icons.Default.Search, null) },
					trailingIcon =
						if (query.isNotEmpty()) {
							{ IconButton(onClick = { query = "" }) { Icon(Icons.Default.Clear, stringResource(R.string.clear_search)) } }
						} else {
							null
						},
					singleLine = true,
					shape = MaterialTheme.shapes.extraLarge,
					colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
				)
				FilledTonalIconToggleButton(checked = byLatency, onCheckedChange = { byLatency = it }) {
					Icon(Icons.AutoMirrored.Filled.Sort, stringResource(R.string.proxy_sort))
				}
			}
		}
		if (state.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
		if (groups.isEmpty() && !state.isLoading) {
			Column(
				Modifier.fillMaxSize().padding(24.dp),
				verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
				horizontalAlignment = Alignment.CenterHorizontally,
			) {
				Surface(shape = MaterialTheme.shapes.extraLarge, color = scheme.secondaryContainer) {
					Icon(Icons.Outlined.Hub, contentDescription = null, modifier = Modifier.padding(18.dp).size(32.dp))
				}
				val message =
					when {
						!state.isVpnRunning -> R.string.proxy_stopped_hint
						state.load == PanelLoad.Failed -> R.string.proxy_groups_error
						searching -> R.string.proxy_no_results
						else -> R.string.proxy_groups_empty
					}
				Text(stringResource(message), textAlign = TextAlign.Center, color = scheme.onSurfaceVariant)
			}
		}
		val listState = rememberLazyListState()
		LaunchedEffect(listState) {
			snapshotFlow { query to byLatency }.drop(1).collect { listState.scrollToItem(0) }
		}
		val sorted =
			remember(groups, byLatency, if (byLatency) state.delays else null) {
				if (byLatency) groups.map { it.copy(all = sortByLatency(it.all, state.delays)) } else groups
			}
		LazyColumn(
			state = listState,
			modifier = Modifier.fillMaxSize(),
			contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
		) {
			sorted.forEach { group ->
				val open = searching || group.name in expanded
				item(key = "group:" + group.name, contentType = "header") {
					ProxyHeader(
						group = group,
						open = open,
						searching = searching,
						onExpand = { expanded = if (open) expanded - group.name else expanded + group.name },
						onTest = { onTestGroupDelay(group.name) },
					)
				}
				if (open) {
					val rows = (group.all.size + columns - 1) / columns
					items(count = rows, key = { "row:$it:" + group.name }, contentType = { "options" }) { row ->
						val last = row == rows - 1
						Surface(
							shape = if (last) RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp) else RectangleShape,
							color = scheme.surfaceContainer,
						) {
							Row(
								Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = if (last) 8.dp else 0.dp),
								horizontalArrangement = Arrangement.spacedBy(4.dp),
							) {
								repeat(columns) { column ->
									val option = group.all.getOrNull(row * columns + column)
									if (option != null) {
										ProxyItem(
											option = option,
											isSelected = option == group.now,
											delay = state.delays[option],
											type = types[option],
											onSelect = { onSelectProxy(group.name, option) },
											modifier = Modifier.weight(1f),
										)
									} else {
										Spacer(Modifier.weight(1f))
									}
								}
							}
						}
					}
				}
			}
		}
	}
}

internal fun filterProxyGroups(
	groups: List<ProxyInfo>,
	query: String,
): List<ProxyInfo> {
	val term = query.trim()
	if (term.isEmpty()) return groups
	return groups.mapNotNull { group ->
		if (group.name.contains(term, ignoreCase = true)) return@mapNotNull group
		val matches = group.all.filter { it.contains(term, ignoreCase = true) }
		if (matches.isEmpty()) null else group.copy(all = matches)
	}
}

internal fun sortByLatency(
	options: List<String>,
	delays: Map<String, ProxyDelay>,
): List<String> =
	options.sortedBy { option ->
		when (val delay = delays[option]) {
			is ProxyDelay.Measured -> delay.millis
			ProxyDelay.Timeout -> Int.MAX_VALUE
			else -> Int.MAX_VALUE - 1
		}
	}

@Composable
private fun ProxyHeader(
	group: ProxyInfo,
	open: Boolean,
	searching: Boolean,
	onExpand: () -> Unit,
	onTest: () -> Unit,
) {
	val scheme = MaterialTheme.colorScheme
	val rotation by animateFloatAsState(if (open) 180f else 0f, animationSpec = tween(180), label = "expand")
	Surface(
		modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
		shape = if (open) RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp) else MaterialTheme.shapes.large,
		color = scheme.surfaceContainer,
	) {
		Row(Modifier.padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
			Row(
				modifier = Modifier.weight(1f).clickable(enabled = !searching, onClick = onExpand).padding(start = 16.dp, top = 12.dp, bottom = 12.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Column(Modifier.weight(1f)) {
					Text(
						group.name,
						style = MaterialTheme.typography.titleMedium,
						fontWeight = FontWeight.SemiBold,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
					Text(
						group.now ?: stringResource(R.string.none),
						style = MaterialTheme.typography.bodySmall,
						color = scheme.primary,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
				if (!searching) {
					Icon(
						Icons.Default.ExpandMore,
						stringResource(if (open) R.string.collapse else R.string.expand),
						Modifier.rotate(rotation),
						tint = scheme.onSurfaceVariant,
					)
				}
			}
			IconButton(onClick = onTest) {
				Icon(Icons.Default.Bolt, stringResource(R.string.test_latency), tint = scheme.secondary)
			}
		}
	}
}

@Composable
private fun ProxyItem(
	option: String,
	isSelected: Boolean,
	delay: ProxyDelay?,
	type: String?,
	onSelect: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val scheme = MaterialTheme.colorScheme
	Surface(
		selected = isSelected,
		onClick = onSelect,
		modifier = modifier,
		color = if (isSelected) scheme.primaryContainer else Color.Transparent,
		contentColor = if (isSelected) scheme.onPrimaryContainer else scheme.onSurface,
		shape = MaterialTheme.shapes.medium,
	) {
		Row(
			Modifier.heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = 8.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			Column(Modifier.weight(1f)) {
				Text(
					option,
					style = MaterialTheme.typography.bodyMedium,
					fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
				)
				if (!type.isNullOrBlank() && !option.equals(type, ignoreCase = true)) {
					Text(
						type.uppercase(),
						style = MaterialTheme.typography.labelSmall,
						color = LocalContentColor.current.copy(alpha = 0.78f),
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
			}
			if (isSelected) Icon(Icons.Default.Check, stringResource(R.string.selected), Modifier.size(18.dp))
			if (delay != null) {
				val text =
					when (delay) {
						ProxyDelay.Testing -> stringResource(R.string.testing)
						ProxyDelay.Timeout -> stringResource(R.string.timeout)
						is ProxyDelay.Measured -> stringResource(R.string.proxy_millis, delay.millis)
					}
				val color =
					when {
						isSelected -> scheme.onPrimaryContainer
						delay == ProxyDelay.Testing -> scheme.onSurfaceVariant
						delay is ProxyDelay.Measured && delay.millis < DELAY_EXCELLENT_MS -> scheme.tertiary
						delay is ProxyDelay.Measured && delay.millis < DELAY_GOOD_MS -> scheme.primary
						else -> scheme.error
					}
				Text(text, color = color, style = MaterialTheme.typography.labelMedium)
			}
		}
	}
}
