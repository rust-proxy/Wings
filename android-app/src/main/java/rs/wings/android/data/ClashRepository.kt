package rs.wings.android.data

import rs.wings.android.Global
import rs.wings.android.service.AndroidVpnController
import rs.wings.android.service.VpnController
import rs.wings.shared.data.ControllerRepository
import uniffi.wings_controller.ClashController
import uniffi.wings_controller.ConnectionsResponse

interface ConnectionsRepository {
	suspend fun getConnections(): ConnectionsResponse
}

/** Application-scoped controller access. Page state and polling belong to the caller. */
object AppData {
	val vpn: VpnController by lazy { AndroidVpnController(Global.application) }
	val core by lazy { FfiClashRepository("${Global.application.cacheDir}/clash.sock") }
}

class FfiClashRepository(
	socketPath: String,
) : ControllerRepository({ ClashController(socketPath) }),
	ConnectionsRepository {
	override suspend fun getConnections(): ConnectionsResponse = ffiCall { controller.getConnections() }
}
