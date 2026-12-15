package rs.wings.shared

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import rs.wings.shared.data.ConnectionsSnapshot
import rs.wings.shared.service.VpnSessionState
import rs.wings.shared.viewmodel.ConnectionRefresh
import rs.wings.shared.viewmodel.ConnectionsPanel
import rs.wings.shared.viewmodel.ConnectionsUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionsPanelTest {
	@Test
	fun readySessionPollsEveryTwoSecondsAndRecoversAfterFailure() =
		runTest {
			val session = MutableStateFlow<VpnSessionState>(VpnSessionState.Starting())
			var calls = 0
			val panel =
				ConnectionsPanel(session) {
					check(++calls != 2) { "unavailable" }
					ConnectionsSnapshot(listOf(calls), 120, 30)
				}
			val observing = backgroundScope.launch { panel.observe() }
			runCurrent()
			assertEquals(0, calls)
			session.value = VpnSessionState.Ready()
			runCurrent()
			assertEquals(listOf(1), panel.uiState.value.connections)
			advanceTimeBy(2000)
			assertEquals(1, calls)
			runCurrent()
			val failure = panel.uiState.value
			assertEquals("unavailable", failure.errorMessage)
			assertFalse(failure.hasSnapshot)
			assertTrue(failure.connections.isEmpty())
			assertEquals(120L, failure.downloadTotal)
			assertEquals(30L, failure.uploadTotal)
			advanceTimeBy(2000)
			runCurrent()
			assertEquals(listOf(3), panel.uiState.value.connections)
			assertEquals(ConnectionRefresh.Idle, panel.uiState.value.refresh)
			observing.cancelAndJoin()
			assertEquals(ConnectionsUiState(), panel.uiState.value)
		}

	@Test
	fun pauseDiscardsLateRefreshAndResumesFromTheLastSnapshot() =
		runTest {
			val session = MutableStateFlow<VpnSessionState>(VpnSessionState.Ready())
			val release = CompletableDeferred<Unit>()
			var calls = 0
			val panel =
				ConnectionsPanel(session) {
					val request = ++calls
					if (request == 2) withContext(NonCancellable) { release.await() }
					ConnectionsSnapshot(listOf(request), 0, 0)
				}
			val first = backgroundScope.launch { panel.observe(retainSnapshot = true) }
			runCurrent()
			val cached = panel.uiState.value
			assertTrue(cached.hasSnapshot)
			advanceTimeBy(2000)
			runCurrent()
			assertEquals(ConnectionRefresh.Loading, panel.uiState.value.refresh)
			first.cancel()
			release.complete(Unit)
			first.join()
			advanceTimeBy(5000)
			assertEquals(2, calls)
			assertEquals(cached, panel.uiState.value)
			val resumed = backgroundScope.launch { panel.observe(retainSnapshot = true) }
			runCurrent()
			assertEquals(listOf(3), panel.uiState.value.connections)
			session.value = VpnSessionState.Stopped
			runCurrent()
			assertEquals(ConnectionsUiState(), panel.uiState.value)
			resumed.cancelAndJoin()
		}

	@Test
	fun stoppingInvalidatesLateFailureAndWaitsForCleanupBeforeRestart() =
		runTest {
			val session = MutableStateFlow<VpnSessionState>(VpnSessionState.Ready())
			val release = CompletableDeferred<Unit>()
			var calls = 0
			val panel =
				ConnectionsPanel(session) {
					if (++calls == 1) {
						withContext(NonCancellable) { release.await() }
						error("late failure")
					}
					ConnectionsSnapshot(emptyList<String>(), 0, 0)
				}
			val observing = backgroundScope.launch { panel.observe() }
			runCurrent()
			session.value = VpnSessionState.Stopped
			runCurrent()
			assertEquals(ConnectionsUiState(), panel.uiState.value)
			session.value = VpnSessionState.Ready()
			runCurrent()
			assertEquals(1, calls)
			release.complete(Unit)
			runCurrent()
			assertEquals(2, calls)
			assertTrue(panel.uiState.value.hasSnapshot)
			assertEquals(ConnectionRefresh.Idle, panel.uiState.value.refresh)
			observing.cancelAndJoin()
		}
}
