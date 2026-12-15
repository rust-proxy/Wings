package rs.wings.shared.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import uniffi.wings_controller.ClashController
import uniffi.wings_controller.Connection
import uniffi.wings_controller.ConnectionsResponse
import uniffi.wings_controller.ControllerException
import uniffi.wings_controller.DelayHistory
import uniffi.wings_controller.MemoryResponse
import uniffi.wings_controller.Metadata
import uniffi.wings_controller.NoHandle
import uniffi.wings_controller.OverviewResponse
import uniffi.wings_controller.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class ControllerRepositoryTest {
	@Test
	fun connectionSnapshotPreservesOrderChainsAndLongTotals() =
		runBlocking {
			val metadata = Metadata("tcp", "Tun", "192.0.2.1", "192.0.2.2", 443u, "example.test")
			val first = Connection("B", metadata, 5, 12, "12:00", listOf("Exit", "Group"), "MATCH")
			val second = first.copy(id = "A", chains = listOf("DIRECT"))
			val response = ConnectionsResponse(4_294_967_300L, 2_500_000_000L, listOf(first, second))
			val repository =
				ControllerRepository {
					object : ClashController(NoHandle) {
						override suspend fun getConnections() = response
					}
				}
			val snapshot = repository.getConnectionsSnapshot().toSnapshot()
			assertEquals(listOf(first, second), snapshot.connections)
			assertEquals(listOf("Exit", "Group"), snapshot.connections.first().chains)
			assertEquals(4_294_967_300L, snapshot.downloadTotal)
			assertEquals(2_500_000_000L, snapshot.uploadTotal)
		}

	@Test
	fun overviewClampsUnsignedCountsAndKeepsMemoryAndTrafficTotals() =
		runBlocking {
			val repository =
				ControllerRepository {
					object : ClashController(NoHandle) {
						override suspend fun getOverview() = OverviewResponse(MemoryResponse(512, 1024), ULong.MAX_VALUE, 300, 90)
					}
				}
			assertEquals(Overview(MemoryUsage(512, 1024), Int.MAX_VALUE, 300, 90), repository.getOverview())
		}

	@Test
	fun proxyHistoryUsesTheLastSampleOrNull() =
		runBlocking {
			val history = listOf(DelayHistory("first", 10), DelayHistory("last", 42))
			val repository =
				ControllerRepository {
					object : ClashController(NoHandle) {
						override suspend fun getProxies() =
							listOf(
								Proxy("Group", "Selector", listOf("Exit"), "Exit", emptyList()),
								Proxy("Exit", "Direct", emptyList(), null, history),
							)
					}
				}
			assertEquals(
				listOf(ProxyInfo("Group", "Selector", listOf("Exit"), "Exit"), ProxyInfo("Exit", "Direct", lastDelay = 42)),
				repository.getProxies(),
			)
		}

	@Test
	fun requestFailuresKeepTheirCauseAndCancellationPassesThrough() =
		runBlocking {
			val failure = ControllerException.Request("Service unavailable")
			val cancelled = CancellationException("Page hidden")
			val repository =
				ControllerRepository {
					object : ClashController(NoHandle) {
						override suspend fun getOverview(): OverviewResponse = throw failure

						override suspend fun getConnections(): ConnectionsResponse = throw cancelled
					}
				}
			val error = assertFailsWith<IllegalStateException> { repository.getOverview() }
			assertEquals(failure.reason, error.message)
			assertSame(failure, error.cause)
			assertSame(cancelled, assertFailsWith<CancellationException> { repository.getConnectionsSnapshot() })
		}
}
