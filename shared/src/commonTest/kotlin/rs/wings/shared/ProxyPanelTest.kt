package rs.wings.shared

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import rs.wings.shared.data.ProxyInfo
import rs.wings.shared.data.ProxyRepository
import rs.wings.shared.service.SessionFailure
import rs.wings.shared.service.VpnSessionState
import rs.wings.shared.viewmodel.PanelAction
import rs.wings.shared.viewmodel.PanelError
import rs.wings.shared.viewmodel.PanelLoad
import rs.wings.shared.viewmodel.PanelUiState
import rs.wings.shared.viewmodel.ProxyDelay
import rs.wings.shared.viewmodel.ProxyPanel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ProxyPanelTest {
	private fun TestScope.panel(
		repository: ProxyRepository,
		session: MutableStateFlow<VpnSessionState> = MutableStateFlow(VpnSessionState.Ready()),
	): ProxyPanel = ProxyPanel(repository, session, backgroundScope)

	@Test
	fun failedSessionsDoNotPollAndAReadyRetryStartsImmediately() =
		runTest {
			val vpn = MutableStateFlow<VpnSessionState>(VpnSessionState.Starting(7890))
			val repository = FakeProxies()
			val panel = panel(repository, vpn)
			val observing = backgroundScope.launch { panel.observe() }
			runCurrent()
			vpn.value = VpnSessionState.Failed(SessionFailure.Startup)
			runCurrent()
			assertFalse(vpn.value.running)
			assertEquals(0, repository.loads)
			vpn.value = VpnSessionState.Ready()
			runCurrent()
			assertEquals(1, repository.loads)
			vpn.value = VpnSessionState.Failed(SessionFailure.UnexpectedExit)
			runCurrent()
			assertEquals(PanelUiState(), panel.uiState.value)
			observing.cancelAndJoin()
		}

	@Test
	fun firstPanelFrameIsLoadingAndReadyControllerLoadsWithoutDelay() =
		runTest {
			val repository = FakeProxies()
			val panel = panel(repository)
			assertTrue(panel.uiState.value.isLoading)
			val observing = backgroundScope.launch { panel.observe() }
			runCurrent()
			assertEquals(1, repository.loads)
			assertTrue(
				panel.uiState.value.proxies
					.isNotEmpty(),
			)
			assertFalse(panel.uiState.value.isLoading)
			observing.cancelAndJoin()
		}

	@Test
	fun returningPanelKeepsCachedProxiesAndDiscardsCancelledRefreshResults() =
		runTest {
			val release = CompletableDeferred<Unit>()
			val repository =
				object : FakeProxies() {
					override suspend fun getProxies(): List<ProxyInfo> {
						val proxies = super.getProxies()
						if (loads == 1) return proxies
						withContext(NonCancellable) { release.await() }
						return emptyList()
					}
				}
			val panel = panel(repository)
			val first = backgroundScope.launch { panel.observe() }
			runCurrent()
			val cached = panel.uiState.value
			first.cancelAndJoin()
			assertEquals(cached, panel.uiState.value)
			val returned = backgroundScope.launch { panel.observe() }
			try {
				runCurrent()
				assertEquals(2, repository.loads)
				assertEquals(cached.proxies, panel.uiState.value.proxies)
				assertTrue(panel.uiState.value.isRefreshing)
				returned.cancel()
				release.complete(Unit)
				returned.join()
				assertEquals(cached, panel.uiState.value)
			} finally {
				release.complete(Unit)
				returned.cancelAndJoin()
			}
		}

	@Test
	fun startupFailureRetriesWhileShowingLoading() =
		runTest {
			val repository = FakeProxies().apply { fail = true }
			val panel = panel(repository)
			val observing = backgroundScope.launch { panel.observe() }
			runCurrent()
			assertEquals(1, repository.loads)
			assertTrue(panel.uiState.value.isLoading)
			assertFalse(panel.uiState.value.hasLoaded)
			repository.fail = false
			advanceTimeBy(1000)
			runCurrent()
			assertEquals(2, repository.loads)
			assertTrue(
				panel.uiState.value.proxies
					.isNotEmpty(),
			)
			assertFalse(panel.uiState.value.isLoading)
			observing.cancelAndJoin()
		}

	@Test
	fun hidingDuringStartupCancelsRetryAndReturningStillStartsInLoadingState() =
		runTest {
			val repository = FakeProxies().apply { fail = true }
			val panel = panel(repository)
			val first = backgroundScope.launch { panel.observe() }
			runCurrent()
			first.cancelAndJoin()
			advanceTimeBy(1000)
			runCurrent()
			assertEquals(1, repository.loads)
			assertTrue(panel.uiState.value.isLoading)
			repository.fail = false
			val returned = backgroundScope.launch { panel.observe() }
			runCurrent()
			assertEquals(2, repository.loads)
			assertFalse(panel.uiState.value.isLoading)
			returned.cancelAndJoin()
		}

	@Test
	fun stoppingVpnWhilePanelIsHiddenInvalidatesCacheWithoutFetching() =
		runTest {
			val vpn = MutableStateFlow<VpnSessionState>(VpnSessionState.Ready())
			val repository = FakeProxies()
			val panel = panel(repository, vpn)
			val first = backgroundScope.launch { panel.observe() }
			runCurrent()
			assertTrue(
				panel.uiState.value.proxies
					.isNotEmpty(),
			)
			first.cancelAndJoin()
			vpn.value = VpnSessionState.Stopped
			runCurrent()
			assertEquals(PanelUiState(), panel.uiState.value)
			vpn.value = VpnSessionState.Ready()
			runCurrent()
			assertTrue(
				panel.uiState.value.proxies
					.isEmpty(),
			)
			assertTrue(panel.uiState.value.isLoading)
			assertEquals(1, repository.loads)
			val returned = backgroundScope.launch { panel.observe() }
			runCurrent()
			assertEquals(2, repository.loads)
			assertFalse(panel.uiState.value.isLoading)
			returned.cancelAndJoin()
		}

	@Test
	fun hidingPanelRestoresPreviousDelayAfterCancellingTest() =
		runTest {
			val repository =
				object : FakeProxies() {
					override suspend fun getProxyDelay(name: String): Int = awaitCancellation()
				}
			val panel = panel(repository)
			val observing = backgroundScope.launch { panel.observe() }
			runCurrent()
			val cached = panel.uiState.value
			panel.onAction(PanelAction.TestGroupDelay("group"))
			runCurrent()
			assertEquals(ProxyDelay.Testing, panel.uiState.value.delays["leaf"])
			observing.cancelAndJoin()
			assertEquals(cached, panel.uiState.value)
		}

	@Test
	fun emptyResultAndFailedStartupFinishLoading() =
		runTest {
			val empty =
				panel(
					object : FakeProxies() {
						override suspend fun getProxies(): List<ProxyInfo> = emptyList()
					},
				)
			val observingEmpty = backgroundScope.launch { empty.observe() }
			runCurrent()
			assertTrue(empty.uiState.value.hasLoaded)
			assertTrue(
				empty.uiState.value.proxies
					.isEmpty(),
			)
			assertFalse(empty.uiState.value.isLoading)
			observingEmpty.cancelAndJoin()

			val repository = FakeProxies().apply { fail = true }
			val failed = panel(repository)
			val observingFailed = backgroundScope.launch { failed.observe() }
			runCurrent()
			advanceTimeBy(1000)
			runCurrent()
			assertEquals(2, repository.loads)
			assertFalse(failed.uiState.value.isLoading)
			assertEquals(PanelError.LoadProxies, failed.effects.first().reason)
			observingFailed.cancelAndJoin()
		}

	@Test
	fun refreshAndSelectionNeverOverlapRepositoryMutations() =
		runTest {
			withTimeout(5000) {
				val refreshStarted = CompletableDeferred<Unit>()
				val release = CompletableDeferred<Unit>()
				var refreshing = false
				var selectionCalls = 0
				val repository =
					object : FakeProxies() {
						override suspend fun getProxies(): List<ProxyInfo> {
							if (loads == 1) {
								refreshing = true
								refreshStarted.complete(Unit)
								release.await()
								refreshing = false
							}
							return super.getProxies()
						}

						override suspend fun selectProxy(
							groupName: String,
							proxyName: String,
						) {
							assertFalse(refreshing)
							selectionCalls++
							super.selectProxy(groupName, proxyName)
						}
					}
				val panel = panel(repository)
				val observing = launch { panel.observe() }
				try {
					panel.uiState.first { it.proxies.isNotEmpty() }
					panel.onAction(PanelAction.Refresh)
					refreshStarted.await()
					panel.onAction(PanelAction.SelectProxy("group", "leaf"))
					repeat(5) { yield() }
					assertEquals(0, selectionCalls)
					release.complete(Unit)
					panel.uiState.first { it.proxies.firstOrNull()?.now == "leaf" }
					assertEquals(1, selectionCalls)
					assertEquals(3, repository.loads)
				} finally {
					release.complete(Unit)
					observing.cancelAndJoin()
				}
			}
		}

	@Test
	fun delayTestsUseLeavesDeduplicateAndStopWithTheService() =
		runTest {
			withTimeout(5000) {
				val vpn = MutableStateFlow<VpnSessionState>(VpnSessionState.Ready())
				val requested = Channel<String>(Channel.UNLIMITED)
				val cancellation = CompletableDeferred<Unit>()
				var cancelled = false
				val repository =
					object : FakeProxies() {
						override suspend fun getProxyDelay(name: String): Int {
							requested.send(name)
							try {
								awaitCancellation()
							} finally {
								cancelled = true
								cancellation.complete(Unit)
							}
						}
					}
				val panel = panel(repository, vpn)
				val observing = launch { panel.observe() }
				try {
					panel.uiState.first { it.proxies.isNotEmpty() }
					panel.onAction(PanelAction.TestGroupDelay("group"))
					assertEquals("leaf", requested.receive())
					panel.onAction(PanelAction.TestGroupDelay("group"))
					repeat(5) { yield() }
					assertTrue(requested.tryReceive().isFailure)
					assertEquals(ProxyDelay.Testing, panel.uiState.value.delays["leaf"])
					vpn.value = VpnSessionState.Stopped
					cancellation.await()
					panel.uiState.first { it == PanelUiState() }
					assertTrue(cancelled)
				} finally {
					observing.cancelAndJoin()
				}
			}
		}

	@Test
	fun hidingPanelCancelsSelectionAndDoesNotReplayHiddenActions() =
		runTest {
			withTimeout(5000) {
				val selected = CompletableDeferred<Unit>()
				val refreshed = CompletableDeferred<Unit>()
				var cancelled = false
				val repository =
					object : FakeProxies() {
						override suspend fun getProxies(): List<ProxyInfo> =
							super.getProxies().also {
								if (loads == 2) refreshed.complete(Unit)
							}

						override suspend fun selectProxy(
							groupName: String,
							proxyName: String,
						) {
							selected.complete(Unit)
							try {
								awaitCancellation()
							} finally {
								cancelled = true
							}
						}
					}
				val panel = panel(repository)
				val first = launch { panel.observe() }
				val cached = panel.uiState.first { it.proxies.isNotEmpty() }
				panel.onAction(PanelAction.SelectProxy("group", "leaf"))
				selected.await()
				first.cancelAndJoin()
				assertTrue(cancelled)
				assertEquals(cached, panel.uiState.value)
				panel.onAction(PanelAction.Refresh)
				val returned = launch { panel.observe() }
				try {
					refreshed.await()
					assertEquals(2, repository.loads)
				} finally {
					returned.cancelAndJoin()
				}
			}
		}

	@Test
	fun failedRefreshPreservesProxiesAndSelectionRefreshesInTheSameOperation() =
		runTest {
			withTimeout(5000) {
				val repository = FakeProxies()
				val panel = panel(repository)
				val observing = launch { panel.observe() }
				try {
					val initial = panel.uiState.first { it.proxies.isNotEmpty() }
					repository.fail = true
					panel.onAction(PanelAction.Refresh)
					assertEquals(PanelError.LoadProxies, panel.effects.first().reason)
					assertEquals(PanelLoad.Failed, panel.uiState.value.load)
					assertEquals(initial.proxies, panel.uiState.value.proxies)
					assertFalse(panel.uiState.value.isRefreshing)
					repository.fail = false
					panel.onAction(PanelAction.SelectProxy("group", "leaf"))
					panel.uiState.first { it.proxies.first().now == "leaf" }
					assertEquals(3, repository.loads)
				} finally {
					observing.cancelAndJoin()
				}
			}
		}
}

private open class FakeProxies : ProxyRepository {
	var loads = 0
	var fail = false
	private var selected: String? = null

	override suspend fun getProxies(): List<ProxyInfo> {
		loads++
		check(!fail) { "controller unavailable" }
		return listOf(
			ProxyInfo("group", "Selector", listOf("leaf", "nested", "leaf"), selected),
			ProxyInfo("nested", "URLTest", listOf("leaf")),
			ProxyInfo("leaf", "Shadowsocks", lastDelay = 20),
		)
	}

	override suspend fun getProxyDelay(name: String): Int = 42

	override suspend fun selectProxy(
		groupName: String,
		proxyName: String,
	) {
		selected = proxyName
	}
}
