package rs.wings.android

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import rs.wings.android.data.ConnectionsRepository
import rs.wings.android.service.VpnController
import rs.wings.android.service.VpnStartResult
import rs.wings.android.service.vpnSessionStateFromWire
import rs.wings.android.service.wireCode
import rs.wings.android.viewmodel.ConnectionsUiState
import rs.wings.android.viewmodel.ConnectionsViewModel
import rs.wings.android.viewmodel.HomeAction
import rs.wings.android.viewmodel.HomeEffect
import rs.wings.android.viewmodel.HomeUiState
import rs.wings.android.viewmodel.HomeViewModel
import rs.wings.android.viewmodel.VpnPermission
import rs.wings.shared.data.MemoryUsage
import rs.wings.shared.data.Overview
import rs.wings.shared.data.OverviewRepository
import rs.wings.shared.service.VpnSessionState
import uniffi.wings_controller.ConnectionsResponse

@OptIn(ExperimentalCoroutinesApi::class)
class PageStateTest {
	private val viewModels = ViewModelStore()

	@Before
	fun setUp() {
		Dispatchers.setMain(UnconfinedTestDispatcher())
	}

	@After
	fun tearDown() {
		viewModels.clear()
		Dispatchers.resetMain()
	}

	private fun home(
		repository: OverviewRepository,
		vpn: FakeVpn = FakeVpn(running = true),
	): HomeViewModel = HomeViewModel(repository, vpn).also { viewModels.put("home", it) }

	@Test
	fun announcingMixedPortPreservesTheInFlightOverviewRequest() =
		runTest {
			val vpn = FakeVpn(running = true)
			vpn.session.value = VpnSessionState.Starting()
			val response = CompletableDeferred<Overview>()
			var requests = 0
			val home =
				home(
					object : OverviewRepository {
						override suspend fun getOverview(): Overview {
							requests++
							return response.await()
						}
					},
					vpn,
				)
			val observing = backgroundScope.launch { home.observe() }
			advanceTimeBy(3000)
			runCurrent()
			assertEquals(0, requests)
			vpn.session.value = VpnSessionState.Ready()
			advanceTimeBy(1000)
			runCurrent()
			assertEquals(1, requests)
			vpn.session.value = VpnSessionState.Ready(17890)
			runCurrent()
			response.complete(Overview(connectionCount = 7))
			runCurrent()
			assertEquals(7, home.uiState.value.overview.connectionCount)
			assertEquals(1, requests)
			observing.cancelAndJoin()
		}

	@Test
	fun returningHomePreservesOverviewAndRefreshesImmediatelyWithoutHiddenPolling() =
		runTest {
			val cached = Overview(MemoryUsage(1234, 4096), 7, 8000, 9000)
			val updated = cached.copy(connectionCount = 8, downloadTotal = 10000)
			val release = CompletableDeferred<Unit>()
			var calls = 0
			val home =
				home(
					object : OverviewRepository {
						override suspend fun getOverview(): Overview {
							calls++
							if (calls == 1) return cached
							release.await()
							return updated
						}
					},
				)
			val first = backgroundScope.launch { home.observe() }
			advanceTimeBy(1000)
			runCurrent()
			assertEquals(cached, home.uiState.value.overview)
			first.cancelAndJoin()
			advanceTimeBy(6000)
			runCurrent()
			assertEquals(1, calls)
			val returned = backgroundScope.launch { home.observe() }
			runCurrent()
			assertEquals(2, calls)
			assertEquals(cached, home.uiState.value.overview)
			release.complete(Unit)
			runCurrent()
			assertEquals(updated, home.uiState.value.overview)
			assertEquals(
				listOf(cached, updated),
				home.uiState.value.history
					.map { it.totals },
			)
			advanceTimeBy(2999)
			runCurrent()
			assertEquals(2, calls)
			advanceTimeBy(1)
			runCurrent()
			assertEquals(3, calls)
			returned.cancelAndJoin()
		}

