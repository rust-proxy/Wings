package rs.wings.desktop

import rs.wings.shared.data.ConnectionsSnapshot
import rs.wings.shared.data.ControllerRepository
import uniffi.wings_controller.ClashController
import uniffi.wings_controller.Connection
import uniffi.wings_controller.ControllerException
import uniffi.wings_controller.DesktopException
import uniffi.wings_controller.tunRequest
import java.io.File
import java.io.IOException

internal object DesktopNativeLibrary {
	init {
		val library = File(DesktopCore.bundledFile().parentFile, System.mapLibraryName("wings_controller"))
		System.setProperty("uniffi.component.wings_controller.libraryOverride", library.absolutePath)
	}

	fun ensureLoaded() = Unit
}

internal fun Connection.toDesktopConnection(): DesktopConnection =
	DesktopConnection(
		id = id,
		metadata =
			DesktopConnectionMetadata(
				network = metadata.network,
				metadataType = metadata.metadataType,
				sourceIp = metadata.sourceIp,
				destinationIp = metadata.destinationIp,
				destinationPort = metadata.destinationPort,
				host = metadata.host,
			),
		upload = upload,
		download = download,
		start = start,
		chains = chains,
		rule = rule,
	)

internal fun DesktopException.toIoException(): IOException =
	when (this) {
		is DesktopException.MissingProfile -> IOException("${label("missingProfile")}: $path", this)
		is DesktopException.StartupExit -> IOException(detail ?: label("startupExit"), this)
		is DesktopException.StartupTimeout -> IOException(label("startupTimeout"), this)
		is DesktopException.CoreExit -> IOException(detail ?: "${label("coreExit")} ${code ?: -1}", this)
		is DesktopException.Validation -> IOException(detail, this)
		is DesktopException.InvalidProfile -> IOException(label("invalidProfile"), this)
		is DesktopException.ProfileSizeLimit -> IOException(label("profileSize"), this)
		is DesktopException.MsiRequired -> IOException(label("msiRequired"), this)
		is DesktopException.ServiceTimeout -> IOException(label("serviceTimeout"), this)
		is DesktopException.ServiceFailure -> IOException(detail ?: label("serviceFailure"), this)
		is DesktopException.Io -> IOException(reason, this)
	}

internal fun DesktopException.toProfileException(): Exception =
	when (this) {
		is DesktopException.MissingProfile -> ProfileValidationException(label("missingProfile"))
		is DesktopException.Validation -> ProfileValidationException(detail)
		is DesktopException.InvalidProfile -> IllegalStateException(label("invalidProfile"), this)
		else -> toIoException()
	}

internal class DesktopController private constructor(
	createController: () -> ClashController,
	override val endpoints: List<String>,
	override val supportsOverview: Boolean,
	override val supportsConnections: Boolean,
) : ControllerRepository(createController),
	DesktopControllerApi {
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

	init {
		DesktopNativeLibrary.ensureLoaded()
	}

	override suspend fun getDesktopConnectionsSnapshot(): ConnectionsSnapshot<DesktopConnection> {
		val response = getConnectionsSnapshot()
		return ConnectionsSnapshot(
			connections = response.connections.map(Connection::toDesktopConnection),
			downloadTotal = response.downloadTotal,
			uploadTotal = response.uploadTotal,
		)
	}

	override suspend fun checkReady() {
		try {
			controller.checkReady()
		} catch (e: ControllerException.Request) {
			throw IOException(e.reason, e)
		}
	}

	override fun close() = controller.close()

	companion object {
		suspend fun requestTun(request: String): String {
			DesktopNativeLibrary.ensureLoaded()
			return try {
				tunRequest(request)
			} catch (e: ControllerException.Request) {
				throw IOException(e.reason, e)
			}
		}
	}
}
