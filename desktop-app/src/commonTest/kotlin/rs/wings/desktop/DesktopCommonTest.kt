package rs.wings.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import rs.wings.shared.data.Overview
import rs.wings.shared.service.SessionFailure
import rs.wings.shared.service.VpnSessionState
import rs.wings.shared.viewmodel.TrafficSample
import rs.wings.shared.viewmodel.withSample
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

internal class InMemoryDesktopPreferences : DesktopPreferences {
	private val entries = mutableMapOf<String, JsonElement>()

	override fun get(key: String): JsonPrimitive? = entries[key] as? JsonPrimitive

	override fun edit(block: JsonObjectBuilder.() -> Unit) {
		entries.putAll(buildJsonObject(block))
	}
}

class DesktopCommonTest {
	@Test
	fun windowPreferencesClampSizeAndSavePlacement() {
		val prefs = InMemoryDesktopPreferences()
		val window = WindowPreferences(prefs)
		window.size = DpSize(510.dp, 300.dp)
		window.save(WindowPlacement.Maximized)
		assertEquals(DpSize(530.dp, 390.dp), WindowPreferences(prefs).size)
		assertEquals(WindowPlacement.Maximized, WindowPreferences(prefs).placement)
		window.size = DpSize(1024.dp, 768.dp)
		window.save(WindowPlacement.Floating)
		assertEquals(window.size, WindowPreferences(prefs).size)
		assertEquals(WindowPlacement.Floating, WindowPreferences(prefs).placement)
	}

	@Test
	fun sanitizeProxyUrlValidatesSchemesHostsAndPorts() {
		assertNull(sanitizeProxyUrl(null))
		assertNull(sanitizeProxyUrl("   "))
		for (valid in listOf(
			"http://127.0.0.1:8080",
			"http://localhost:80/",
			"socks://127.0.0.1:1080",
			"socks5://[::1]:1080",
			"socks5h://proxy.example:65535",
		)) {
			assertEquals(valid, sanitizeProxyUrl(valid))
		}
		for (invalid in listOf(
			"https://127.0.0.1:8080",
			"http://127.0.0.1",
			"http://127.0.0.1:0",
			"http://127.0.0.1:65536",
			"http://127.0.0.1:8080/path",
			"http://user:pass@127.0.0.1:8080",
			"http://127.0.0.1:8080?q=1",
			"http://127.0.0.1:8080#frag",
			"http://127.0.0.1:8080 bad",
		)) {
			assertFails { sanitizeProxyUrl(invalid) }
		}
	}

	@Test
	fun validateSubscriptionUrlRejectsWhitespaceCredentialsAndNonHttpSchemes() {
		assertEquals("https://example.invalid/feed", validateSubscriptionUrl(" https://example.invalid/feed "))
		assertEquals("http://[::1]:8080/sub", validateSubscriptionUrl("http://[::1]:8080/sub"))
		for (invalid in listOf(
			"",
			"ftp://example.invalid/feed",
			"https://user:pass@example.invalid/feed",
			"https://example.invalid/feed bad",
			"https:///no-host",
		)) {
			assertFails { validateSubscriptionUrl(invalid) }
		}
	}

	@Test
	fun redactionAndValidationExtractionHideUrls() {
		val url = "https://example.invalid/sub?token=secret"
		assertEquals("Invalid Clash profile: …", extractValidationDetail("Error: Invalid Clash profile: $url\n$url"))
		assertFalse("Failed $url".hideUrls().contains("secret"))
		assertNull(extractValidationDetail("   \n "))
	}

	@Test
	fun connectionFilterMatchesMetadataAndChains() {
		val connection =
			DesktopConnection(
				id = "1",
				metadata = DesktopConnectionMetadata("tcp", "Tun", "127.0.0.1", "203.0.113.1", 443u, "example.test"),
				upload = 1,
				download = 2,
				start = "12:00",
				chains = listOf("Exit", "Route A"),
				rule = "MATCH",
			)
		assertTrue(connection.matchesFilter(""))
		assertTrue(connection.matchesFilter("example.test"))
		assertTrue(connection.matchesFilter("route a"))
		assertTrue(connection.matchesFilter("tun"))
		assertFalse(connection.matchesFilter("missing"))
	}

	@Test
	fun tunStatusMapsSessionState() {
		val idle = TunStatus(installed = true)
		assertEquals(VpnSessionState.Stopped, idle.sessionState())
		assertEquals(VpnSessionState.Ready(), idle.copy(id = "active").sessionState())
		assertEquals(VpnSessionState.Failed(SessionFailure.UnexpectedExit), idle.copy(error = "failed").sessionState())
	}

	@Test
	fun chartKeepsOnlyTheLastMinuteOfTheCurrentSession() {
		val first = TrafficSample(Overview(downloadTotal = 1), 0)
		val next = first.copy(timeNanos = 1_000_000_000)
		val end = first.copy(timeNanos = 60_000_000_000)
		val history = listOf(first, next).withSample(end)
		assertEquals(listOf(first, next, end), history)
		assertEquals(history, history.withSample(end))
		val later = end.copy(timeNanos = end.timeNanos + 1)
		assertEquals(listOf(next, end, later), history.withSample(later))
		val reset = later.copy(totals = Overview())
		assertEquals(listOf(reset), history.withSample(reset))
		assertEquals(listOf(first), history.withSample(first))
		assertTrue(history.withSample(null).isEmpty())
	}

	@Test
	fun connectionDurationHandlesOffsetsClockSkewAndUnknownDates() {
		val now = Instant.parse("2026-01-01T09:01:05Z")
		assertEquals("01:05", connectionDuration("2026-01-01T09:00:00Z", now))
		assertEquals("1:01:05", connectionDuration("2026-01-01T16:00:00+08:00", now))
		assertEquals("00:00", connectionDuration("2026-01-01T09:02:00Z", now))
		assertEquals("—", connectionDuration("12:00", now))
	}

	@Test
	fun gpuRenderingChangesApplyOnNextLaunch() {
		val prefs = InMemoryDesktopPreferences()
		val initial = Appearance(prefs)
		assertTrue(initial.gpuRendering)
		initial.chooseGpuRendering(false)
		assertFalse(initial.gpuRendering)
		assertTrue(initial.gpuRenderingAtStartup)

		val reopened = Appearance(prefs)
		assertFalse(reopened.gpuRenderingAtStartup)
		reopened.chooseGpuRendering(true)
		assertFalse(reopened.gpuRenderingAtStartup)
		assertTrue(Appearance(prefs).gpuRenderingAtStartup)
	}

	@Test
	fun appearancePersistsInCommonPreferences() {
		val prefs = InMemoryDesktopPreferences()
		try {
			val appearance = Appearance(prefs)
			appearance.chooseTheme("dark")
			appearance.chooseLanguage("zh")
			appearance.resize(200)
			val reopened = Appearance(prefs)
			assertEquals("dark", reopened.theme)
			assertEquals("zh", reopened.language)
			assertEquals(150, reopened.scale)
		} finally {
			useLanguage("system")
		}
	}
}
