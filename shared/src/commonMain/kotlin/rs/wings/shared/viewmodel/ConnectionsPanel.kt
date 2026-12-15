package rs.wings.shared.viewmodel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rs.wings.shared.data.ConnectionsSnapshot
import rs.wings.shared.service.VpnSessionState
import rs.wings.shared.service.coreReadyChanges

sealed interface ConnectionRefresh {
	data object Idle : ConnectionRefresh

	data object Loading : ConnectionRefresh

	data class Failed(
		val message: String,
	) : ConnectionRefresh
}

data class ConnectionsUiState<T>(
	val connections: List<T> = emptyList(),
	val downloadTotal: Long = 0,
	val uploadTotal: Long = 0,
	val refresh: ConnectionRefresh = ConnectionRefresh.Idle,
	val hasSnapshot: Boolean = false,
) {
	val errorMessage get() = (refresh as? ConnectionRefresh.Failed)?.message
}

class ConnectionsPanel<T>(
	private val session: StateFlow<VpnSessionState>,
	private val fetch: suspend () -> ConnectionsSnapshot<T>,
) {
	private val state = MutableStateFlow(ConnectionsUiState<T>())
	val uiState = state.asStateFlow()
	private val observer = Mutex()

	/** A quick resume must wait for the previous observer's in-flight request and cleanup. */
	suspend fun observe(retainSnapshot: Boolean = false) {
		observer.withLock {
			try {
				pollWhileServiceRunning(
					session.coreReadyChanges.onEach { ready -> if (!ready) state.value = ConnectionsUiState() },
					intervalMillis = 2000,
					refresh = ::refresh,
				)
			} finally {
				if (!retainSnapshot || !session.value.coreReady) state.value = ConnectionsUiState()
			}
		}
	}

	private suspend fun refresh() {
		val previous = state.value
		val loading = previous.copy(refresh = ConnectionRefresh.Loading)
		state.value = loading
		try {
			val next =
				try {
					val snapshot = fetch()
					ConnectionsUiState(snapshot.connections, snapshot.downloadTotal, snapshot.uploadTotal, hasSnapshot = true)
				} catch (e: CancellationException) {
					throw e
				} catch (e: Exception) {
					previous.copy(
						connections = emptyList(),
						refresh = ConnectionRefresh.Failed(e.message ?: e.toString()),
						hasSnapshot = false,
					)
				}
			currentCoroutineContext().ensureActive()
			if (session.value.coreReady) state.value = next
		} finally {
			// Pausing during a refresh restores the last completed snapshot, never a loading state.
			state.compareAndSet(loading, previous)
		}
	}
}
