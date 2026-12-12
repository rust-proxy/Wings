package rs.wings.desktop

import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TunControllerTest {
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
				DesktopController(status) { op, args -> send(op, args) }.use { controller ->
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
