package rs.wings.android.service

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

sealed class VpnSessionState(
	open val mixedPort: Int? = null,
) {
	data object Stopped : VpnSessionState()

	data class Starting(
		override val mixedPort: Int? = null,
	) : VpnSessionState()

	data class Ready(
		override val mixedPort: Int? = null,
	) : VpnSessionState()

	val running: Boolean get() = this !== Stopped
	val coreReady: Boolean get() = this is Ready
	val localProxyUrl: String? get() = mixedPort?.let { "http://127.0.0.1:$it" }
}

/** Port announcements during startup should not restart page requests. */
val Flow<VpnSessionState>.coreReadyChanges: Flow<Boolean>
	get() = map { it.coreReady }.distinctUntilChanged()
