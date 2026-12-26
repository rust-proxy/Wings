package rs.wings.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

internal const val PREFERENCES_FILE = "preferences.json"

internal expect fun readTextFile(path: String): String?

internal expect fun writeTextFileAtomic(
	path: String,
	content: String,
)

internal expect fun withPreferenceLock(
	path: String,
	action: () -> Unit,
)

internal interface DesktopPreferences {
	fun get(key: String): JsonPrimitive?

	fun edit(block: JsonObjectBuilder.() -> Unit)

	fun getStringOrNull(key: String): String? = get(key)?.takeIf { it.isString }?.content

	fun getString(
		key: String,
		default: String,
	): String = getStringOrNull(key) ?: default

	fun getInt(
		key: String,
		default: Int,
	): Int = get(key)?.intOrNull ?: default

	fun getBoolean(
		key: String,
		default: Boolean,
	): Boolean = get(key)?.booleanOrNull ?: default

	fun putString(
		key: String,
		value: String,
	) = edit { put(key, value) }

	fun putInt(
		key: String,
		value: Int,
	) = edit { put(key, value) }

	fun putBoolean(
		key: String,
		value: Boolean,
	) = edit { put(key, value) }
}

internal class JsonDesktopPreferences(
	private val filePath: String,
) : DesktopPreferences {
	private val storeJson = Json { prettyPrint = true }
	var storageError by mutableStateOf(false)
		private set
	private var entries =
		try {
			load()
		} catch (_: Exception) {
			storageError = true
			emptyMap()
		}

	private fun load(): Map<String, JsonElement> {
		val content = readTextFile(filePath) ?: return emptyMap()
		return storeJson.parseToJsonElement(content).jsonObject
	}

	fun dismissError() {
		storageError = false
	}

	override fun get(key: String): JsonPrimitive? = entries[key] as? JsonPrimitive

	override fun edit(block: JsonObjectBuilder.() -> Unit) = persist(buildJsonObject(block), onlyMissing = false)

	fun importMissing(values: JsonObject) = persist(values, onlyMissing = true)

	private fun persist(
		changes: JsonObject,
		onlyMissing: Boolean,
	) {
		fun merge(current: Map<String, JsonElement>) = if (onlyMissing) changes + current else current + changes

		try {
			// Lock a stable sidecar, since replacing the JSON file changes its identity.
			withPreferenceLock("$filePath.lock") {
				val latest = load()
				entries = merge(latest)
				if (entries != latest) {
					writeTextFileAtomic(filePath, storeJson.encodeToString(JsonObject.serializer(), JsonObject(entries)))
				}
			}
		} catch (_: Exception) {
			// Keep changes usable in this session without overwriting an unreadable file.
			entries = merge(entries)
			storageError = true
		}
	}
}
