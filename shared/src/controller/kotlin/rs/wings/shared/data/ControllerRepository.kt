package rs.wings.shared.data

import uniffi.wings_controller.ClashController
import uniffi.wings_controller.ConnectionsResponse
import uniffi.wings_controller.ControllerException

fun ConnectionsResponse.toSnapshot() = ConnectionsSnapshot(connections, downloadTotal, uploadTotal)

open class ControllerRepository(
	createController: () -> ClashController,
) : OverviewRepository,
	ProxyRepository {
	protected val controller by lazy(createController)

	suspend fun getConnectionsSnapshot(): ConnectionsResponse = ffiCall { controller.getConnections() }

	override suspend fun getOverview(): Overview =
		ffiCall {
			val response = controller.getOverview()
			Overview(
				memory = response.memory.let { MemoryUsage(it.inuse, it.oslimit) },
				connectionCount = response.connectionCount.coerceAtMost(Int.MAX_VALUE.toULong()).toInt(),
				downloadTotal = response.downloadTotal,
				uploadTotal = response.uploadTotal,
			)
		}

	override suspend fun getProxies(): List<ProxyInfo> =
		ffiCall {
			controller.getProxies().map {
				ProxyInfo(it.name, it.proxyType, it.all, it.now, it.history.lastOrNull()?.delay)
			}
		}

	override suspend fun getProxyDelay(name: String): Int = ffiCall { controller.getProxyDelay(name, null, null).delay }

	override suspend fun selectProxy(
		groupName: String,
		proxyName: String,
	) = ffiCall { controller.selectProxy(groupName, proxyName) }

	protected suspend fun <T> ffiCall(block: suspend () -> T): T =
		try {
			block()
		} catch (e: ControllerException.Request) {
			throw IllegalStateException(e.reason, e)
		}
}
