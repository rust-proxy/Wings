package rs.wings.desktop

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import rs.wings.shared.data.ControllerRepository
import uniffi.wings_controller.ClashController
import uniffi.wings_controller.ControllerException
import uniffi.wings_controller.tunRequest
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
		createController: () -> ClashController = { ClashController.desktopTun(checkNotNull(status.id)) },
	) : this(
		createController,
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

		suspend fun requestTun(request: String): String =
			try {
				tunRequest(request)
			} catch (e: ControllerException.Request) {
				throw IOException(e.reason, e)
			}
	}
}
