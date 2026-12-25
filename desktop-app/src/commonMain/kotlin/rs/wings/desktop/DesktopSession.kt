package rs.wings.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import rs.wings.shared.data.ConnectionsSnapshot
import rs.wings.shared.data.OverviewRepository
import rs.wings.shared.data.ProxyRepository
import rs.wings.shared.service.SessionFailure
import rs.wings.shared.service.VpnSessionState

internal val json = Json { ignoreUnknownKeys = true }

@Serializable
internal class SessionInfo(
	val port: UShort,
	val secret: String,
	val endpoints: List<String>,
)

@Serializable
internal data class TunStatus(
	val installed: Boolean,
	val id: String? = null,
	val pid: Long? = null,
	val name: String? = null,
	val error: String? = null,
	val supportsOverview: Boolean = false,
	val supportsConnections: Boolean = false,
)

internal interface DesktopControllerApi :
	OverviewRepository,
	ProxyRepository,
	AutoCloseable {
	val endpoints: List<String>
	val supportsOverview: Boolean
	val supportsConnections: Boolean

	suspend fun getDesktopConnectionsSnapshot(): ConnectionsSnapshot<DesktopConnection>

	suspend fun getConnections(): List<DesktopConnection> = getDesktopConnectionsSnapshot().connections

	suspend fun checkReady()
}

internal interface DesktopCoreRunner {
	suspend fun run(
		profilePath: String,
		onReady: (DesktopControllerApi) -> Unit,
	)
}

internal interface DesktopTunGateway {
	suspend fun status(): TunStatus

	suspend fun start(
		profilePath: String,
		name: String,
	): TunStatus

	suspend fun stop(id: String)

	suspend fun manage(install: Boolean)

	fun connect(status: TunStatus): DesktopControllerApi
}

internal fun TunStatus.sessionState(): VpnSessionState =
	when {
		id != null -> VpnSessionState.Ready()
		error != null -> VpnSessionState.Failed(SessionFailure.UnexpectedExit)
		else -> VpnSessionState.Stopped
	}

internal class DesktopSession(
	private val scope: CoroutineScope,
	private val core: DesktopCoreRunner,
	private val service: DesktopTunGateway,
) {
	val state = MutableStateFlow<VpnSessionState>(VpnSessionState.Stopped)
	var controller by mutableStateOf<DesktopControllerApi?>(null)
		private set
	var error by mutableStateOf<String?>(null)
		private set
	var installed by mutableStateOf(false)
		private set
	var active by mutableStateOf<TunStatus?>(null)
		private set
	var busy by mutableStateOf(true)
		private set
	private var manual: Job? = null
	private var revision = 0L
	private var dismissedError: String? = null

	fun clearError() {
		dismissedError = error
		error = null
	}

	private fun reportStatusError(message: String?) {
		if (message != dismissedError) {
			dismissedError = null
			if (message != null) error = message
		}
	}

	private fun attach(status: TunStatus) {
		installed = status.installed
		if (active?.id != status.id) {
			controller?.close()
			controller = status.id?.let { service.connect(status) }
		}
		active = status.takeIf { it.id != null }
		val next = status.sessionState()
		// An idle service poll says nothing about a failed manual launch.
		if (next != VpnSessionState.Stopped || state.value !is VpnSessionState.Failed || error == null) {
			state.value = next
		}
		reportStatusError(status.error)
	}

	suspend fun observe(readStatus: suspend () -> TunStatus = service::status) {
		try {
			attach(readStatus())
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			error = e.message
		} finally {
			busy = false
		}
		while (true) {
			delay(2000)
			if (busy || manual != null || !installed) continue
			val before = revision
			try {
				val status = readStatus()
				if (revision == before) attach(status)
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				if (revision == before) reportStatusError(e.message)
			}
		}
	}

	private fun action(block: suspend () -> Unit) {
		if (busy) return
		revision++
		busy = true
		dismissedError = null
		error = null
		scope.launch {
			try {
				block()
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				error = e.message
				if (state.value is VpnSessionState.Starting) state.value = state.value.onCoreExit()
			} finally {
				busy = false
				if (active == null && manual == null && state.value !is VpnSessionState.Failed) state.value = VpnSessionState.Stopped
			}
		}
	}

	fun manage(install: Boolean) =
		action {
			service.manage(install)
			attach(service.status())
		}

	fun start(
		profilePath: String,
		tun: Boolean,
		name: String,
	) {
		if (busy || manual != null || active != null) return
		if (tun) {
			action {
				state.value = VpnSessionState.Starting()
				if (!service.status().installed) service.manage(true)
				attach(service.start(profilePath, name))
			}
			return
		}
		revision++
		dismissedError = null
		error = null
		state.value = VpnSessionState.Starting()
		manual =
			scope.launch(start = CoroutineStart.LAZY) {
				try {
					core.run(profilePath) { api ->
						controller = api
						state.value = VpnSessionState.Ready()
					}
				} catch (e: CancellationException) {
					throw e
				} catch (e: Exception) {
					error = e.message
					state.value = state.value.onCoreExit()
				} finally {
					controller = null
					manual = null
					if (state.value !is VpnSessionState.Failed) state.value = VpnSessionState.Stopped
				}
			}
		manual?.start()
	}

	fun stop() =
		action {
			val id = active?.id
			if (id != null) {
				service.stop(id)
				attach(service.status())
			} else {
				manual?.cancelAndJoin()
			}
		}

	suspend fun closeWindow() {
		revision++
		manual?.cancelAndJoin()
		controller?.close()
	}
}
