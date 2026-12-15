package rs.wings.shared.viewmodel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rs.wings.shared.data.Overview
import rs.wings.shared.data.OverviewRepository
import rs.wings.shared.service.VpnSessionState
import rs.wings.shared.service.coreReadyChanges
import kotlin.time.TimeSource

data class TrafficSample(
	val totals: Overview,
	val timeNanos: Long,
	val down: Long = 0,
	val up: Long = 0,
)

private val origin = TimeSource.Monotonic.markNow()

fun sampleTraffic(
	previous: TrafficSample?,
	current: Overview,
	now: Long = origin.elapsedNow().inWholeNanoseconds,
): TrafficSample {
	if (previous == null) return TrafficSample(current, now)
	val elapsed = now - previous.timeNanos
	val down = current.downloadTotal - previous.totals.downloadTotal
	val up = current.uploadTotal - previous.totals.uploadTotal
	if (elapsed <= 0 || down < 0 || up < 0) return TrafficSample(current, now)
	return TrafficSample(current, now, (down * 1e9 / elapsed).toLong(), (up * 1e9 / elapsed).toLong())
}

data class OverviewState(
	val session: VpnSessionState,
	val sample: TrafficSample? = null,
	val failure: Exception? = null,
)

/** The owner invalidates snapshots across sessions. Only the visible page calls [observe]. */
class OverviewPanel(
	private val session: StateFlow<VpnSessionState>,
	scope: CoroutineScope,
	private val initialDelayMillis: Long = 0L,
	private val retainSnapshot: Boolean = false,
) {
	private val state = MutableStateFlow(OverviewState(session.value))
	val uiState = state.asStateFlow()
	private val observation = Mutex()

	init {
		scope.launch {
			session.collect { current ->
				state.update { if (current.coreReady) it.copy(session = current) else OverviewState(current) }
			}
		}
	}

	suspend fun observe(
		repository: OverviewRepository,
		onFailure: suspend (Exception) -> Unit = {},
	) = observation.withLock {
		try {
			pollWhileServiceRunning(
				session.coreReadyChanges,
				intervalMillis = 3000,
				initialDelayMillis = { if (state.value.sample == null) initialDelayMillis else 0L },
			) {
				val totals =
					try {
						repository.getOverview()
					} catch (e: CancellationException) {
						throw e
					} catch (e: Exception) {
						currentCoroutineContext().ensureActive()
						if (session.value.coreReady) {
							if (!retainSnapshot) state.value = OverviewState(session.value, failure = e)
							onFailure(e)
						}
						return@pollWhileServiceRunning
					}
				currentCoroutineContext().ensureActive()
				val current = session.value
				if (current.coreReady) state.update { OverviewState(current, sampleTraffic(it.sample, totals)) }
			}
		} finally {
			if (!retainSnapshot) state.update { it.copy(sample = null) }
		}
	}
}
