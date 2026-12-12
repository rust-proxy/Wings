package rs.wings.desktop

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import rs.wings.android.data.ControllerRepository
import uniffi.wings_controller.ClashController
import uniffi.wings_controller.ControllerException
import uniffi.wings_controller.TunControlChannel
import java.io.File
import java.io.IOException

internal val json = Json { ignoreUnknownKeys = true }

@Serializable
internal class SessionInfo(
	val port: UShort,
	val secret: String,
	val endpoints: List<String>,
)

internal class DesktopController private constructor(
	createController: () -> ClashController,
	val endpoints: List<String>,
	val supportsOverview: Boolean,
	val supportsConnections: Boolean,
) : ControllerRepository(createController),
	AutoCloseable {
	constructor(session: SessionInfo) : this({ ClashController.loopback(session.port, session.secret) }, session.endpoints, true, true)

	constructor(
		status: TunStatus,
		request: suspend (String, Map<String, String>) -> JsonElement,
	) : this(
		{ ClashController.tun(tunChannel(checkNotNull(status.id), request)) },
		listOf("TUN  ·  PID ${status.pid}"),
		status.supportsOverview,
		status.supportsConnections,
	)

	suspend fun getConnectionsSnapshot() = ffiCall { controller.getConnections() }

	suspend fun getConnections() = getConnectionsSnapshot().connections

	suspend fun checkReady() {
		try {
			controller.checkReady()
		} catch (e: ControllerException.Request) {
			throw IOException(e.reason, e)
		}
	}

	override fun close() = controller.close()

	companion object {
		init {
			val library = File(DesktopCore.bundledFile().parentFile, System.mapLibraryName("wings_controller"))
			System.setProperty("uniffi.component.wings_controller.libraryOverride", library.absolutePath)
		}
	}
}

private fun tunChannel(
	id: String,
	send: suspend (String, Map<String, String>) -> JsonElement,
): TunControlChannel =
	object : TunControlChannel {
		override suspend fun request(
			operation: String,
			arguments: Map<String, String>,
		): String =
			try {
				if (operation == "status") {
					val reply = send(operation, emptyMap())
					check(json.decodeFromJsonElement<TunStatus>(reply).id == id) { "Stale TUN session" }
					reply.toString()
				} else {
					send(operation, arguments + ("id" to id)).toString()
				}
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				throw ControllerException.Request(e.localizedMessage ?: label("serviceFailure"))
			}
	}