	@Test
	fun hiddenHomeDiscardsLateResponseAndKeepsLastSnapshot() =
		runTest {
			val cached = Overview(connectionCount = 7)
			val release = CompletableDeferred<Unit>()
			var calls = 0
			val home =
				home(
					object : OverviewRepository {
						override suspend fun getOverview(): Overview {
							if (++calls == 1) return cached
							withContext(NonCancellable) { release.await() }
							return Overview(connectionCount = 99)
						}
					},
				)
			val first = backgroundScope.launch { home.observe() }
			advanceTimeBy(1000)
			runCurrent()
			first.cancelAndJoin()
			val returned = backgroundScope.launch { home.observe() }
			try {
				runCurrent()
				assertEquals(2, calls)
				returned.cancel()
				release.complete(Unit)
				returned.join()
				assertEquals(cached, home.uiState.value.overview)
			} finally {
				release.complete(Unit)
				returned.cancelAndJoin()
			}
		}

	@Test
	fun hiddenHomeInvalidatesOverviewAcrossVpnSessions() =
		runTest {
			val vpn = FakeVpn(running = true)
			var calls = 0
			val home =
				home(
					object : OverviewRepository {
						override suspend fun getOverview(): Overview = Overview(connectionCount = ++calls)
					},
					vpn,
				)
			val first = backgroundScope.launch { home.observe() }
			advanceTimeBy(1000)
			runCurrent()
			assertEquals(1, home.uiState.value.overview.connectionCount)
			first.cancelAndJoin()
			vpn.session.value = VpnSessionState.Stopped
			runCurrent()
			assertEquals(HomeUiState(), home.uiState.value)
			vpn.session.value = VpnSessionState.Ready()
			runCurrent()
			assertEquals(HomeUiState(session = VpnSessionState.Ready()), home.uiState.value)
			assertEquals(1, calls)
			val returned = backgroundScope.launch { home.observe() }
			runCurrent()
			assertEquals(1, calls)
			advanceTimeBy(1000)
			runCurrent()
			assertEquals(2, home.uiState.value.overview.connectionCount)
			returned.cancelAndJoin()
		}

	@Test
	fun failedHomeRefreshAfterTabSwitchKeepsSnapshotAndPollingRecovers() =
		runTest {
			val cached = Overview(connectionCount = 7, downloadTotal = 8000)
			var calls = 0
			val home =
				home(
					object : OverviewRepository {
						override suspend fun getOverview(): Overview {
							check(++calls != 2) { "controller unavailable" }
							return if (calls == 1) cached else cached.copy(connectionCount = 9)
						}
					},
				)
			val first = backgroundScope.launch { home.observe() }
			advanceTimeBy(1000)
			runCurrent()
			first.cancelAndJoin()
			val returned = backgroundScope.launch { home.observe() }
			runCurrent()
			assertEquals(2, calls)
			assertEquals(cached, home.uiState.value.overview)
			assertTrue(home.effects.first() is HomeEffect.Message)
			advanceTimeBy(3000)
			runCurrent()
			assertEquals(9, home.uiState.value.overview.connectionCount)
			returned.cancelAndJoin()
		}

	@Test
	fun connectionPageDiscardsLateResponseAfterItIsHidden() =
		runBlocking {
			withTimeout(5000) {
				val started = CompletableDeferred<Unit>()
				val release = CompletableDeferred<Unit>()
				val repository =
					object : ConnectionsRepository {
						override suspend fun getConnections(): ConnectionsResponse {
							started.complete(Unit)
							withContext(NonCancellable) { release.await() }
							return ConnectionsResponse(100, 200, emptyList())
						}
					}
				val connections = ConnectionsViewModel(repository, FakeVpn(running = true))
				val observing = launch { connections.observe() }
				try {
					started.await()
					observing.cancel()
					release.complete(Unit)
					observing.join()
					assertEquals(ConnectionsUiState(), connections.uiState.value)
				} finally {
					release.complete(Unit)
					observing.cancelAndJoin()
				}
			}
		}

