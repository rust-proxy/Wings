package rs.wings.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import rs.wings.android.ui.components.rememberProfileTransfer
import rs.wings.android.viewmodel.ProfileTransfer
import rs.wings.android.viewmodel.TransferPhase

class ProfileTransferLifecycleTest {
	@get:Rule
	val compose = createAndroidComposeRule<ComponentActivity>()

	@Test
	fun switchingAppsKeepsTheReceivingSessionUntilDismissed() {
		val activity = compose.activity
		val transfer = ProfileTransfer(activity.application, activity.lifecycleScope) { _, _, _ -> error("Unexpected import") }
		compose.setContent { rememberProfileTransfer(transfer) { null } }
		compose.runOnIdle { transfer.open(null) }
		compose.waitUntil(15_000) { transfer.state?.phase == TransferPhase.Discovering }
		val address = compose.runOnIdle { checkNotNull(transfer.state).address }
		val scenario = compose.activityRule.scenario
		scenario.moveToState(Lifecycle.State.CREATED)
		scenario.moveToState(Lifecycle.State.RESUMED)
		compose.runOnIdle {
			assertEquals(TransferPhase.Discovering, transfer.state?.phase)
			assertEquals(address, transfer.state?.address)
			transfer.close()
			assertNull(transfer.state)
		}
	}
}
