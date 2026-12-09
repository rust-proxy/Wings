package rs.wings.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import rs.wings.android.data.MemoryUsage
import rs.wings.android.data.Overview
import rs.wings.android.data.OverviewRepository
import rs.wings.android.data.ProxyInfo
import rs.wings.android.data.ProxyRepository
import java.io.IOException
import java.net.ProxySelector
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

internal val json = Json { ignoreUnknownKeys = true }

@Serializable
private object Connection

@Serializable
private class OverviewSnapshot(
	val downloadTotal: Long,
	val uploadTotal: Long,
	val memory: Long,
	val connectionCount: Int? = null,
	val connections: List<Connection>? = null,
)

@Serializable
internal class SessionInfo(
	val port: Int,
	val secret: String,
	val endpoints: List<String>,
)

@Serializable
private class ProxyRecord(
	val name: String,
	@SerialName("type") val type: String,
	val all: List<String> = emptyList(),
	val now: String? = null,
	val history: List<DelayRecord> = emptyList(),
)

@Serializable
private class DelayRecord(
	val delay: Int,
)

@Serializable
private class ProxyList(
	val proxies: Map<String, ProxyRecord>,
)

@Serializable
private class ConfigMode(
	val mode: String,
)

internal class DesktopController private constructor(
	private val session: SessionInfo?,
	private val service: TunService?,
	private val id: String?,
	val endpoints: List<String>,
	val supportsOverview: Boolean,
) : ProxyRepository,
	OverviewRepository,
	AutoCloseable {
	constructor(session: SessionInfo) : this(session, null, null, session.endpoints, true)
	constructor(
		service: TunService,
		status: TunStatus,
	) : this(null, service, checkNotNull(status.id), listOf("TUN  ·  PID ${status.pid}"), status.supportsOverview)

	private val client =
		session?.let {
			HttpClient
				.newBuilder()
				.proxy(ProxySelector.of(null))
				.version(HttpClient.Version.HTTP_1_1)
				.connectTimeout(Duration.ofSeconds(2))
				.build()
		}

	private suspend fun request(
		path: String,
		op: String,
		args: Map<String, String> = emptyMap(),
		body: String? = null,
	): String {
		if (service != null) return service.request(op, args + ("id" to checkNotNull(id))).toString()
		val session = checkNotNull(session)
		val builder =
			HttpRequest
				.newBuilder(URI.create("http://127.0.0.1:${session.port}$path"))
				.timeout(Duration.ofSeconds(10))
				.header("Authorization", "Bearer ${session.secret}")
		if (body != null) {
			builder.header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body))
		}
		val response = checkNotNull(client).sendAsync(builder.build(), HttpResponse.BodyHandlers.ofString()).await()
		if (response.statusCode() !in 200..299) throw IOException("${label("controllerStatus")} ${response.statusCode()}")
		return response.body()
	}

	suspend fun checkReady() {
		request("/version", "status")
	}

	override suspend fun getOverview(): Overview =
		withContext(Dispatchers.Default) {
			val snapshot = json.decodeFromString<OverviewSnapshot>(request("/connections", "overview"))
			Overview(
				memory = MemoryUsage(snapshot.memory, 0),
				connectionCount = snapshot.connectionCount ?: checkNotNull(snapshot.connections).size,
				downloadTotal = snapshot.downloadTotal,
				uploadTotal = snapshot.uploadTotal,
			)
		}

	override suspend fun getProxies(): List<ProxyInfo> {
		val mode = json.decodeFromString<ConfigMode>(request("/configs", "mode")).mode
		val proxies = json.decodeFromString<ProxyList>(request("/proxies", "proxies")).proxies
		val global = proxies["GLOBAL"]
		val names =
			when {
				mode.equals("direct", ignoreCase = true) -> listOf("DIRECT")
				else ->
					buildSet {
						if (mode.equals("global", ignoreCase = true)) add("GLOBAL")
						addAll(global?.all.orEmpty())
						addAll(proxies.keys - "GLOBAL")
					}
			}
		return names.mapNotNull { proxies[it] }.map {
			ProxyInfo(it.name, it.type, it.all, it.now, it.history.lastOrNull()?.delay)
		}
	}

	override suspend fun getProxyDelay(name: String): Int =
		json
			.decodeFromString<DelayRecord>(
				request("${proxyPath(name)}/delay?url=http%3A%2F%2Fwww.gstatic.com%2Fgenerate_204&timeout=5000", "delay", mapOf("name" to name)),
			).delay

	override suspend fun selectProxy(
		groupName: String,
		proxyName: String,
	) {
		request(proxyPath(groupName), "select", mapOf("group" to groupName, "name" to proxyName), json.encodeToString(mapOf("name" to proxyName)))
	}

	private fun proxyPath(name: String): String {
		require(name != "." && name != "..") { label("invalidName") }
		return "/proxies/" + URLEncoder.encode(name, Charsets.UTF_8).replace("+", "%20")
	}

	override fun close() {
		client?.shutdownNow()
	}
}
