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
import rs.wings.shared.data.Overview
import rs.wings.shared.data.OverviewRepository
import rs.wings.shared.service.SessionFailure
import rs.wings.shared.service.VpnSessionState
import rs.wings.shared.viewmodel.OverviewPanel
import rs.wings.shared.viewmodel.sampleTraffic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class OverviewPanelTest {
	private class Repository(
		val load: suspend (Int) -> Overview,
	) : OverviewRepository {
		var calls = 0

		override suspend fun getOverview() = load(++calls)
	}

	@Test
	fun cachedPageRefreshesImmediatelyButNeverReusesAPreviousSession() =
		runTest {
			val session = MutableStateFlow<VpnSessionState>(VpnSessionState.Starting())
			val panel = OverviewPanel(session, backgroundScope, initialDelayMillis = 1000, retainSnapshot = true)
			val repository =
				Repository {
					check(it != 2) { "offline" }
					Overview(connectionCount = it)
				}
			val first = backgroundScope.launch { panel.observe(repository) }
			advanceTimeBy(3000)
			assertEquals(0, repository.calls)
			session.value = VpnSessionState.Ready()
			advanceTimeBy(1000)
			assertEquals(0, repository.calls)
			runCurrent()
			first.cancelAndJoin()
			advanceTimeBy(6000)
			assertEquals(1, repository.calls)
			var error: String? = null
			val returned = backgroundScope.launch { panel.observe(repository) { error = it.message } }
			runCurrent()
			assertEquals("offline", error)
			assertEquals(1, assertNotNull(panel.uiState.value.sample).totals.connectionCount)
			returned.cancelAndJoin()
			session.value = VpnSessionState.Failed(SessionFailure.UnexpectedExit)
			runCurrent()
			assertNull(panel.uiState.value.sample)
			session.value = VpnSessionState.Ready()
			backgroundScope.launch { panel.observe(repository) }
			runCurrent()
			assertEquals(2, repository.calls)
			advanceTimeBy(1000)
			runCurrent()
			assertEquals(3, assertNotNull(panel.uiState.value.sample).totals.connectionCount)
		}

	@Test
	fun livePageResetsRatesAfterFailureAndClearsOnHide() =
		runTest {
			val session = MutableStateFlow<VpnSessionState>(VpnSessionState.Ready())
			val panel = OverviewPanel(session, backgroundScope)
			val repository =
				Repository {
					check(it != 2) { "offline" }
					Overview(downloadTotal = it * 100L)
				}
			val page = backgroundScope.launch { panel.observe(repository) }
			runCurrent()
			assertEquals(0L, assertNotNull(panel.uiState.value.sample).down)
			advanceTimeBy(3000)
			runCurrent()
			assertNull(panel.uiState.value.sample)
			assertEquals("offline", assertNotNull(panel.uiState.value.failure).message)
			advanceTimeBy(3000)
			runCurrent()
			assertNull(panel.uiState.value.failure)
			assertEquals(0L, assertNotNull(panel.uiState.value.sample).down)
			page.cancelAndJoin()
			assertNull(panel.uiState.value.sample)
		}

	@Test
	fun cancelledRefreshCannotReplaceTheCachedSnapshot() =
		runTest {
			val release = CompletableDeferred<Unit>()
			val session = MutableStateFlow<VpnSessionState>(VpnSessionState.Ready())
			val panel = OverviewPanel(session, backgroundScope, retainSnapshot = true)
			val repository =
				Repository {
					if (it > 1) withContext(NonCancellable) { release.await() }
					Overview(connectionCount = it)
				}
			val page = backgroundScope.launch { panel.observe(repository) }
			advanceTimeBy(3000)
			runCurrent()
			assertEquals(2, repository.calls)
			page.cancel()
			release.complete(Unit)
			page.join()
			assertEquals(1, assertNotNull(panel.uiState.value.sample).totals.connectionCount)
		}

	@Test
	fun ratesUseElapsedTimeAndResetWhenCountersRegress() {
		val first = sampleTraffic(null, Overview(downloadTotal = 120, uploadTotal = 50), 0)
		val next = sampleTraffic(first, Overview(downloadTotal = 620, uploadTotal = 150), 500_000_000)
		assertEquals(1000L, next.down)
		assertEquals(200L, next.up)
		assertEquals(0L, sampleTraffic(next, first.totals, 1_000_000_000).down)
		assertEquals(0L, sampleTraffic(first, next.totals, 0).up)
	}
}
