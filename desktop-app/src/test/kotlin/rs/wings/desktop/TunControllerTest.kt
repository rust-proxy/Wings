package rs.wings.desktop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import uniffi.wings_controller.ClashController
import uniffi.wings_controller.ControllerException
import uniffi.wings_controller.TunControlChannel
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TunControllerTest {
	@Test
	fun statusDoesNotRequireTheCoreExecutable() =
		runBlocking {
			val service = TunService(File(DesktopCore.bundledFile().parentFile, "no-such-helper"))
			val status = service.status()
			assertTrue(status.installed || status.id == null)
			DesktopController(status.copy(id = "stale-session")).use { controller ->
				val failure = assertFailsWith<IOException> { controller.checkReady() }
				assertEquals("Stale TUN session", failure.message)
			}
		}

	@Test
	fun reconnectedControllerUsesTheExistingSessionAndServiceProtocol() =
		runBlocking {
			val status = TunStatus(installed = true, id = "test-session", pid = 42, supportsOverview = true, supportsConnections = true)
			val operations = mutableListOf<String>()
			val send = { op: String, args: Map<String, String> ->
				operations += op
				if (op != "status") assertEquals(status.id, args["id"])
				val body =
					when (op) {
						"status" -> """{"installed":true,"id":"test-session"}"""
						"mode" -> """{"mode":"global"}"""
						"proxies" -> """{"proxies":{"A":{"name":"A","type":"Direct"},"GLOBAL":{"name":"GLOBAL","type":"Selector","all":["A"]}}}"""
						"connections" -> """{"downloadTotal":19,"uploadTotal":2,"connections":[]}"""
						"overview" -> """{"downloadTotal":19,"uploadTotal":2,"connectionCount":3,"memory":47}"""
						"select" -> {
							assertEquals("组 /?", args["group"])
							assertEquals("A", args["name"])
							"null"
						}
						"delay" -> {
							assertEquals("A", args["name"])
							throw IOException("Stale TUN session")
						}
						else -> error(op)
					}
				json.parseToJsonElement(body)
			}
			repeat(2) {
				testTunController(status) { op, args -> send(op, args) }.use { controller ->
					controller.checkReady()
					assertEquals(listOf("GLOBAL", "A"), controller.getProxies().map { it.name })
					controller.selectProxy("组 /?", "A")
					assertEquals(3, controller.getOverview().connectionCount)
					assertEquals(0, controller.getConnections().size)
					assertEquals("Stale TUN session", assertFailsWith<IllegalStateException> { controller.getProxyDelay("A") }.message)
				}
			}
			assertEquals(List(2) { listOf("status", "mode", "proxies", "select", "overview", "connections", "delay") }.flatten(), operations)
		}
}

internal fun testTunController(
	status: TunStatus,
	request: suspend (String, Map<String, String>) -> JsonElement,
): DesktopController = DesktopController(status) { ClashController.tun(tunChannel(checkNotNull(status.id), request)) }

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
