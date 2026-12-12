package rs.wings.android.viewmodel

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import rs.wings.android.data.AppData
import rs.wings.android.data.ConnectionsRepository
import rs.wings.android.service.VpnController
import rs.wings.shared.service.coreReadyChanges
import rs.wings.shared.viewmodel.pollWhileServiceRunning
import uniffi.wings_controller.Connection

sealed interface ConnectionRefresh {
	data object Idle : ConnectionRefresh

	data object Loading : ConnectionRefresh

	data class Failed(
		val message: String,
	) : ConnectionRefresh
}

data class ConnectionsUiState(
	val connections: List<Connection> = emptyList(),
	val downloadTotal: Long = 0,
	val uploadTotal: Long = 0,
	val refresh: ConnectionRefresh = ConnectionRefresh.Idle,
) {
	val errorMessage get() = (refresh as? ConnectionRefresh.Failed)?.message
}

class ConnectionsViewModel(
	private val repository: ConnectionsRepository = AppData.core,
	private val vpn: VpnController = AppData.vpn,
) : ViewModel() {
	private val state = MutableStateFlow(ConnectionsUiState())
	val uiState = state.asStateFlow()

	/** The destination lifecycle owns polling and cancels in-flight requests when hidden. */
	suspend fun observe() {
		try {
			pollWhileServiceRunning(
				vpn.session.coreReadyChanges.onEach { state.value = ConnectionsUiState() },
				intervalMillis = 2000,
				refresh = ::fetchConnections,
			)
		} finally {
			// A retained navigation entry should not retain the entire connection snapshot.
			state.value = ConnectionsUiState()
		}
	}

	private suspend fun fetchConnections() {
		state.update { it.copy(refresh = ConnectionRefresh.Loading) }
		try {
			val response = repository.getConnections()
			currentCoroutineContext().ensureActive()
			if (!vpn.session.value.coreReady) return
			state.value =
				ConnectionsUiState(
					connections = response.connections,
					downloadTotal = response.downloadTotal,
					uploadTotal = response.uploadTotal,
				)
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			currentCoroutineContext().ensureActive()
			if (!vpn.session.value.coreReady) return
			state.update { it.copy(connections = emptyList(), refresh = ConnectionRefresh.Failed(e.message ?: e.toString())) }
		}
	}
}
