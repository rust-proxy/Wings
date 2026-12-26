package rs.wings.android.ui

import android.app.Activity.RESULT_OK
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.TextSnippet
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
import com.ramcosta.composedestinations.generated.destinations.ConnectionsScreenDestination
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlinx.coroutines.launch
import rs.wings.android.MainActivity
import rs.wings.android.R
import rs.wings.android.ui.components.NavigationItem
import rs.wings.android.ui.components.RuntimeCard
import rs.wings.android.ui.components.TrafficSummary
import rs.wings.android.ui.components.VpnStatusCard
import rs.wings.android.ui.components.select
import rs.wings.android.ui.snackbar.SnackbarController.Companion.showMessage
import rs.wings.android.viewmodel.HomeAction
import rs.wings.android.viewmodel.HomeEffect
import rs.wings.android.viewmodel.HomeUiState
import rs.wings.android.viewmodel.HomeViewModel
import rs.wings.android.viewmodel.SettingsViewModel

private enum class HomeMenu { Actions, ConfirmRestart }

@Destination<RootGraph>(start = true)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
	windowSizeClass: WindowSizeClass,
	navigator: DestinationsNavigator,
	modifier: Modifier = Modifier,
	viewModel: HomeViewModel = viewModel(),
	settings: SettingsViewModel = viewModel(),
) {
	val context = LocalContext.current
	val activity = LocalActivity.current as? MainActivity
	var menu by remember { mutableStateOf<HomeMenu?>(null) }

	val vpnPermissionLauncher =
		rememberLauncherForActivityResult(
			contract = ActivityResultContracts.StartActivityForResult(),
			onResult = { result ->
				viewModel.onAction(HomeAction.PermissionResult(result.resultCode == RESULT_OK))
			},
		)

	val uiState by viewModel.uiState.collectAsStateWithLifecycle()
	val isVpnRunning = uiState.isVpnRunning
	val profiles = profileViewModel()
	val profileActions = rememberProfileActions(profiles)
	val lifecycleOwner = LocalLifecycleOwner.current
	LaunchedEffect(viewModel, lifecycleOwner) {
		lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
			launch { viewModel.observe() }
		}
	}
	LaunchedEffect(viewModel, lifecycleOwner, vpnPermissionLauncher) {
		lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
			viewModel.effects.collect { effect ->
				when (effect) {
					is HomeEffect.RequestVpnPermission -> vpnPermissionLauncher.launch(effect.intent)
					is HomeEffect.Message ->
						showMessage(
							if (effect.detail == null) context.getString(effect.resource) else context.getString(effect.resource, effect.detail),
						)
				}
			}
		}
	}

	// Restart confirmation dialog
	if (menu == HomeMenu.ConfirmRestart) {
		AlertDialog(
			onDismissRequest = { menu = null },
			title = { Text(stringResource(R.string.restart_confirm_title)) },
			text = { Text(stringResource(R.string.restart_confirm_message)) },
			confirmButton = {
				TextButton(
					onClick = {
						menu = null
						viewModel.onAction(HomeAction.RestartVpn)
					},
				) {
					Text(stringResource(R.string.confirm))
				}
			},
			dismissButton = {
				TextButton(onClick = { menu = null }) {
					Text(stringResource(R.string.cancel))
				}
			},
		)
	}

	Scaffold(
		modifier = modifier.fillMaxSize(),
		topBar = {
			TopAppBar(
				title = { Text(stringResource(R.string.home_title)) },
				actions = {
					Box {
						IconButton(onClick = { menu = HomeMenu.Actions }) {
							Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.action_more))
						}
						DropdownMenu(expanded = menu == HomeMenu.Actions, onDismissRequest = { menu = null }) {
							DropdownMenuItem(
								text = { Text(stringResource(R.string.action_exit_ui_keep_vpn)) },
								enabled = isVpnRunning && activity != null,
								onClick = {
									menu = null
									activity?.exitUiKeepingVpn()
								},
							)
							DropdownMenuItem(
								text = { Text(stringResource(R.string.action_restart)) },
								enabled = isVpnRunning,
								onClick = {
									menu = HomeMenu.ConfirmRestart
								},
							)
						}
					}
				},
				windowInsets = WindowInsets(),
			)
		},
	) { padding ->
		val wide = windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)
		val mode = stringResource(if (settings.kernelSuEnabled) R.string.mode_tproxy else R.string.stat_vpn)
		val active = profiles.activeProfile
		Column(
			Modifier
				.padding(padding)
				.fillMaxSize()
				.verticalScroll(rememberScrollState())
				.padding(horizontal = 16.dp, vertical = 8.dp),
			verticalArrangement = Arrangement.spacedBy(12.dp),
		) {
			if (!isVpnRunning && !profiles.hasActivePath) {
				if (profiles.profiles.isEmpty()) {
					FirstProfile(profileActions.importFrom)
				} else {
					StartupSettings(null, mode, navigator)
				}
				return@Column
			}
			val status: @Composable () -> Unit = {
				VpnStatusCard(
					session = uiState.session,
					mode = mode,
					profileName = active?.name,
					onClick = { viewModel.onAction(if (isVpnRunning) HomeAction.StopVpn else HomeAction.StartVpn) },
				)
			}
			val summary: @Composable () -> Unit = {
				if (isVpnRunning) {
					TrafficSummary(uiState.history)
				} else {
					StartupSettings(active?.name, mode, navigator)
					Text(
						stringResource(R.string.startup_hint),
						modifier = Modifier.padding(horizontal = 4.dp),
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
			}
			if (wide) {
				Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
					Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
						status()
						if (isVpnRunning) RuntimeSummary(uiState, navigator, showHeading = false)
					}
					Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { summary() }
				}
			} else {
				status()
				summary()
				if (isVpnRunning) RuntimeSummary(uiState, navigator)
			}
		}
	}
}

@Composable
private fun RuntimeSummary(
	state: HomeUiState,
	navigator: DestinationsNavigator,
	showHeading: Boolean = true,
) {
	Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
		if (showHeading) OverviewHeading(stringResource(R.string.runtime_details))
		RuntimeCard(
			memory = state.overview.memory,
			connections = state.overview.connectionCount,
			onConnectionsClick = { navigator.navigate(ConnectionsScreenDestination) },
		)
	}
}

@Composable
private fun StartupSettings(
	name: String?,
	mode: String,
	navigator: DestinationsNavigator,
) {
	Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
		OverviewHeading(stringResource(R.string.startup_profile))
		Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
			Column {
				StartupRow(Icons.AutoMirrored.Outlined.TextSnippet, name ?: stringResource(R.string.home_select_profile_first)) {
					navigator.select(NavigationItem.Profile, false)
				}
				HorizontalDivider(Modifier.padding(start = 56.dp))
				StartupRow(Icons.Default.Router, stringResource(R.string.proxy_mode) + " · " + mode) {
					navigator.select(NavigationItem.Settings, false)
				}
			}
		}
	}
}

@Composable
private fun StartupRow(
	icon: ImageVector,
	text: String,
	onClick: () -> Unit,
) {
	Row(
		Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(16.dp),
	) {
		Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
		Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
		Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
	}
}

@Composable
private fun OverviewHeading(title: String) {
	Text(title, Modifier.padding(start = 4.dp, top = 8.dp), style = MaterialTheme.typography.titleMedium)
}
