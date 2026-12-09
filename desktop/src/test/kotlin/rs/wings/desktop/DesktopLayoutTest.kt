package rs.wings.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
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
	fun selectedPageAndModeSurviveRailToBarResize() =
		runDesktopComposeUiTest {
			var width by mutableStateOf(960.dp)
			setContent {
				var page by remember { mutableStateOf(DesktopPage.Profile) }
				var tun by remember { mutableStateOf(false) }
				MaterialTheme {
					Box(Modifier.size(width, 390.dp)) {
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
			assertTrue(settings.getUnclippedBoundsInRoot().right <= mode.getUnclippedBoundsInRoot().left)

			runOnIdle { width = 530.dp }
			settings.assertIsSelected()
			mode.assertIsSelected().assertIsDisplayed()
			assertTrue(settings.getUnclippedBoundsInRoot().top >= mode.getUnclippedBoundsInRoot().bottom)
			onNode(hasText(label("profiles")) and hasClickAction()).performClick()
			onNodeWithText("example.yaml").assertIsDisplayed()
		}
}
