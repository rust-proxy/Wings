package rs.wings.shared.service

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

enum class SessionFailure { Startup, UnexpectedExit }

sealed class VpnSessionState(
	open val mixedPort: Int? = null,
) {
	data object Stopped : VpnSessionState()

	data class Starting(
		override val mixedPort: Int? = null,
	) : VpnSessionState()

	/** The controller has answered a probe and the host's required resources are ready. */
	data class Ready(
		override val mixedPort: Int? = null,
	) : VpnSessionState()

	data class Failed(
		val reason: SessionFailure,
	) : VpnSessionState()

	val running: Boolean get() = this is Starting || this is Ready
	val coreReady: Boolean get() = this is Ready
	val localProxyUrl: String? get() = mixedPort?.let { "http://127.0.0.1:$it" }

	/** Classify an exit once, even if a disconnect follows the terminal event. */
	fun onCoreExit(requested: Boolean = false): VpnSessionState =
		when {
			requested && running -> Stopped
			this is Starting -> Failed(SessionFailure.Startup)
			this is Ready -> Failed(SessionFailure.UnexpectedExit)
			else -> this
		}
}

/** Port announcements during startup should not restart page requests. */
val Flow<VpnSessionState>.coreReadyChanges: Flow<Boolean>
	get() = map { it.coreReady }.distinctUntilChanged()
