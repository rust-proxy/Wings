package rs.wings.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import rs.wings.theme.CatppuccinFlavor
import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopPreferencesTest {
	@get:Rule
	val temp = TemporaryFolder()

	private val directory get() = temp.root.resolve("桌面")
	private val file get() = directory.resolve(PREFERENCES_FILE)

	private fun open() = JsonDesktopPreferences(file.absolutePath)

	@Test
	fun jvmImportsKnownKeysOnlyOnceWithTheirOriginalTypes() {
		val old = Preferences.userRoot().node("wings-test-${UUID.randomUUID()}")
		try {
			old.put("language", "zh")
			old.put("profile", "本地.yaml")
			old.put("palette", "CATPPUCCIN")
			old.put("catppuccinDarkFlavor", "FRAPPE")
			old.put("theme", "dark")
			old.putInt("scale", 125)
			old.putInt("width", 1010)
			old.putInt("height", 720)
			old.putBoolean("maximized", true)
			old.putBoolean("tun", true)
			old.put("unrelated", "ignored")

			val migrated = openDesktopPreferences(directory) { old }
			assertFalse(migrated.storageError)
			val saved = json.parseToJsonElement(file.readText()).jsonObject
			assertEquals(JsonPrimitive(125), saved["scale"])
			assertEquals(JsonPrimitive(true), saved["tun"])
			assertNull(saved["unrelated"])
			val native = open()
			assertEquals("本地.yaml", native.getStringOrNull("profile"))
			assertEquals("zh", native.getStringOrNull("language"))
			assertEquals("CATPPUCCIN", native.getStringOrNull("palette"))
			assertEquals("FRAPPE", native.getStringOrNull("catppuccinDarkFlavor"))
			assertEquals("dark", native.getStringOrNull("theme"))
			assertEquals(DpSize(1010.dp, 720.dp), WindowPreferences(native).size)
			assertEquals(WindowPlacement.Maximized, WindowPreferences(native).placement)
			native.putString("language", "en")
			assertEquals("zh", old.get("language", null))
			val jvm = openDesktopPreferences(directory) { error("Legacy preferences were read twice") }
			assertEquals("en", jvm.getStringOrNull("language"))
		} finally {
			old.removeNode()
		}
	}

	@Test
	fun existingJsonWinsAndUnknownFieldsSurviveMigration() {
		directory.mkdirs()
		val existing = """{"theme":"light","scale":90,"gpuRendering":false,"future":{"v":[1,2]}}"""
		file.writeText(existing)
		val old = Preferences.userRoot().node("wings-test-${UUID.randomUUID()}")
		try {
			old.put("theme", "dark")
			old.put("width", "invalid")
			old.putInt("scale", 125)
			old.putBoolean("gpuRendering", true)
			old.putBoolean("tun", false)
			val prefs = openDesktopPreferences(directory) { old }
			assertEquals("light", prefs.getStringOrNull("theme"))
			assertEquals(90, prefs.getInt("scale", 100))
			assertFalse(prefs.getBoolean("gpuRendering", true))
			assertFalse(prefs.getBoolean("tun", true))
			assertNull(prefs.get("width"))
			prefs.putString("language", "en")
			assertEquals(json.parseToJsonElement(existing).jsonObject["future"], json.parseToJsonElement(file.readText()).jsonObject["future"])
		} finally {
			old.removeNode()
		}
	}

	@Test
	fun staleWindowDoesNotOverwriteAnotherInstancesChanges() {
		val first = open()
		val second = open()
		val firstWindow = WindowPreferences(first)
		val secondWindow = WindowPreferences(second)
		Appearance(first).chooseFlavor(CatppuccinFlavor.MACCHIATO)
		second.putInt("scale", 120)
		firstWindow.size = DpSize(1070.dp, 741.dp)
		firstWindow.save(WindowPlacement.Maximized)
		second.putBoolean("tun", true)
		secondWindow.save(WindowPlacement.Floating)
		val current = open()
		assertEquals("MACCHIATO", current.getStringOrNull("catppuccinDarkFlavor"))
		assertEquals("dark", current.getStringOrNull("theme"))
		assertEquals(120, current.getInt("scale", 0))
		assertTrue(current.getBoolean("tun", false))
		assertEquals(firstWindow.size, WindowPreferences(current).size)
		assertEquals(WindowPlacement.Maximized, WindowPreferences(current).placement)
	}

	@Test
	fun unreadablePreferencesAreNeverOverwrittenWithDefaults() {
		directory.mkdirs()
		for (invalid in listOf("{", "[]", "")) {
			file.writeText(invalid)
			val prefs = openDesktopPreferences(directory) { error("Cannot migrate over unreadable JSON") }
			assertTrue(prefs.storageError)
			assertEquals(100, prefs.getInt("scale", 100))
			prefs.dismissError()
			assertFalse(prefs.storageError)
			prefs.putInt("scale", 110)
			assertEquals(110, prefs.getInt("scale", 0))
			assertTrue(prefs.storageError)
			assertEquals(invalid, file.readText())
		}
	}
}
