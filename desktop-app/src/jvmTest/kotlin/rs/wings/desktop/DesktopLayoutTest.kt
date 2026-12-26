package rs.wings.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import kotlinx.coroutines.flow.MutableStateFlow
import rs.wings.shared.data.Overview
import rs.wings.shared.data.ProxyInfo
import rs.wings.shared.model.Profile
import rs.wings.shared.model.ProfileType
import rs.wings.shared.service.VpnSessionState
import rs.wings.shared.viewmodel.PanelAction
import rs.wings.shared.viewmodel.PanelUiState
import rs.wings.shared.viewmodel.ProxyDelay
import rs.wings.shared.viewmodel.sampleTraffic
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DesktopLayoutTest {
	@Test
	fun captionButtonsControlTheWindowAndRequestClose() =
		runDesktopComposeUiTest {
			val state = WindowState()
			var closes = 0
			setContent { Row { CaptionButtons(state) { closes++ } } }
			onNodeWithContentDescription(label("maximizeWindow")).performClick()
			runOnIdle { assertEquals(WindowPlacement.Maximized, state.placement) }
			onNodeWithContentDescription(label("restoreWindow")).performClick()
			runOnIdle { assertEquals(WindowPlacement.Floating, state.placement) }
			onNodeWithContentDescription(label("minimizeWindow")).performClick()
			runOnIdle { assertTrue(state.isMinimized) }
			onNodeWithContentDescription(label("closeWindow")).performClick()
			runOnIdle { assertEquals(1, closes) }
		}

	@Test
	fun navigationFollowsAspectRatioAndPreservesTheCurrentPage() =
		runDesktopComposeUiTest {
			var height by mutableStateOf(480.dp)
			setContent {
				var page by remember { mutableStateOf(DesktopPage.Profile) }
				var tun by remember { mutableStateOf(false) }
				MaterialTheme {
					Box(Modifier.size(600.dp, height)) {
						DesktopLayout(page, { page = it }, error = null) {
							if (page == DesktopPage.Settings) {
								SettingsPage(tun, editable = true, stopped = true, installed = false, onMode = {
									tun = it
								}, onManage = {
								}, appearance = remember { Appearance(JvmDesktopPreferences(Preferences.userNodeForPackage(DesktopLayoutTest::class.java))) })
							} else {
								ProfilePage(
									items = listOf(Profile(name = "example.yaml", filePath = "local")),
									busy = false,
									onSelect = {},
									onSubscribe = { _, _, _, _ -> },
									onVerify = {},
									onRename = { _, _ -> },
									onEdit = { _, _, _, _ -> },
									notice = null,
									onDismissNotice = {},
									onRefresh = {},
									onRemove = {},
									editable = true,
									onChoose = {},
								)
							}
						}
					}
				}
			}
			val settings = onNode(hasText(label("settings")) and hasClickAction())
			settings.performClick()
			val mode = onNodeWithText(label("tun"))
			mode.performClick()
			mode.assertIsSelected()
			val profile = onNode(hasText(label("profiles")) and hasClickAction())
			val toggle = onNodeWithContentDescription(label("expandNavigation"))
			toggle.performClick()
			onNodeWithContentDescription(label("collapseNavigation")).assertIsDisplayed()
			runOnIdle { height = 479.dp }
			toggle.assertDoesNotExist()
			onNodeWithContentDescription(label("collapseNavigation")).assertDoesNotExist()
			assertTrue(settings.getUnclippedBoundsInRoot().right <= mode.getUnclippedBoundsInRoot().left)
			for (newHeight in listOf(600.dp, 650.dp)) {
				runOnIdle { height = newHeight }
				settings.assertIsSelected().assertIsDisplayed()
				mode.assertIsSelected().assertIsDisplayed()
				assertTrue(settings.getUnclippedBoundsInRoot().top >= mode.getUnclippedBoundsInRoot().bottom)
				assertTrue(profile.getUnclippedBoundsInRoot().right <= settings.getUnclippedBoundsInRoot().left)
			}
			runOnIdle { height = 599.dp }
			toggle.assertIsDisplayed()
			settings.assertIsSelected()
			onNode(hasText(label("profiles")) and hasClickAction()).performClick()
			onNodeWithText("example.yaml").assertIsDisplayed()
		}

	@Test
	fun compactLayoutShowsEveryDestinationAndBothImportActions() =
		runDesktopComposeUiTest {
			val session = MutableStateFlow<VpnSessionState>(VpnSessionState.Stopped)
			var chosen = false
			var subscribing = false
			var destination = DesktopPage.Overview
			setContent {
				CompositionLocalProvider(LocalDensity provides Density(1f)) {
					Box(Modifier.size(353.dp, 236.dp)) {
						DesktopLayout(DesktopPage.Overview, { destination = it }, error = null) {
							OverviewPage(
								session = session,
								controller = null,
								visible = true,
								tun = false,
								profileName = null,
								busy = false,
								onPower = { chosen = true },
								onProfile = {},
								onConnections = {},
								onSubscribe = { subscribing = true },
							)
						}
					}
				}
			}
			for (page in DesktopPage.entries) {
				onNodeWithContentDescription(label(page.title)).assertIsDisplayed().performClick()
				runOnIdle { assertEquals(page, destination) }
			}
			onNodeWithText(label("choose")).assertIsDisplayed().performClick()
			onNodeWithText(label("subscribe")).assertIsDisplayed().performClick()
			runOnIdle { assertTrue(chosen && subscribing) }
		}

	@Test
	fun profileActionsUseTheSelectedEntryAndRequireRemovalConfirmation() =
		runDesktopComposeUiTest {
			val local = Profile(name = "Local.yaml", filePath = "example.yaml", isActive = true)
			val remote = Profile(name = "Remote", filePath = "saved.yaml", type = ProfileType.REMOTE, url = "https://example.invalid/private")
			var items by mutableStateOf(emptyList<Profile>())
			var added: List<String>? = null
			var selected: Profile? = null
			var refreshed: Profile? = null
			var removed: Profile? = null
			var verified: Profile? = null
			var renamed: String? = null
			var edited: List<String>? = null
			var notice by mutableStateOf<String?>(null)
			setContent {
				MaterialTheme {
					ProfilePage(
						items = items,
						busy = false,
						onSelect = { selected = it },
						onSubscribe = { name, url, ua, proxy -> added = listOf(name, url, ua, proxy) },
						onVerify = {
							verified = it
							notice = label("profileValid")
						},
						onRename = { _, name -> renamed = name },
						onEdit = { _, name, ua, proxy -> edited = listOf(name, ua, proxy) },
						notice = notice,
						onDismissNotice = { notice = null },
						onRefresh = { refreshed = it },
						onRemove = { removed = it },
						editable = true,
						onChoose = {},
					)
				}
			}
			onNodeWithText(label("noProfiles")).assertIsDisplayed()
			onNodeWithText(label("subscribe")).performClick()
			val fields = onAllNodes(hasSetTextAction())
			fields[0].performTextInput("Test")
			fields[1].performTextInput("https://example.invalid/feed")
			onNodeWithText(label("advancedOptions")).performScrollTo().performClick()
			fields[2].performTextInput("Wings/1")
			fields[3].performTextInput("socks5://127.0.0.1:1080")
			onNodeWithText(label("add")).performClick()
			runOnIdle {
				assertEquals(listOf("Test", "https://example.invalid/feed", "Wings/1", "socks5://127.0.0.1:1080"), added)
				items = listOf(local, remote)
			}
			onNodeWithText(label("noProfiles")).assertDoesNotExist()
			onNodeWithText(local.name).assertIsSelected()
			onNodeWithText("${label("localProfile")}  ·  0 B").assertIsDisplayed()
			onAllNodesWithText(label("verify"))[0].performScrollTo().performClick()
			runOnIdle { assertEquals(local, verified) }
			onNodeWithText(label("profileValid")).performScrollTo().assertIsDisplayed()
			onNodeWithText(label("dismiss")).performClick()
			onNodeWithText(label("profileValid")).assertDoesNotExist()
			onNodeWithText(label("rename")).performScrollTo().performClick()
			onNode(hasSetTextAction()).performTextReplacement("Updated")
			onNodeWithText(label("save")).performClick()
			runOnIdle { assertEquals("Updated", renamed) }
			onNodeWithText(label("editSubscription")).performScrollTo().performClick()
			onNodeWithText(label("subscriptionUrl")).assertDoesNotExist()
			onAllNodes(hasSetTextAction())[1].performTextReplacement("Test/1")
			onAllNodes(hasSetTextAction())[2].performTextReplacement("http://localhost:8080")
			onNodeWithText(label("save")).performClick()
			runOnIdle { assertEquals(listOf("Remote", "Test/1", "http://localhost:8080"), edited) }
			onNodeWithText(checkNotNull(remote.url)).assertDoesNotExist()
			onNodeWithText(remote.name).performScrollTo().performClick()
			onNodeWithText(label("refresh")).performScrollTo().performClick()
			runOnIdle {
				assertEquals(remote, selected)
				assertEquals(remote, refreshed)
			}
			onNodeWithText(label("subscribe")).performScrollTo().performClick()
			onNodeWithText(label("cancel")).performClick()
			onAllNodesWithContentDescription(label("moreActions"))[1].performScrollTo().performClick()
			onNodeWithText(label("remove")).performClick()
			onNodeWithText(label("removeProfile")).assertIsDisplayed()
			runOnIdle { assertEquals(null, removed) }
			onNodeWithText(label("cancel")).performClick()
			runOnIdle { assertEquals(null, removed) }
		}

	@Test
	fun appearanceSurvivesReopenAndClampsOutOfRangeScale() {
		val prefs = Preferences.userNodeForPackage(DesktopLayoutTest::class.java).node(UUID.randomUUID().toString())
		val desktopPrefs = JvmDesktopPreferences(prefs)
		try {
			val appearance = Appearance(desktopPrefs)
			assertEquals("system", appearance.theme)
			assertEquals(100, appearance.scale)
			appearance.chooseTheme("dark")
			appearance.resize(115)
			assertEquals("dark", Appearance(desktopPrefs).theme)
			assertEquals(115, Appearance(desktopPrefs).scale)
			appearance.resize(200)
			assertEquals(150, Appearance(desktopPrefs).scale)
			appearance.resize(20)
			assertEquals(75, Appearance(desktopPrefs).scale)
		} finally {
			prefs.removeNode()
		}
	}

	@Test
	fun connectionsRefreshOnlyWhileVisibleAndFilterByProxyChain() =
		runDesktopComposeUiTest {
			val status = TunStatus(installed = true, id = "current", supportsConnections = true)
			val session = MutableStateFlow<VpnSessionState>(VpnSessionState.Ready())
			val requests = AtomicInteger()
			var visible by mutableStateOf(false)
			val response =
				"""
				{"downloadTotal":12,"uploadTotal":3,"connections":[{
					"id":"example","upload":3,"download":12,"start":"12:00","chains":["Exit","Route A"],"rule":"MATCH",
					"metadata":{"network":"tcp","type":"Tun","sourceIP":"127.0.0.1",
					"destinationIP":"::1","destinationPort":443,"host":"example.test"}
				}]}
				""".trimIndent()
			testTunController(status) { op, args ->
				assertEquals("connections", op)
				assertEquals(status.id, args["id"])
				requests.incrementAndGet()
				json.parseToJsonElement(response)
			}.use { controller ->
				setContent { MaterialTheme { Column { ConnectionsPage(controller, session, visible) } } }
				runOnIdle {
					assertEquals(0, requests.get())
					visible = true
				}
				val target = "example.test:443"
				waitUntil(timeoutMillis = 5000) { onAllNodesWithText(target).fetchSemanticsNodes().isNotEmpty() }
				onNodeWithText(target).performClick()
				onNodeWithText("Route A → Exit", substring = true).assertIsDisplayed()
				onNodeWithContentDescription(label("hideDetails")).performClick()
				onAllNodesWithText("12 B")[0].assertIsDisplayed()
				onAllNodesWithText("3 B")[0].assertIsDisplayed()
				onNodeWithText(label("pause")).performClick()
				waitForIdle()
				val pausedCount = requests.get()
				mainClock.advanceTimeBy(4500)
				runOnIdle { assertEquals(pausedCount, requests.get()) }
				onNode(hasSetTextAction()).performTextInput("tun")
				onNodeWithText(target).assertIsDisplayed()
				onNode(hasSetTextAction()).performTextClearance()
				runOnIdle { session.value = VpnSessionState.Stopped }
				onNodeWithText(target).assertDoesNotExist()
				runOnIdle { session.value = VpnSessionState.Ready() }
				onNodeWithText(target).assertDoesNotExist()
				runOnIdle { assertEquals(pausedCount, requests.get()) }
				onNodeWithText(label("resume")).performClick()
				waitUntil(timeoutMillis = 5000) { requests.get() > pausedCount }
				waitUntil(timeoutMillis = 5000) { onAllNodesWithText(target).fetchSemanticsNodes().isNotEmpty() }
				onNode(hasSetTextAction()).performTextInput("route a")
				onNodeWithText(target).assertIsDisplayed()
				onNode(hasSetTextAction()).performTextInput("x")
				onNodeWithText(target).assertDoesNotExist()
				onNodeWithText(label("noMatch")).assertIsDisplayed()
				onNodeWithText("1  ·  ${label("matched")} 0").assertIsDisplayed()
				runOnIdle { visible = false }
				waitForIdle()
				val count = requests.get()
				mainClock.advanceTimeBy(4000)
				runOnIdle { assertEquals(count, requests.get()) }
			}
		}

	@Test
	fun oldTunServiceShowsUpgradeHintWithoutRequestingConnections() =
		runDesktopComposeUiTest {
			val status = json.decodeFromString<TunStatus>("""{"installed":true,"id":"older","pid":42,"supportsOverview":true}""")
			val session = MutableStateFlow<VpnSessionState>(VpnSessionState.Ready())
			testTunController(status) { _, _ -> error("Unexpected request to an older service") }.use { controller ->
				setContent { MaterialTheme { ConnectionsPage(controller, session, visible = true) } }
				onNodeWithText(label("connectionsUpgrade")).assertIsDisplayed()
				onNodeWithText(label("filterConnections")).assertDoesNotExist()
			}
		}

	@Test
	fun proxyGroupsSwitchAtTheContentWidthAndKeepTheirSelection() =
		runDesktopComposeUiTest {
			val state =
				PanelUiState(
					proxies =
						listOf(
							ProxyInfo("Group A", "Selector", listOf("Node A")),
							ProxyInfo("Group B", "Selector", listOf("Node B")),
						),
				)
			var width by mutableStateOf(467.dp)
			var landscape by mutableStateOf(true)
			var action: PanelAction? = null
			setContent {
				CompositionLocalProvider(LocalDensity provides Density(1f)) {
					Box(Modifier.size(width, 390.dp)) {
						ProxyGroupsContent(state, error = null, landscape = landscape) { action = it }
					}
				}
			}
			val groupB = onNodeWithText("Group B")
			val nodeB = onNodeWithText("Node B")
			val back = onNodeWithContentDescription(label("backToGroups"))
			groupB.performClick().assertIsSelected()
			assertTrue(groupB.getUnclippedBoundsInRoot().right <= nodeB.getUnclippedBoundsInRoot().left)
			runOnIdle { width = 466.dp }
			onNodeWithText("Group A").assertDoesNotExist()
			back.assertIsDisplayed()
			nodeB.performClick()
			runOnIdle { assertEquals(PanelAction.SelectProxy("Group B", "Node B"), action) }
			back.performClick()
			nodeB.assertDoesNotExist()
			onNodeWithText("Group A").performClick()
			onNodeWithText("Node A").assertIsDisplayed()
			runOnIdle {
				landscape = false
				width = 699.dp
			}
			back.assertIsDisplayed()
			runOnIdle { width = 700.dp }
			back.assertDoesNotExist()
			onNodeWithText("Group A").assertIsSelected()
			groupB.assertIsDisplayed()
		}

	@Test
	fun nodesShowCurrentChoiceProtocolAndSortMeasuredDelays() =
		runDesktopComposeUiTest {
			val state =
				PanelUiState(
					proxies =
						listOf(
							ProxyInfo("Auto", "URLTest", listOf("Slow", "Fast", "Failed"), "Fast"),
							ProxyInfo("Fast", "Trojan"),
							ProxyInfo("Slow", "VMess"),
						),
					delays = mapOf("Slow" to ProxyDelay.Measured(600), "Fast" to ProxyDelay.Measured(99), "Failed" to ProxyDelay.Timeout),
				)
			setContent {
				Box(Modifier.size(510.dp, 600.dp)) {
					ProxyGroupsContent(state, null, true) { error("Automatic group cannot be selected") }
				}
			}
			onNodeWithText("${label("currentNode")}  Fast").assertIsDisplayed()
			onNodeWithText("URLTest  ·  3 ${label("nodes")}").assertIsDisplayed()
			onNodeWithText("URLTest").assertIsDisplayed()
			onNodeWithText("Trojan").assertIsDisplayed()
			onNodeWithText("99 ms").assertIsDisplayed()
			onNodeWithText(label("timeout")).assertIsDisplayed()
			val fast = onNodeWithText("Fast")
			val slow = onNodeWithText("Slow")
			assertTrue(slow.getUnclippedBoundsInRoot().top < fast.getUnclippedBoundsInRoot().top)
			onNodeWithText(label("sortDelay")).performClick()
			assertTrue(fast.getUnclippedBoundsInRoot().top < slow.getUnclippedBoundsInRoot().top)
			onNode(hasSetTextAction()).performTextInput("fas")
			fast.assertIsDisplayed()
			slow.assertDoesNotExist()
			onNodeWithText(label("timeout")).assertDoesNotExist()
		}

	@Test
	fun ratesUseActualElapsedTimeAndResetOnCounterChanges() {
		val first = sampleTraffic(null, Overview(downloadTotal = 100, uploadTotal = 200), 0)
		assertEquals(0L, first.down)
		val second = sampleTraffic(first, Overview(downloadTotal = 2600, uploadTotal = 1450), 2_500_000_000)
		assertEquals(1000L, second.down)
		assertEquals(500L, second.up)
		val reset = sampleTraffic(second, Overview(uploadTotal = 1600), 3_000_000_000)
		assertEquals(0L, reset.down)
		assertEquals(0L, reset.up)
		assertEquals(0L, sampleTraffic(first, second.totals, 0).up)
	}

	@Test
	fun overviewStartsAtZeroAndClearsRatesWhenStopped() =
		runDesktopComposeUiTest {
			val session = MutableStateFlow<VpnSessionState>(VpnSessionState.Ready())
			val status = TunStatus(installed = true, id = "current", supportsOverview = true)
			val requests = AtomicInteger()
			testTunController(status) { operation, _ ->
				assertEquals("overview", operation)
				val total = requests.incrementAndGet() * 1024
				json.parseToJsonElement("""{"downloadTotal":$total,"uploadTotal":$total,"connectionCount":0,"memory":0}""")
			}.use { controller ->
				setContent {
					MaterialTheme {
						OverviewPage(session, controller, true, true, "Example", false, {}, {}, {}, {})
					}
				}
				waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 KiB").fetchSemanticsNodes().size == 2 }
				assertEquals(2, onAllNodesWithText("0 B/s").fetchSemanticsNodes().size)
				mainClock.advanceTimeBy(3100)
				waitUntil(timeoutMillis = 5000) { onAllNodesWithText("2 KiB").fetchSemanticsNodes().size == 2 }
				onNodeWithText(label("peakRate"), substring = true).assertIsDisplayed()
				assertEquals(3, onAllNodesWithText("/s", substring = true).fetchSemanticsNodes().size)
				onNodeWithText("0 B/s").assertDoesNotExist()
				runOnIdle { session.value = VpnSessionState.Stopped }
				waitUntil(timeoutMillis = 5000) { onAllNodesWithText("0 B/s").fetchSemanticsNodes().size == 2 }
			}
		}

	@Test
	fun copyUsesOnlyTheSocketAddressAndClearsFeedback() =
		runDesktopComposeUiTest {
			var copied: String? = null
			setContent {
				Column {
					EndpointRow("HTTP / SOCKS  [::1]:7890", false) { copied = it }
					EndpointRow("TUN  ·  PID 42", true) { error("TUN has no listener") }
				}
			}
			onNodeWithText(label("copyAddress")).performClick()
			runOnIdle { assertEquals("[::1]:7890", copied) }
			onNodeWithText(label("copied")).assertIsDisplayed()
			mainClock.advanceTimeBy(1700)
			onNodeWithText(label("copyAddress")).assertIsDisplayed()
		}

	@Test
	fun paletteAndModeApplyImmediatelyInCompactSettings() =
		runDesktopComposeUiTest {
			val appearance = Appearance(InMemoryDesktopPreferences()).apply { chooseTheme("light") }
			var primary = Color.Unspecified
			setContent {
				MaterialTheme(colorScheme = appearance.colors(appearance.palette)) {
					val scheme = MaterialTheme.colorScheme
					SideEffect { primary = scheme.primary }
					Box(Modifier.size(353.dp, 236.dp)) {
						SettingsPage(false, true, true, false, {}, {}, appearance)
					}
				}
			}
			onNodeWithText("Catppuccin").performScrollTo().performClick().assertIsSelected()
			runOnIdle { assertEquals(Color(0xFF8839EF), primary) }
			for ((title, expected) in listOf(
				"Frappé" to Color(0xFFCA9EE6),
				"Macchiato" to Color(0xFFC6A0F6),
				"Latte" to Color(0xFF8839EF),
				"Mocha" to Color(0xFFCBA6F7),
			)) {
				onNodeWithText(title).performScrollTo().performClick().assertIsSelected()
				runOnIdle { assertEquals(expected, primary) }
			}
			onAllNodesWithText(label("system"))[0].performScrollTo().performClick().assertIsSelected()
			onNodeWithText("Latte / Mocha").performScrollTo().assertIsDisplayed()
			onNodeWithText("Mocha").performScrollTo().performClick()
			onNodeWithText("Material You").performScrollTo().performClick().assertIsSelected()
			runOnIdle {
				assertEquals("dark", appearance.theme)
				assertEquals(desktopColors(DesktopPalette.MATERIAL_YOU, true, wingsPurple).primary, primary)
			}
		}

	@Test
	fun gpuSwitchShowsActualRendererAndPendingChanges() =
		runDesktopComposeUiTest {
			val prefs = InMemoryDesktopPreferences()
			var appearance by mutableStateOf(Appearance(prefs))
			var accelerated by mutableStateOf<Boolean?>(null)
			setContent {
				MaterialTheme {
					val renderer = accelerated?.let { RendererInfo(if (it) "OpenGL" else "CPU", it) }
					SettingsPage(false, true, true, false, {}, {}, appearance, renderer)
				}
			}
			val toggle = onNodeWithText(label("gpuRendering"))
			toggle.assertDoesNotExist()
			runOnIdle { accelerated = true }
			toggle.performScrollTo().assertIsOn()
			onNodeWithText("OpenGL", substring = true).assertIsDisplayed()
			toggle.performClick().assertIsOff()
			onNodeWithText(label("renderingRestart")).assertIsDisplayed()
			toggle.performClick().assertIsOn()
			onNodeWithText(label("renderingRestart")).assertDoesNotExist()
			runOnIdle { accelerated = false }
			onNodeWithText(label("renderingFallback")).assertIsDisplayed()
			toggle.performClick()
			runOnIdle { appearance = Appearance(prefs) }
			toggle.assertIsOff()
			onNodeWithText("CPU", substring = true).assertIsDisplayed()
		}

	@Test
	fun languageSwitchRecomposesSettingsAndErrorCanBeDismissed() {
		val prefs = Preferences.userNodeForPackage(DesktopLayoutTest::class.java).node(UUID.randomUUID().toString())
		val desktopPrefs = JvmDesktopPreferences(prefs)
		try {
			val appearance = Appearance(desktopPrefs)
			appearance.chooseLanguage("zh")
			runDesktopComposeUiTest {
				var error by mutableStateOf<String?>("Test error")
				setContent {
					MaterialTheme {
						DesktopLayout(DesktopPage.Settings, {}, error, onDismissError = { error = null }) {
							SettingsPage(false, true, true, false, {}, {}, appearance)
						}
					}
				}
				onNodeWithText("关闭").performClick()
				onNodeWithText("Test error").assertDoesNotExist()
				onNodeWithText("语言").performScrollTo().assertIsDisplayed()
				onNodeWithText("English").performScrollTo().performClick()
				onNodeWithText("Language").assertIsDisplayed()
				onNodeWithText("About Wings").performScrollTo().assertIsDisplayed()
				assertTrue(desktopVersion.matches(Regex("""\d+\.\d+\.\d+.*""")))
				onNodeWithText("Version $desktopVersion").performScrollTo().assertIsDisplayed()
			}
			assertEquals("en", Appearance(desktopPrefs).language)
			val window = WindowPreferences(prefs)
			window.size = DpSize(510.dp, 300.dp)
			window.save(WindowPlacement.Maximized)
			assertEquals(DpSize(530.dp, 390.dp), WindowPreferences(prefs).size)
			assertEquals(WindowPlacement.Maximized, WindowPreferences(prefs).placement)
			window.size = DpSize(1024.dp, 768.dp)
			window.save(WindowPlacement.Floating)
			assertEquals(window.size, WindowPreferences(prefs).size)
			assertEquals(WindowPlacement.Floating, WindowPreferences(prefs).placement)
		} finally {
			useLanguage("system")
			prefs.removeNode()
		}
	}
}
