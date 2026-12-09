package rs.wings.android.data

data class MemoryUsage(
	val inuse: Long,
	val oslimit: Long,
)

data class Overview(
	val memory: MemoryUsage? = null,
	val connectionCount: Int = 0,
	val downloadTotal: Long = 0,
	val uploadTotal: Long = 0,
)

data class ProxyInfo(
	val name: String,
	val proxyType: String,
	val all: List<String> = emptyList(),
	val now: String? = null,
	val lastDelay: Int? = null,
)

interface OverviewRepository {
	suspend fun getOverview(): Overview
}

interface ProxyRepository {
	suspend fun getProxies(): List<ProxyInfo>

	suspend fun getProxyDelay(name: String): Int

	suspend fun selectProxy(
		groupName: String,
		proxyName: String,
	)
}
