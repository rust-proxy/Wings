package rs.wings.desktop

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import rs.wings.shared.service.SessionFailure
import rs.wings.shared.service.VpnSessionState
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopCoreTest {
	@get:Rule
	val temp = TemporaryFolder()

	private val core = DesktopCore.bundled()
	private val loopback = InetAddress.getByName("127.0.0.1")

	@Test
	fun packagedCoreHasOneWingsLibrary() {
		val libraries =
			DesktopCore
				.bundledFile()
				.parentFile
				.walkTopDown()
				.filter { it.isFile && it.name.removePrefix("lib").startsWith("wings") && it.extension in setOf("dll", "so", "dylib") }
				.map { it.name }
				.toList()
		assertEquals(listOf(System.mapLibraryName("wings_controller")), libraries)
	}

	@Test
	fun failedLaunchCanRestartAndStopCleanly() =
		runBlocking {
			withTimeout(20_000) {
				val session = DesktopSession(this)
				val observer = launch(start = CoroutineStart.UNDISPATCHED) { session.observe { TunStatus(installed = false) } }
				try {
					val file = temp.newFile("session.yaml")
					file.writeText("mixed-port: [")
					session.start(file.absolutePath, false, "test")
					val failed = session.state.first { it is VpnSessionState.Failed }
					assertEquals(VpnSessionState.Failed(SessionFailure.Startup), failed)
					assertTrue(!failed.running && !failed.coreReady)
					val port = ServerSocket(0, 1, loopback).use { it.localPort }
					file.writeText("mixed-port: $port\nbind-address: 127.0.0.1\nrules: [\"MATCH,DIRECT\"]")
					session.start(file.absolutePath, false, "test")
					session.state.first { it.coreReady }
					checkNotNull(session.controller).checkReady()
					session.stop()
					session.state.first { it == VpnSessionState.Stopped }
					assertEquals(null, session.error)
				} finally {
					observer.cancelAndJoin()
					session.closeWindow()
				}
			}
		}

	@Test
	fun tunStatusDistinguishesWorkerFailureFromCleanStop() {
		val idle = TunStatus(installed = true)
		assertEquals(VpnSessionState.Stopped, idle.sessionState())
		assertEquals(VpnSessionState.Ready(), idle.copy(id = "active").sessionState())
		assertEquals(VpnSessionState.Failed(SessionFailure.UnexpectedExit), idle.copy(error = "worker exited").sessionState())
	}

	@Test
	fun profileCanRouteSwitchAndRestart() =
		runBlocking {
			withTimeout(20_000) {
				val port = ServerSocket(0, 1, loopback).use { it.localPort }
				val profile =
					temp.newFile("local profile.yaml").apply {
						writeText(
							"""
							mixed-port: $port
							bind-address: 127.0.0.1
							proxy-groups:
							  - name: "Test / 选择"
							    type: select
							    proxies: [DIRECT, REJECT]
							rules: ["MATCH,Test / 选择"]
							""".trimIndent(),
						)
					}
				repeat(2) {
					val ready = CompletableDeferred<DesktopControllerApi>()
					val job = launch { core.run(profile) { ready.complete(it) } }
					try {
						val api = ready.await()
						assertContains(api.endpoints, "HTTP / SOCKS  127.0.0.1:$port")
						val group = "Test / 选择"
						api.selectProxy(group, "DIRECT")
						ServerSocket(0, 1, loopback).use { origin ->
							origin.soTimeout = 5000
							val echo =
								launch(Dispatchers.IO) {
									origin.accept().use { socket ->
										socket.soTimeout = 5000
										val input = socket.getInputStream().bufferedReader()
										assertContains(input.readLine(), "/wings ")
										while (!input.readLine().isNullOrEmpty()) { }
										assertTrue(api.getOverview().connectionCount > 0)
										val entry = api.getConnections().first { it.metadata.destinationPort.toInt() == origin.localPort }
										assertTrue(entry.matchesFilter("127.0.0.1"))
										assertTrue(entry.matchesFilter("direct"))
										assertTrue(!entry.matchesFilter("unrelated"))
										socket.getOutputStream().write(
											"HTTP/1.1 200 OK\r\nContent-Length: 8\r\nConnection: close\r\n\r\nwings-ok".toByteArray(),
										)
									}
								}
							val response =
								withContext(Dispatchers.IO) {
									Socket(loopback, port).use { proxy ->
										proxy.soTimeout = 5000
										val host = "127.0.0.1:${origin.localPort}"
										proxy.getOutputStream().write(
											"GET http://$host/wings HTTP/1.1\r\nHost: $host\r\nConnection: close\r\n\r\n".toByteArray(),
										)
										proxy.getInputStream().bufferedReader().readText()
									}
								}
							echo.join()
							assertContains(response, "wings-ok")
							withTimeout(5000) {
								while (true) {
									val overview = api.getOverview()
									if (overview.downloadTotal > 0 && overview.uploadTotal > 0) {
										assertTrue(checkNotNull(overview.memory).inuse >= 0)
										break
									}
									delay(100)
								}
							}
						}
						api.selectProxy(group, "REJECT")
						assertEquals("REJECT", api.getProxies().single { it.name == group }.now)
					} finally {
						job.cancelAndJoin()
					}
				}
			}
		}

	@Test
	fun invalidProfileAndOccupiedPortReportStartupFailures() =
		runBlocking {
			val file = temp.newFile("invalid.yaml")
			file.writeText("mixed-port: [")
			assertFailsWith<IOException> { core.run(file) { error("invalid profile accepted") } }
			ServerSocket(0, 1, loopback).use { occupied ->
				file.writeText("mixed-port: ${occupied.localPort}\nbind-address: 127.0.0.1")
				val failure = assertFailsWith<IOException> { core.run(file) { error("busy port accepted") } }
				assertContains(failure.message.orEmpty(), occupied.localPort.toString())
			}
		}
}
