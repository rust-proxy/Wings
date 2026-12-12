package rs.wings.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import rs.wings.android.service.VpnSessionState
import java.io.File

internal class DesktopSession(
	private val scope: CoroutineScope,
) {
	private val service = TunService(DesktopCore.bundledFile())
	val state = MutableStateFlow<VpnSessionState>(VpnSessionState.Stopped)
	var controller by mutableStateOf<DesktopController?>(null)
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
			controller = status.id?.let { DesktopController(status, service::request) }
		}
		active = status.takeIf { it.id != null }
		state.value = if (active == null) VpnSessionState.Stopped else VpnSessionState.Ready()
		reportStatusError(status.error)
	}

	suspend fun observe() {
		try {
			attach(service.status())
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			error = e.localizedMessage
		} finally {
			busy = false
		}
		while (true) {
			delay(2000)
			if (busy || manual != null || !installed) continue
			val before = revision
			try {
				val status = service.status()
				if (revision == before) attach(status)
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				if (revision == before) reportStatusError(e.localizedMessage)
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
				error = e.localizedMessage
			} finally {
				busy = false
				if (active == null && manual == null) state.value = VpnSessionState.Stopped
			}
		}
	}

	fun manage(install: Boolean) =
		action {
			service.manage(install)
			attach(service.status())
		}

	fun start(
		profile: File,
		tun: Boolean,
		name: String,
	) {
		if (busy || manual != null || active != null) return
		if (tun) {
			action {
				state.value = VpnSessionState.Starting()
				if (!service.status().installed) service.manage(true)
				attach(service.start(profile, name))
			}
			return
		}
		revision++
		dismissedError = null
		error = null
		state.value = VpnSessionState.Starting()
		manual =
			scope.launch {
				try {
					DesktopCore.bundled().run(profile) { api ->
						controller = api
						state.value = VpnSessionState.Ready()
					}
				} catch (e: CancellationException) {
					throw e
				} catch (e: Exception) {
					error = e.localizedMessage
				} finally {
					controller = null
					manual = null
					state.value = VpnSessionState.Stopped
				}
			}
	}

	fun stop() =
		action {
			val id = active?.id
			if (id != null) {
				service.request("stop", mapOf("id" to id))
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
