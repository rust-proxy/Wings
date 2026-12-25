package rs.wings.desktop

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import rs.wings.shared.data.ConnectionsSnapshot
import rs.wings.shared.data.MemoryUsage
import rs.wings.shared.data.Overview
import rs.wings.shared.data.ProxyInfo

internal fun resolveNativeCorePath(): String {
	envVar("WINGS_DESKTOP_CORE")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
	val exe = currentExecutablePath()
	val coreName = nativeCoreExecutableName()
	if (exe != null) {
		val dir = parentDirectory(exe)
		if (dir != null) {
			val sibling = joinPath(dir, coreName)
			if (isFilePresent(sibling)) return sibling
		}
	}
	error(label("missingCore"))
}

@Serializable
private data class WireOverviewMemory(
	val inuse: Long,
	val oslimit: Long,
)

@Serializable
private data class WireOverview(
	val memory: WireOverviewMemory,
	val connectionCount: Long,
	val downloadTotal: Long,
	val uploadTotal: Long,
)

@Serializable
private data class WireDelayHistory(
	val time: String,
	val delay: Int,
)

@Serializable
private data class WireProxy(
	val name: String,
	@SerialName("type") val proxyType: String,
	val all: List<String> = emptyList(),
	val now: String? = null,
	val history: List<WireDelayHistory> = emptyList(),
)

@Serializable
private data class WireMetadata(
	val network: String,
	@SerialName("type") val metadataType: String,
	@SerialName("sourceIP") val sourceIp: String,
	@SerialName("destinationIP") val destinationIp: String,
	@SerialName("destinationPort") val destinationPort: UShort,
	val host: String,
)

@Serializable
private data class WireConnection(
	val id: String,
	val metadata: WireMetadata,
	val upload: Long,
	val download: Long,
	val start: String,
	val chains: List<String>,
	val rule: String,
)

@Serializable
private data class WireConnectionsResponse(
	val downloadTotal: Long,
	val uploadTotal: Long,
	val connections: List<WireConnection>,
)

@Serializable
private data class WireCoreStart(
	val coreId: Long,
	val port: UShort,
	val secret: String,
	val endpoints: List<String>,
)

@Serializable
private data class WireInspectFile(
	val absolutePath: String,
	val name: String,
	val size: Long,
)

@Serializable
private data class WireStagedSubscription(
	val folderPath: String,
	val filePath: String,
)

internal class NativeDesktopController(
	private val ctl: CtlClient,
	private val controllerId: Long,
	override val endpoints: List<String>,
	override val supportsOverview: Boolean,
	override val supportsConnections: Boolean,
) : DesktopControllerApi {
	private var closed = false

	private suspend fun <T> ctlCall(block: suspend () -> T): T =
		try {
			block()
		} catch (e: CtlException) {
			throw e.toUserException()
		}

	override suspend fun getOverview(): Overview =
		ctlCall {
			val raw =
				ctl.call(
					"controllerOverview",
					buildJsonObject { put("controllerId", controllerId) },
				)
			val res = json.decodeFromJsonElement<WireOverview>(raw)
			Overview(
				memory = MemoryUsage(res.memory.inuse, res.memory.oslimit),
				connectionCount = res.connectionCount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
				downloadTotal = res.downloadTotal,
				uploadTotal = res.uploadTotal,
			)
		}

	override suspend fun getProxies(): List<ProxyInfo> =
		ctlCall {
			val raw =
				ctl.call(
					"controllerProxies",
					buildJsonObject { put("controllerId", controllerId) },
				)
			json.decodeFromJsonElement<List<WireProxy>>(raw).map { proxy ->
				ProxyInfo(
					name = proxy.name,
					proxyType = proxy.proxyType,
					all = proxy.all,
					now = proxy.now,
					lastDelay = proxy.history.lastOrNull()?.delay,
				)
			}
		}

	override suspend fun getProxyDelay(name: String): Int =
		ctlCall {
			val raw =
				ctl.call(
					"controllerProxyDelay",
					buildJsonObject {
						put("controllerId", controllerId)
						put("name", name)
					},
				)
			raw.jsonObject
				.getValue("delay")
				.jsonPrimitive
				.content
				.toInt()
		}

	override suspend fun selectProxy(
		groupName: String,
		proxyName: String,
	) {
		ctlCall {
			ctl.call(
				"controllerSelectProxy",
				buildJsonObject {
					put("controllerId", controllerId)
					put("groupName", groupName)
					put("proxyName", proxyName)
				},
			)
		}
	}

	override suspend fun getDesktopConnectionsSnapshot(): ConnectionsSnapshot<DesktopConnection> =
		ctlCall {
			val raw =
				ctl.call(
					"controllerConnections",
					buildJsonObject { put("controllerId", controllerId) },
				)
			val res = json.decodeFromJsonElement<WireConnectionsResponse>(raw)
			ConnectionsSnapshot(
				connections =
					res.connections.map { conn ->
						DesktopConnection(
							id = conn.id,
							metadata =
								DesktopConnectionMetadata(
									network = conn.metadata.network,
									metadataType = conn.metadata.metadataType,
									sourceIp = conn.metadata.sourceIp,
									destinationIp = conn.metadata.destinationIp,
									destinationPort = conn.metadata.destinationPort,
									host = conn.metadata.host,
								),
							upload = conn.upload,
							download = conn.download,
							start = conn.start,
							chains = conn.chains,
							rule = conn.rule,
						)
					},
				downloadTotal = res.downloadTotal,
				uploadTotal = res.uploadTotal,
			)
		}

	override suspend fun checkReady() {
		ctlCall {
			ctl.call(
				"controllerCheckReady",
				buildJsonObject { put("controllerId", controllerId) },
			)
		}
	}

	override fun close() {
		if (closed) return
		closed = true
		try {
			ctl.callBlocking(
				"controllerClose",
				buildJsonObject { put("controllerId", controllerId) },
			)
		} catch (_: Exception) {
		}
	}
}

