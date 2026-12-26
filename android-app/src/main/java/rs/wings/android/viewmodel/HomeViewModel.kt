package rs.wings.android.viewmodel

import android.content.Intent
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import rs.wings.android.R
import rs.wings.android.data.AppData
import rs.wings.android.service.VpnController
import rs.wings.android.service.VpnStartResult
import rs.wings.shared.data.Overview
import rs.wings.shared.data.OverviewRepository
import rs.wings.shared.service.VpnSessionState
import rs.wings.shared.viewmodel.OverviewPanel
import rs.wings.shared.viewmodel.TrafficSample
import rs.wings.shared.viewmodel.withSample

data class HomeUiState(
	val session: VpnSessionState = VpnSessionState.Stopped,
	val history: List<TrafficSample> = emptyList(),
) {
	val isVpnRunning get() = session.running
	val overview get() = history.lastOrNull()?.totals ?: Overview()
	val hasLoadedOverview get() = history.isNotEmpty()
}

sealed interface HomeAction {
	data object StartVpn : HomeAction

	data object RestartVpn : HomeAction

	data object StopVpn : HomeAction

	data class PermissionResult(
		val granted: Boolean,
	) : HomeAction
}

sealed interface HomeEffect {
	data class RequestVpnPermission(
		val intent: Intent,
	) : HomeEffect

	data class Message(
		val resource: Int,
		val detail: String? = null,
	) : HomeEffect
}

internal enum class VpnPermission { Start, Restart, Cancelled }

class HomeViewModel(
	private val overviewRepository: OverviewRepository,
	private val vpn: VpnController,
	private val savedState: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
	constructor(savedState: SavedStateHandle) : this(AppData.core, AppData.vpn, savedState)

	private val panel = OverviewPanel(vpn.session, viewModelScope, initialDelayMillis = 1000, retainSnapshot = true)
	val uiState =
		panel.uiState
			.runningFold(HomeUiState(session = vpn.session.value)) { previous, current ->
				HomeUiState(current.session, previous.history.withSample(current.sample))
			}.stateIn(viewModelScope, SharingStarted.Eagerly, HomeUiState(session = vpn.session.value))
	private val effectChannel = Channel<HomeEffect>(Channel.BUFFERED)
	private var pendingPermission: VpnPermission?
		get() = savedState["vpn-permission"]
		set(value) {
			savedState["vpn-permission"] = value
		}
	val effects = effectChannel.receiveAsFlow()

	fun onAction(action: HomeAction) {
		when (action) {
			HomeAction.StartVpn -> if (pendingPermission == null) startVpn()
			HomeAction.RestartVpn -> if (pendingPermission == null) startVpn(restart = true)
			HomeAction.StopVpn -> {
				if (pendingPermission != null) pendingPermission = VpnPermission.Cancelled
				vpn.stop()
			}
			is HomeAction.PermissionResult -> {
				val pending = pendingPermission
				pendingPermission = null
				if (action.granted && pending != VpnPermission.Cancelled) startVpn(pending == VpnPermission.Restart && vpn.session.value.running)
			}
		}
	}

	private fun startVpn(restart: Boolean = false) {
		if (restart) {
			viewModelScope.launch {
				try {
					handleStartResult(vpn.restart(), restart = true)
				} catch (e: CancellationException) {
					throw e
				} catch (e: Exception) {
					effectChannel.send(HomeEffect.Message(R.string.home_restart_failed, e.localizedMessage ?: e.toString()))
				}
			}
		} else {
			handleStartResult(vpn.start(), restart = false)
		}
	}

	private fun handleStartResult(
		result: VpnStartResult,
		restart: Boolean,
	) {
		when (result) {
			VpnStartResult.Started -> Unit
			VpnStartResult.MissingProfile -> effectChannel.trySend(HomeEffect.Message(R.string.home_select_profile_first))
			is VpnStartResult.PermissionRequired -> {
				pendingPermission = if (restart) VpnPermission.Restart else VpnPermission.Start
				effectChannel.trySend(HomeEffect.RequestVpnPermission(result.intent))
			}
		}
	}

	/** The resumed destination owns this collection, including in-flight FFI requests. */
	suspend fun observe() {
		panel.observe(overviewRepository) { e ->
			effectChannel.send(HomeEffect.Message(R.string.home_stats_error, e.message ?: e.toString()))
		}
	}
}
