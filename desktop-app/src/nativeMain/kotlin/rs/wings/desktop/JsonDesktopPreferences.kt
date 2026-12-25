package rs.wings.desktop

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

internal class JsonDesktopPreferences(
	private val filePath: String,
) : DesktopPreferences {
	private val storeJson = Json { prettyPrint = true }
	private val entries = mutableMapOf<String, JsonPrimitive>()

	init {
		load()
	}

	private fun load() {
		val content = readTextFile(filePath) ?: return
		val parsed = runCatching { json.parseToJsonElement(content) as? JsonObject }.getOrNull() ?: return
		parsed.forEach { (key, value) ->
			if (value is JsonPrimitive) {
				entries[key] = value
			}
		}
	}

	private fun persist() {
		try {
			writeTextFileAtomic(filePath, storeJson.encodeToString(JsonObject.serializer(), JsonObject(entries.toMap())))
		} catch (_: Exception) {
		}
	}

	override fun getString(
		key: String,
		default: String,
	): String = entries[key]?.takeIf { it.isString }?.content ?: default

	override fun getStringOrNull(key: String): String? = entries[key]?.takeIf { it.isString }?.content

	override fun putString(
		key: String,
		value: String,
	) {
		entries[key] = JsonPrimitive(value)
		persist()
	}

	override fun getInt(
		key: String,
		default: Int,
	): Int = entries[key]?.intOrNull ?: default

	override fun putInt(
		key: String,
		value: Int,
	) {
		entries[key] = JsonPrimitive(value)
		persist()
	}

	override fun getBoolean(
		key: String,
		default: Boolean,
	): Boolean = entries[key]?.booleanOrNull ?: default

	override fun putBoolean(
		key: String,
		value: Boolean,
	) {
		entries[key] = JsonPrimitive(value)
		persist()
	}
}
