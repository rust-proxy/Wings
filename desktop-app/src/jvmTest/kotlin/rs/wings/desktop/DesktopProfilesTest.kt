package rs.wings.desktop

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopProfilesTest {
	@get:Rule
	val temp = TemporaryFolder()

	@Test
	fun migratesLocalFilesAndValidatesBeforeSwitching() =
		runBlocking {
			val legacy = temp.newFile("original.yaml").apply { writeText("rules: [\"MATCH,DIRECT\"]") }
			val dir = temp.newFolder()
			val store = ProfileStore(dir, legacy.absolutePath)
			val migrated = store.load().single()
			assertEquals(legacy.absolutePath, migrated.filePath)
			assertEquals(migrated, store.select(migrated.id, false).single())
			val file = temp.newFile("second.yaml").apply { writeText("mixed-port: 7890") }
			val saved = store.addLocal(file.absolutePath, false)
			assertEquals(saved, store.addLocal(file.absolutePath, false))
			assertTrue(saved.first().isActive)
			file.writeText("mixed-port: [")
			assertFails { store.addLocal(file.absolutePath, false) }
			assertEquals(saved, store.load())
			store.select(saved.last().id, true)
			assertTrue(ProfileStore(dir).load().last().isActive)
			store.remove(saved.last().id)
			assertEquals(saved.first().copy(isActive = false), ProfileStore(dir).load().single())
			assertTrue(legacy.isFile)
			store.remove(saved.first().id)
			assertTrue(store.load().isEmpty())
		}

	@Test
	fun validationReportsKernelDiagnosticsAndHidesSubscriptionUrls() =
		runBlocking {
			val store = ProfileStore(temp.newFolder())
			val file = temp.newFile("test.yaml").apply { writeText("rules: [\"MATCH,DIRECT\"]") }
			val original = store.addLocal(file.absolutePath, false).single()
			val renamed = store.rename(original.id, "  New name  ").single()
			assertEquals(original.copy(name = "New name"), renamed)
			assertFails { store.rename(original.id, "  ") }
			val profiles = DesktopProfiles(this, store)

			suspend fun awaitChange() {
				withTimeout(20_000) { while (profiles.busy) delay(10) }
			}
			awaitChange()
			file.appendText("\nproxy-providers: {}")
			profiles.verify(renamed, true)
			awaitChange()
			assertContains(profiles.error.orEmpty(), "Unsupported TUN profile field: proxy-providers")
			assertEquals(renamed, profiles.selected)
			file.writeText("mixed-port: [")
			profiles.verify(renamed, false)
			awaitChange()
			assertContains(profiles.error.orEmpty(), "Invalid Clash profile:")
			file.writeText("mixed-port: 12345")
			profiles.verify(renamed, false)
			awaitChange()
			assertEquals(null, profiles.error)
			assertContains(profiles.notice.orEmpty(), label("profileValid"))
			assertEquals(file.length(), profiles.selected?.fileSize)
			profiles.clearNotice()
			assertEquals(null, profiles.notice)
			val url = "https://example.invalid/sub?private=value"
			file.writeText("\"$url\": {}\n")
			profiles.verify(renamed, true)
			awaitChange()
			assertContains(profiles.error.orEmpty(), "Unsupported TUN profile field:")
			assertFalse(profiles.error.orEmpty().contains("private"))
			assertEquals("Invalid Clash profile: …", extractValidationDetail("Error: Invalid Clash profile: $url\n$url"))
			profiles.change("subscriptionFailed") { subscribe("Invalid", "$url bad", false) }
			awaitChange()
			assertEquals(label("subscriptionFailed"), profiles.error)
			assertEquals(renamed.id, profiles.selected?.id)
		}

	@Test
	fun subscriptionProxyAndUserAgentSurviveEditingAndRefresh() =
		runBlocking {
			val proxy = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
			val agent = AtomicReference<String>()
			val target = AtomicReference<String>()
			proxy.createContext("/") { request ->
				agent.set(request.requestHeaders.getFirst("User-Agent"))
				target.set(request.requestURI.toString())
				val data = "rules: [\"MATCH,DIRECT\"]".toByteArray()
				request.sendResponseHeaders(200, data.size.toLong())
				request.responseBody.use { it.write(data) }
			}
			proxy.start()
			try {
				val dir = temp.newFolder()
				val store = ProfileStore(dir)
				val address = "http://127.0.0.1:${proxy.address.port}"
				val url = "http://example.invalid/profile"
				val profile = store.subscribe("First", url, false, " Custom/1 ", address).single()
				assertEquals(url, target.get())
				assertEquals("Custom/1", agent.get())
				val edited = store.updateSubscription(profile.id, "Second", "Custom/2", address).single()
				assertEquals(profile.copy(name = "Second", userAgent = "Custom/2"), edited)
				assertFails { store.updateSubscription(profile.id, "Bad", "bad\r\nheader", address) }
				assertFails { store.updateSubscription(profile.id, "Bad", null, "$address/path") }
				assertEquals(edited, store.load().single())
				val updated = ProfileStore(dir).refresh(profile.id, false).single()
				assertEquals("Custom/2", agent.get())
				assertEquals(address, updated.proxyUrl)
				assertEquals(url, updated.url)
				val cleared = store.updateSubscription(profile.id, "Direct", " ", "").single()
				assertEquals(null, cleared.userAgent)
				assertEquals(null, cleared.proxyUrl)
			} finally {
				proxy.stop(0)
			}
		}

	@Test
	fun supportedProxySpellingsArePreservedInProfiles() {
		for (scheme in listOf("socks", "socks5", "socks5h", "http")) {
			val address = "$scheme://127.0.0.1:9000"
			assertEquals(address, sanitizeProxyUrl(address))
		}
	}

	@Test
	fun subscriptionCanDownloadThroughLoopbackSocks5() =
		runBlocking {
			ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { proxy ->
				proxy.soTimeout = 5000
				val response =
					async(Dispatchers.IO) {
						proxy.accept().use { client ->
							client.soTimeout = 5000
							val input = client.getInputStream()
							val output = client.getOutputStream()
							assertEquals(5, input.read())
							assertTrue(0.toByte() in input.readNBytes(input.read()))
							output.write(byteArrayOf(5, 0))
							assertEquals(listOf(5, 1, 0), List(3) { input.read() })
							when (input.read()) {
								1 -> assertEquals("127.0.0.1", InetAddress.getByAddress(input.readNBytes(4)).hostAddress)
								3 -> assertEquals("127.0.0.1", input.readNBytes(input.read()).decodeToString())
								else -> error("Unexpected SOCKS address")
							}
							assertEquals(8091, input.read() * 256 + input.read())
							output.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 0, 0))
							val reader = input.bufferedReader()
							assertContains(reader.readLine(), "GET /test ")
							while (!reader.readLine().isNullOrEmpty()) { }
							val body = "rules: [\"MATCH,DIRECT\"]"
							output.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
						}
					}
				val store = ProfileStore(temp.newFolder())
				val address = "socks5://127.0.0.1:${proxy.localPort}"
				val saved = store.subscribe("Test", "http://127.0.0.1:8091/test", false, proxyUrl = address)
				response.await()
				assertEquals(address, saved.single().proxyUrl)
			}
		}

	@Test
	fun manualSubscriptionAcceptsMixedPortAndRejectsPartialResponses() =
		runBlocking {
			val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
			val partial = AtomicReference<Int?>()
			val agent = AtomicReference<String>()
			server.createContext("/") { request ->
				agent.set(request.requestHeaders.getFirst("User-Agent"))
				val status = partial.get()
				val data = (if (status == null) "mixed-port: 7890\n" else "mixed-port: 7891\n").toByteArray()
				if (status == 200) request.responseHeaders.add("Content-Range", "bytes 0-${data.lastIndex}/42")
				request.sendResponseHeaders(status ?: 200, data.size.toLong())
				request.responseBody.use { it.write(data) }
			}
			server.start()
			try {
				val dir = temp.newFolder()
				val store = ProfileStore(dir)
				val url = "http://127.0.0.1:${server.address.port}/"
				val original = store.subscribe("Test", url, false).single()
				assertEquals("Wings Desktop", agent.get())
				assertEquals(original, store.verify(original.id, false).single())
				val file = File(original.filePath)
				for (status in listOf(200, 206)) {
					partial.set(status)
					assertFails { store.refresh(original.id, false) }
					assertFails { store.subscribe("Incomplete", url, false) }
					assertEquals(original, store.load().single())
					assertEquals("mixed-port: 7890\n", file.readText())
					assertEquals(setOf("profiles.json", original.id), dir.list()?.toSet())
					assertEquals(listOf(file), file.parentFile.listFiles()?.toList())
				}
			} finally {
				server.stop(0)
			}
		}

	@Test
	fun cancelledDownloadRemovesUncommittedFiles() {
		repeat(5) { cancelInFlightDownload() }
	}

	private fun cancelInFlightDownload() =
		runBlocking {
			val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
			val started = CompletableDeferred<Unit>()
			val release = CountDownLatch(1)
			server.createContext("/") { request ->
				request.use {
					it.sendResponseHeaders(200, 0)
					it.responseBody.write("mixed-port: 7890\n".toByteArray())
					it.responseBody.flush()
					started.complete(Unit)
					release.await(10, TimeUnit.SECONDS)
				}
			}
			server.start()
			try {
				val dir = temp.newFolder()
				val store = ProfileStore(dir)
				val job =
					launch(Dispatchers.IO) {
						store.subscribe("Cancelled", "http://127.0.0.1:${server.address.port}/", false)
					}
				withTimeout(5000) {
					started.await()
					job.cancelAndJoin()
				}
				assertTrue(store.load().isEmpty())
				assertEquals(emptyList(), dir.list()!!.toList())
			} finally {
				release.countDown()
				server.stop(0)
			}
		}

	@Test
	fun refreshPreservesLastGoodSubscriptionUntilIndexSwitches() =
		runBlocking {
			val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
			val body = AtomicReference("rules: [\"MATCH,DIRECT\"]")
			server.createContext("/") { request ->
				val data = body.get().toByteArray()
				request.sendResponseHeaders(if (data.isEmpty()) 503 else 200, data.size.toLong())
				request.responseBody.use { it.write(data) }
			}
			server.start()
			try {
				val dir = temp.newFolder()
				val store = ProfileStore(dir)
				val url = "http://127.0.0.1:${server.address.port}/"
				val original = store.subscribe("Test", url, true).single()
				val file = File(original.filePath)
				val good = file.readText()
				for (invalid in listOf("", "rules: [", "error: expired", "rules: [\"MATCH,DIRECT\"]\nproviders: {}")) {
					body.set(invalid)
					assertFails { store.refresh(original.id, true) }
					assertEquals(original, ProfileStore(dir).load().single())
					assertEquals(good, file.readText())
				}
				body.set("proxy-groups: [{name: Group, type: select, proxies: [MISSING]}]\nrules: [\"MATCH,Group\"]")
				for (tun in listOf(false, true)) {
					assertFails { store.refresh(original.id, tun) }
					assertEquals(original, ProfileStore(dir).load().single())
					assertEquals(good, file.readText())
				}
				body.set(good + "\n#" + "x".repeat(2 * 1024 * 1024))
				assertFails { store.refresh(original.id, true) }
				body.set(good + "\n#" + "x".repeat(8 * 1024 * 1024))
				assertFails { store.refresh(original.id, false) }
				assertEquals(good, file.readText())
				assertEquals(original, store.load().single())
				val local = temp.newFile("active.yaml").apply { writeText("mixed-port: 7890") }
				val active = store.addLocal(local.absolutePath, false).first()
				body.set("rules: [\"MATCH,REJECT\"]")
				val refreshed = store.refresh(original.id, false)
				assertEquals(refreshed, ProfileStore(dir).load())
				assertEquals(active, refreshed.first())
				val updated = refreshed.last()
				assertFalse(updated.isActive)
				assertEquals(original.id, updated.id)
				assertEquals(body.get(), File(updated.filePath).readText())
				assertFalse(file.exists())
				// A local entry may still point at the previous download after a refresh.
				val referenced = File(updated.filePath)
				val imported = store.addLocal(referenced.absolutePath, false).first()
				val latest = store.refresh(updated.id, false).last()
				assertEquals(imported, store.load().first())
				assertTrue(referenced.isFile)
				store.remove(latest.id)
				assertFalse(File(latest.filePath).exists())
				assertTrue(referenced.isFile)
			} finally {
				server.stop(0)
			}
		}
}
