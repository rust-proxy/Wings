package rs.wings.shared.model

import kotlin.time.Clock

/** Pure list changes. The host persists the result before publishing it or deleting old files. */
class ProfileList(
	private val entries: List<Profile>,
) {
	enum class Import { Append, ActivateFirst, ActivateAndPrepend }

	data class Removal(
		val removed: Profile,
		val remaining: List<Profile>,
		val activated: Profile?,
	) {
		val fileUnused get() = !ProfileList(remaining).usesFile(removed.filePath)
	}

	val active get() = entries.firstOrNull { it.isActive }

	/** A local import can still reference a subscription's previous file. */
	fun usesFile(path: String): Boolean = entries.any { it.filePath == path }

	fun add(
		profile: Profile,
		policy: Import,
	): List<Profile> =
		when (policy) {
			Import.Append, Import.ActivateFirst -> entries + profile.copy(isActive = entries.isEmpty() && policy == Import.ActivateFirst)
			Import.ActivateAndPrepend -> {
				val rest = entries.filterNot { it.id == profile.id }.map { if (it.isActive) it.copy(isActive = false) else it }
				listOf(profile.copy(isActive = true)) + rest
			}
		}

	fun activate(
		id: String,
		fileSize: Long? = null,
	): List<Profile> {
		val selected = entries.single { it.id == id }
		return entries.map {
			when {
				it.id == id -> selected.copy(isActive = true, fileSize = fileSize ?: selected.fileSize)
				it.isActive -> it.copy(isActive = false)
				else -> it
			}
		}
	}

	fun remove(
		id: String,
		activateFirst: Boolean,
	): Removal? {
		val removed = entries.singleOrNull { it.id == id } ?: return null
		val remaining = entries.filterNot { it.id == id }
		if (!activateFirst || !removed.isActive || remaining.isEmpty()) return Removal(removed, remaining, null)
		val next = ProfileList(remaining).activate(remaining.first().id)
		return Removal(removed, next, next.first())
	}

	fun rename(
		id: String,
		name: String,
	): List<Profile>? = update(id) { it.copy(name = name) }

	fun updateSize(
		id: String,
		fileSize: Long,
	): List<Profile>? = update(id) { it.copy(fileSize = fileSize) }

	fun editSubscription(
		id: String,
		name: String,
		userAgent: String?,
		proxyUrl: String?,
	): List<Profile>? =
		update(id) {
			require(it.type == ProfileType.REMOTE)
			it.copy(name = name, userAgent = userAgent, proxyUrl = proxyUrl)
		}

	/** Merge against the current entry so an in-flight download cannot undo a rename or a deletion. */
	fun downloaded(
		id: String,
		fileSize: Long,
		filePath: String? = null,
		updatedAt: Long = Clock.System.now().toEpochMilliseconds(),
	): List<Profile>? =
		update(id) {
			require(it.type == ProfileType.REMOTE)
			it.copy(filePath = filePath ?: it.filePath, fileSize = fileSize, lastUpdated = updatedAt)
		}

	private inline fun update(
		id: String,
		transform: (Profile) -> Profile,
	): List<Profile>? {
		val current = entries.singleOrNull { it.id == id } ?: return null
		val replacement = transform(current)
		return entries.map { if (it.id == id) replacement else it }
	}
}