internal class NativeDesktopCoreRunner(
	private val ctl: CtlClient,
) : DesktopCoreRunner {
	override suspend fun run(
		profilePath: String,
		onReady: (DesktopControllerApi) -> Unit,
	) {
		val started =
			try {
				val raw = ctl.call("coreStart", buildJsonObject { put("profilePath", profilePath) })
				json.decodeFromJsonElement<WireCoreStart>(raw)
			} catch (e: CtlException) {
				throw e.toUserException()
			}
		var controller: NativeDesktopController? = null
		try {
			val controllerId =
				ctl
					.call(
						"controllerOpenLoopback",
						buildJsonObject {
							put("port", started.port.toInt())
							put("secret", started.secret)
						},
					).jsonObject
					.getValue("controllerId")
					.jsonPrimitive
					.long
			controller =
				NativeDesktopController(
					ctl = ctl,
					controllerId = controllerId,
					endpoints = started.endpoints,
					supportsOverview = true,
					supportsConnections = true,
				)
			onReady(controller)
			try {
				ctl.call("coreWaitExit", buildJsonObject { put("coreId", started.coreId) })
			} catch (e: CtlException) {
				throw e.toUserException()
			}
		} finally {
			withContext(NonCancellable) {
				try {
					controller?.close()
				} catch (_: Exception) {
				}
				try {
					ctl.call("coreStop", buildJsonObject { put("coreId", started.coreId) })
				} catch (_: Exception) {
				}
			}
		}
	}
}

internal class NativeTunGateway(
	private val ctl: CtlClient,
) : DesktopTunGateway {
	private suspend fun request(
		op: String,
		args: Map<String, String> = emptyMap(),
	): kotlinx.serialization.json.JsonElement {
		val payload =
			buildJsonObject {
				put("op", op)
				args.forEach { (key, value) -> put(key, value) }
			}.toString()
		val responseText =
			try {
				ctl
					.call("tunRequest", buildJsonObject { put("request", payload) })
					.jsonObject
					.getValue("response")
					.jsonPrimitive
					.content
			} catch (e: CtlException) {
				throw e.toUserException()
			}
		val reply = json.parseToJsonElement(responseText).jsonObject
		reply["error"]?.let { throw IllegalStateException(it.jsonPrimitive.content) }
		return reply.getValue("ok")
	}

	override suspend fun status(): TunStatus = json.decodeFromJsonElement(request("status"))

	override suspend fun start(
		profilePath: String,
		name: String,
	): TunStatus {
		val responseText =
			try {
				ctl
					.call(
						"tunStart",
						buildJsonObject {
							put("filePath", profilePath)
							put("name", name)
						},
					).jsonObject
					.getValue("response")
					.jsonPrimitive
					.content
			} catch (e: CtlException) {
				throw e.toUserException()
			}
		return json.decodeFromString(responseText)
	}

	override suspend fun stop(id: String) {
		request("stop", mapOf("id" to id))
	}

	override suspend fun manage(install: Boolean) {
		try {
			ctl.call("tunManage", buildJsonObject { put("install", install) })
		} catch (e: CtlException) {
			throw e.toUserException()
		}
	}

	override fun connect(status: TunStatus): DesktopControllerApi {
		val sessionId = checkNotNull(status.id)
		val controllerId =
			runBlocking {
				try {
					ctl
						.call("controllerOpenTun", buildJsonObject { put("id", sessionId) })
						.jsonObject
						.getValue("controllerId")
						.jsonPrimitive
						.long
				} catch (e: CtlException) {
					throw e.toUserException()
				}
			}
		return NativeDesktopController(
			ctl = ctl,
			controllerId = controllerId,
			endpoints = listOf("TUN  ·  PID ${status.pid}"),
			supportsOverview = status.supportsOverview,
			supportsConnections = status.supportsConnections,
		)
	}
}

