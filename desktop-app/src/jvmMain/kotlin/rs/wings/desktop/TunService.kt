package rs.wings.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import uniffi.wings_controller.DesktopException
import uniffi.wings_controller.desktopTunManage
import uniffi.wings_controller.desktopTunStart
import java.io.File
import java.io.IOException

internal class TunService(
	private val core: File,
) : DesktopTunGateway {
	init {
		DesktopNativeLibrary.ensureLoaded()
	}

	private suspend fun request(
		op: String,
		args: Map<String, String> = emptyMap(),
	): JsonElement =
		withContext(Dispatchers.IO) {
			val request =
				buildJsonObject {
					put("op", op)
					args.forEach { (key, value) -> put(key, value) }
				}
			val reply = json.parseToJsonElement(DesktopController.requestTun(request.toString())).jsonObject
			reply["error"]?.let { throw IOException(it.jsonPrimitive.content) }
			reply.getValue("ok")
		}

	override suspend fun status(): TunStatus = json.decodeFromJsonElement(request("status"))

	override suspend fun stop(id: String) {
		request("stop", mapOf("id" to id))
	}

	override suspend fun start(
		profilePath: String,
		name: String,
	): TunStatus {
		val reply =
			try {
				desktopTunStart(profilePath, name)
			} catch (e: DesktopException) {
				throw e.toIoException()
			}
		return json.decodeFromString(reply)
	}

	override suspend fun manage(install: Boolean) {
		try {
			desktopTunManage(core.absolutePath, install)
		} catch (e: DesktopException) {
			throw e.toIoException()
		}
	}

	override fun connect(status: TunStatus): DesktopControllerApi = DesktopController(status)
}
