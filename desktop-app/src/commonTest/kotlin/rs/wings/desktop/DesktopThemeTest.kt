package rs.wings.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import rs.wings.theme.CatppuccinFlavor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DesktopThemeTest {
	@Test
	fun paletteChoiceSurvivesReopenWithoutChangingTheExistingMode() {
		val prefs = InMemoryDesktopPreferences()
		prefs.putString("theme", "dark")
		val appearance = Appearance(prefs)
		assertEquals(DesktopPalette.MATERIAL_YOU, appearance.palette)
		appearance.choosePalette(DesktopPalette.CATPPUCCIN)
		val reopened = Appearance(prefs)
		assertEquals("dark", reopened.theme)
		assertEquals(DesktopPalette.CATPPUCCIN, reopened.palette)
		reopened.chooseTheme("system")
		assertEquals(DesktopPalette.CATPPUCCIN, Appearance(prefs).palette)
		prefs.putString("palette", "unknown")
		assertEquals(DesktopPalette.MATERIAL_YOU, Appearance(prefs).palette)
	}

	@Test
	fun onlyMaterialYouFollowsTheAccent() {
		for (dark in listOf(false, true)) {
			val blue = Color(0xFF3DAEE9)
			val purple = desktopColors(DesktopPalette.MATERIAL_YOU, dark, wingsPurple)
			val dynamic = desktopColors(DesktopPalette.MATERIAL_YOU, dark, blue)
			assertNotEquals(purple.primary, dynamic.primary)
			assertNotEquals(purple.surface, dynamic.surface)
			assertEquals(dark, dynamic.surface.luminance() < 0.5f)
			val defaultFlavor = if (dark) CatppuccinFlavor.MOCHA else CatppuccinFlavor.LATTE
			assertSame(defaultFlavor.colors, desktopColors(DesktopPalette.CATPPUCCIN, dark, blue))
		}
	}

	@Test
	fun darkFlavorSurvivesLightModeAndPaletteChanges() {
		val prefs = InMemoryDesktopPreferences()
		val appearance = Appearance(prefs)
		appearance.choosePalette(DesktopPalette.CATPPUCCIN)
		for (flavor in CatppuccinFlavor.entries.filter { it.dark }) {
			appearance.chooseFlavor(flavor)
			assertEquals("dark", Appearance(prefs).theme)
			appearance.chooseFlavor(CatppuccinFlavor.LATTE)
			assertEquals("light", Appearance(prefs).theme)
			appearance.chooseTheme("system")
			appearance.choosePalette(DesktopPalette.MATERIAL_YOU)
			val reopened = Appearance(prefs)
			reopened.choosePalette(DesktopPalette.CATPPUCCIN)
			assertEquals("system", reopened.theme)
			assertEquals(flavor, reopened.darkFlavor)
			assertSame(CatppuccinFlavor.LATTE.colors, desktopColors(reopened.palette, false, wingsPurple, reopened.darkFlavor))
			assertSame(flavor.colors, desktopColors(reopened.palette, true, wingsPurple, reopened.darkFlavor))
		}
	}

	@Test
	fun desktopPalettesKeepTextReadableOnCardsAndActions() {
		for (dark in listOf(false, true)) {
			val catppuccin = CatppuccinFlavor.entries.filter { it.dark == dark }.map { it.colors }
			val material =
				listOf(
					desktopColors(DesktopPalette.MATERIAL_YOU, dark, wingsPurple),
					desktopColors(DesktopPalette.MATERIAL_YOU, dark, Color.Yellow),
				)
			for (scheme in catppuccin + material) {
				val pairs =
					listOf(
						scheme.onSurface to scheme.surface,
						scheme.onSurface to scheme.surfaceContainerHighest,
						scheme.onPrimary to scheme.primary,
						scheme.onPrimaryContainer to scheme.primaryContainer,
						scheme.onSecondaryContainer to scheme.secondaryContainer,
						scheme.primary to scheme.surfaceContainerLow,
						scheme.tertiary to scheme.surfaceContainerLow,
					)
				for ((foreground, background) in pairs) {
					val a = foreground.luminance()
					val b = background.luminance()
					assertTrue((maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f) >= 4.5f, "$foreground on $background")
				}
			}
		}
	}

	@Test
	fun portalRejectsMissingAndInvalidAccentChannels() {
		assertEquals(Color(0xFF3DAEE9), parsePortalAccent("(<(0.2392156869, 0.6823529601, 0.9137254953)>,)"))
		for (reply in listOf("", "(<(-1.0, -1.0, -1.0)>,)", "(<(0, 1.1, 0)>,)", "(<(0, NaN, 0)>,)", "(<(1, 0)>,)")) {
			assertNull(parsePortalAccent(reply))
		}
	}
}