internal class NativeProfileBackend(
	private val ctl: CtlClient,
) : DesktopProfileBackend {
	private inline fun <T> profileCall(block: () -> T): T =
		try {
			block()
		} catch (e: CtlException) {
			throw e.toProfileException()
		}

	override fun readIndex(directory: String): String? =
		profileCall {
			val raw = ctl.callBlocking("readProfileIndex", buildJsonObject { put("directory", directory) })
			raw.jsonObject["content"]?.let { el ->
				if (el is kotlinx.serialization.json.JsonNull) null else el.jsonPrimitive.content
			}
		}

	override fun writeIndex(
		directory: String,
		content: String,
	) {
		profileCall {
			ctl.callBlocking(
				"writeProfileIndex",
				buildJsonObject {
					put("directory", directory)
					put("content", content)
				},
			)
		}
	}

	override fun inspectFile(path: String): LocalFileMetadata =
		profileCall {
			val raw = ctl.callBlocking("inspectFile", buildJsonObject { put("path", path) })
			val info = json.decodeFromJsonElement<WireInspectFile>(raw)
			LocalFileMetadata(info.absolutePath, info.name, info.size)
		}

	override fun fileSize(path: String): Long =
		runCatching {
			ctl
				.callBlocking("fileSize", buildJsonObject { put("path", path) })
				.jsonObject
				.getValue("size")
				.jsonPrimitive
				.long
		}.getOrDefault(0L)

	override fun fileName(path: String): String = fileNameOf(path)

	override fun prepareSubscriptionFile(
		directory: String,
		profileId: String,
	): StagedSubscriptionFile =
		profileCall {
			val raw =
				ctl.callBlocking(
					"prepareSubscriptionFile",
					buildJsonObject {
						put("directory", directory)
						put("profileId", profileId)
					},
				)
			val staged = json.decodeFromJsonElement<WireStagedSubscription>(raw)
			StagedSubscriptionFile(staged.folderPath, staged.filePath)
		}

	override fun deleteDownload(
		directory: String,
		profileId: String,
		filePath: String,
	) {
		profileCall {
			ctl.callBlocking(
				"deleteDownload",
				buildJsonObject {
					put("directory", directory)
					put("profileId", profileId)
					put("filePath", filePath)
				},
			)
		}
	}

	override fun cleanupStagedDownload(
		filePath: String,
		removeFolder: Boolean,
	) {
		try {
			ctl.callBlocking(
				"cleanupStagedDownload",
				buildJsonObject {
					put("filePath", filePath)
					put("removeFolder", removeFolder)
				},
			)
		} catch (_: Exception) {
		}
	}

	override suspend fun startCheckProfile(
		filePath: String,
		tun: Boolean,
		remote: Boolean,
	): ProfileOperationHandle =
		try {
			val taskId =
				ctl
					.call(
						"startCheckProfile",
						buildJsonObject {
							put("filePath", filePath)
							put("tun", tun)
							put("remote", remote)
						},
					).jsonObject
					.getValue("taskId")
					.jsonPrimitive
					.long
			NativeProfileOperationHandle(ctl, taskId)
		} catch (e: CtlException) {
			throw e.toProfileException()
		}

	override suspend fun startDownloadSubscription(
		filePath: String,
		url: String,
		userAgent: String,
		proxyUrl: String?,
		tun: Boolean,
	): ProfileOperationHandle =
		try {
			val taskId =
				ctl
					.call(
						"startDownloadSubscription",
						buildJsonObject {
							put("filePath", filePath)
							put("url", url)
							put("userAgent", userAgent)
							if (proxyUrl != null) put("proxyUrl", proxyUrl)
							put("tun", tun)
						},
					).jsonObject
					.getValue("taskId")
					.jsonPrimitive
					.long
			NativeProfileOperationHandle(ctl, taskId)
		} catch (e: CtlException) {
			throw e.toProfileException()
		}
}

private class NativeProfileOperationHandle(
	private val ctl: CtlClient,
	private val taskId: Long,
) : ProfileOperationHandle {
	private var closed = false

	override suspend fun awaitSize(): Long =
		try {
			ctl
				.call("awaitProfileTask", buildJsonObject { put("taskId", taskId) })
				.jsonObject
				.getValue("size")
				.jsonPrimitive
				.long
		} catch (e: CtlException) {
			throw e.toProfileException()
		}

	override suspend fun cancelAndWait() {
		try {
			ctl.call("cancelProfileTask", buildJsonObject { put("taskId", taskId) })
		} catch (_: Exception) {
		}
	}

	override fun close() {
		if (closed) return
		closed = true
		try {
			ctl.callBlocking("closeProfileTask", buildJsonObject { put("taskId", taskId) })
		} catch (_: Exception) {
		}
	}
}
