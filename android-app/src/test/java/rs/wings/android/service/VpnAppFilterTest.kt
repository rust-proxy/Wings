package rs.wings.android.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnAppFilterTest {
	@Test
	fun emptyOrUninstalledAllowListCannotEstablishVpn() {
		assertFalse(applyVpnAppFilter(true, emptyList()) { true })
		assertFalse(applyVpnAppFilter(true, listOf("gone")) { false })
		assertTrue(applyVpnAppFilter(false, emptyList()) { false })
		assertTrue(applyVpnAppFilter(false, listOf("gone")) { false })
	}

	@Test
	fun appliesEveryInstalledEntryEvenAfterFirstSuccess() {
		val added = mutableListOf<String>()
		val valid =
			applyVpnAppFilter(true, listOf("one", "gone", "two")) {
				it != "gone" && added.add(it)
			}
		assertTrue(valid)
		assertEquals(listOf("one", "two"), added)
	}
}
