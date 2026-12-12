package rs.wings.android.service

import android.net.VpnService
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnAppFilterDeviceTest {
	@Test
	fun allowListRequiresAnInstalledPackageEvenIfTheBuilderAcceptsMissingNames() {
		val context = InstrumentationRegistry.getInstrumentation().targetContext
		val missing = "${context.packageName}.notinstalled"
		val packages = context.packageManager
		assertFalse(VpnService().Builder().applyAppFilter(packages, true, listOf(missing)))
		assertTrue(VpnService().Builder().applyAppFilter(packages, true, listOf(missing, context.packageName)))
	}
}