	@Test
	fun restartUsesTheProxyControllerAndReportsMissingProfile() =
		runBlocking {
			val vpn = FakeVpn(running = true)
			val home = home(FakeOverview(), vpn)
			vpn.result = VpnStartResult.MissingProfile
			home.onAction(HomeAction.RestartVpn)
			assertEquals(1, vpn.restarts)
			assertEquals(0, vpn.starts)
			assertEquals(0, vpn.stops)
			assertEquals(HomeEffect.Message(R.string.home_select_profile_first), home.effects.first())
		}

	@Test
	fun serviceWireStatesPreserveStartupPortsAndIgnoreUnknownPhases() {
		assertEquals(0, VpnSessionState.Stopped.wireCode)
		assertEquals(1, VpnSessionState.Starting(7890).wireCode)
		assertEquals(2, VpnSessionState.Ready().wireCode)
		assertEquals(VpnSessionState.Stopped, vpnSessionStateFromWire(0, 7890))
		assertEquals(VpnSessionState.Starting(7890), vpnSessionStateFromWire(1, 7890))
		assertEquals(VpnSessionState.Ready(), vpnSessionStateFromWire(2, 0))
		assertEquals(null, vpnSessionStateFromWire(3, 7890))
	}

	@Test
	fun restoredPermissionRestartsOnlyIfTheRequestIsStillWanted() {
		val vpn = FakeVpn(running = true)
		val saved = SavedStateHandle(mapOf("vpn-permission" to VpnPermission.Restart))
		val home = HomeViewModel(FakeOverview(), vpn, saved).also { viewModels.put("restored", it) }
		home.onAction(HomeAction.PermissionResult(true))
		assertEquals(1, vpn.restarts)
		saved["vpn-permission"] = VpnPermission.Start
		home.onAction(HomeAction.StopVpn)
		home.onAction(HomeAction.PermissionResult(true))
		assertEquals(0, vpn.starts)
	}

	@Test
	fun deniedPermissionDoesNotStartVpnAndApprovedPermissionRechecksTheProfile() =
		runBlocking {
			val vpn = FakeVpn()
			val home = home(FakeOverview(), vpn)
			home.onAction(HomeAction.PermissionResult(false))
			assertEquals(0, vpn.starts)
			vpn.result = VpnStartResult.MissingProfile
			home.onAction(HomeAction.PermissionResult(true))
			assertEquals(1, vpn.starts)
			assertEquals(HomeEffect.Message(R.string.home_select_profile_first), home.effects.first())
			home.onAction(HomeAction.StopVpn)
			assertEquals(1, vpn.stops)
		}

	@Test
	fun overviewStopDiscardsEvenANonCooperativeLateResponse() =
		runBlocking {
			withTimeout(5000) {
				val started = CompletableDeferred<Unit>()
				val release = CompletableDeferred<Unit>()
				val repository =
					object : OverviewRepository {
						override suspend fun getOverview(): Overview {
							started.complete(Unit)
							withContext(NonCancellable) { release.await() }
							return Overview(connectionCount = 99)
						}
					}
				val vpn = FakeVpn(running = true)
				val home = home(repository, vpn)
				val observing = launch { home.observe() }
				try {
					started.await()
					vpn.session.value = VpnSessionState.Stopped
					yield()
					release.complete(Unit)
					home.uiState.first { !it.isVpnRunning }
					assertEquals(Overview(), home.uiState.value.overview)
				} finally {
					release.complete(Unit)
					observing.cancelAndJoin()
				}
			}
		}
}

private class FakeVpn(
	running: Boolean = false,
) : VpnController {
	override val session = MutableStateFlow<VpnSessionState>(if (running) VpnSessionState.Ready() else VpnSessionState.Stopped)
	var starts = 0
	var restarts = 0
	var stops = 0
	var result: VpnStartResult = VpnStartResult.Started

	override fun attach() = Unit

	override fun detach() = Unit

	override fun start(): VpnStartResult {
		starts++
		return result
	}

	override suspend fun restart(): VpnStartResult {
		restarts++
		return result
	}

	override fun stop() {
		stops++
		session.value = VpnSessionState.Stopped
	}
}

private class FakeOverview : OverviewRepository {
	override suspend fun getOverview() = Overview()
}
