package rs.wings.android

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import rs.wings.android.theme.AppTheme
import rs.wings.android.ui.filterProxyGroups
import rs.wings.android.ui.sortByLatency
import rs.wings.shared.data.ProxyInfo
import rs.wings.shared.viewmodel.ProxyDelay
import rs.wings.theme.CatppuccinFlavor

class AppearanceAndProxyTest {
	@Test
	fun existingInstallsKeepSystemColorsAndCustomThemesRoundTrip() {
		assertEquals(AppTheme.MATERIAL_YOU, AppTheme.fromSetting(null))
		assertEquals(AppTheme.MATERIAL_YOU, AppTheme.fromSetting("obsolete"))
		AppTheme.entries.forEach { assertEquals(it, AppTheme.fromSetting(it.name)) }
	}

	@Test
	fun catppuccinKeepsThePreferredDarkFlavorInSystemMode() {
		for (value in listOf(null, "unknown", "LATTE")) {
			assertEquals(CatppuccinFlavor.MOCHA, CatppuccinFlavor.darkFromSetting(value))
		}
		for (flavor in CatppuccinFlavor.entries.filter { it.dark }) {
			val saved = CatppuccinFlavor.darkFromSetting(flavor.name)
			assertEquals(CatppuccinFlavor.LATTE, saved.forMode(false))
			assertEquals(flavor, saved.forMode(true))
		}
	}

	@Test
	fun catppuccinTextStaysLegibleOnCardsAndSelection() {
		for (flavor in CatppuccinFlavor.entries) {
			val scheme = flavor.colors
			assertEquals(flavor.dark, scheme.surface.luminance() < 0.5f)
			val pairs =
				listOf(
					scheme.onSurface to scheme.surface,
					scheme.onSurfaceVariant to scheme.surfaceContainer,
					scheme.onPrimary to scheme.primary,
					scheme.onPrimaryContainer to scheme.primaryContainer,
					scheme.primary to scheme.surfaceContainer,
					scheme.tertiary to scheme.surfaceContainer,
					scheme.error to scheme.surfaceContainer,
				)
			for ((text, background) in pairs) {
				val a = text.luminance()
				val b = background.luminance()
				assertTrue("Low contrast for $text on $background", (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f) >= 4.5f)
			}
		}
	}

	@Test
	fun groupSearchPreservesTheActualSelectionWhenItIsFilteredOut() {
		val group = ProxyInfo("Media", "Selector", listOf("Tokyo", "Seoul"), now = "Tokyo")
		val groups = listOf(group, ProxyInfo("Other", "Selector", listOf("DIRECT")))
		assertEquals(groups, filterProxyGroups(groups, " "))
		assertEquals(listOf(group), filterProxyGroups(groups, " MEDIA "))
		assertEquals(listOf(group.copy(all = listOf("Seoul"))), filterProxyGroups(groups, "oul"))
		assertTrue(filterProxyGroups(groups, "missing").isEmpty())
	}

	@Test
	fun sortingIsStableWithUnknownAndTimedOutDelays() {
		val delays =
			mapOf(
				"a" to ProxyDelay.Measured(80),
				"b" to ProxyDelay.Measured(20),
				"c" to ProxyDelay.Measured(20),
				"d" to ProxyDelay.Testing,
				"e" to ProxyDelay.Timeout,
			)
		val options = listOf("e", "a", "d", "c", "b", "f")
		assertEquals(listOf("c", "b", "a", "d", "f", "e"), sortByLatency(options, delays))
		assertEquals(options, sortByLatency(options, emptyMap()))
	}
}
