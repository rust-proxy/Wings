package rs.wings.desktop

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.util.prefs.Preferences

private const val MIGRATED = "jvmPreferencesMigrated"

internal fun openDesktopPreferences(
	directory: File,
	legacy: () -> Preferences = { Preferences.userNodeForPackage(DesktopCore::class.java) },
): JsonDesktopPreferences {
	val prefs = JsonDesktopPreferences(directory.resolve(PREFERENCES_FILE).absolutePath)
	if (prefs.storageError || prefs.getBoolean(MIGRATED, false)) return prefs
	val old =
		try {
			legacy()
		} catch (_: SecurityException) {
			return prefs
		}
	prefs.importMissing(
		buildJsonObject {
			for (key in listOf("theme", "palette", "catppuccinDarkFlavor", "language", "profile")) {
				old.get(key, null)?.let { put(key, it) }
			}
			for (key in listOf("scale", "width", "height")) {
				old.get(key, null)?.toIntOrNull()?.let { put(key, it) }
			}
			for (key in listOf("maximized", "tun", "gpuRendering")) {
				old.get(key, null)?.toBooleanStrictOrNull()?.let { put(key, it) }
			}
			put(MIGRATED, true)
		},
	)
	return prefs
}

internal actual fun readTextFile(path: String): String? =
	try {
		Files.readString(Path.of(path))
	} catch (_: NoSuchFileException) {
		null
	}

internal actual fun writeTextFileAtomic(
	path: String,
	content: String,
) {
	val target = Path.of(path).toAbsolutePath()
	val temp = Files.createTempFile(target.parent, ".preferences-", ".tmp")
	try {
		Files.writeString(temp, content)
		try {
			Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING)
		} catch (_: AtomicMoveNotSupportedException) {
			Files.move(temp, target, REPLACE_EXISTING)
		}
	} finally {
		Files.deleteIfExists(temp)
	}
}

@Synchronized
internal actual fun withPreferenceLock(
	path: String,
	action: () -> Unit,
) {
	val lock = Path.of(path).toAbsolutePath()
	Files.createDirectories(lock.parent)
	FileChannel.open(lock, CREATE, WRITE).use { channel ->
		channel.lock(0, 1, false).use { action() }
	}
}
