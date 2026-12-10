package rs.wings.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import rs.wings.android.data.ProxyInfo
import rs.wings.android.viewmodel.PanelAction
import rs.wings.android.viewmodel.PanelUiState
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
								SettingsPage(tun, editable = true, stopped = true, installed = false, onMode = { tun = it }, onManage = {})
							} else {
								ProfilePage("example.yaml", null, editable = true, onChoose = {})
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
}
