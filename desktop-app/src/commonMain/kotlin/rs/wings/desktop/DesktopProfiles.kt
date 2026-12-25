package rs.wings.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rs.wings.shared.model.Profile
import rs.wings.shared.model.ProfileList
import rs.wings.shared.model.ProfileListJson
import rs.wings.shared.model.ProfileType

private const val MAX_VALIDATION_ERROR_CHARS = 240
private const val DEFAULT_USER_AGENT = "Wings Desktop"

internal class ProfileValidationException(
	val detail: String,
) : IllegalStateException(detail)

internal data class LocalFileMetadata(
	val absolutePath: String,
	val name: String,
	val size: Long,
)

internal data class StagedSubscriptionFile(
	val folderPath: String,
	val filePath: String,
)

internal interface ProfileOperationHandle : AutoCloseable {
	suspend fun awaitSize(): Long

	suspend fun cancelAndWait()
}

internal interface DesktopProfileBackend {
	fun readIndex(directory: String): String?

	fun writeIndex(
		directory: String,
		content: String,
	)

	fun inspectFile(path: String): LocalFileMetadata

	fun fileSize(path: String): Long

	fun fileName(path: String): String

	fun prepareSubscriptionFile(
		directory: String,
		profileId: String,
	): StagedSubscriptionFile

	fun deleteDownload(
		directory: String,
		profileId: String,
		filePath: String,
	)

	fun cleanupStagedDownload(
		filePath: String,
		removeFolder: Boolean,
	)

	suspend fun startCheckProfile(
		filePath: String,
		tun: Boolean,
		remote: Boolean,
	): ProfileOperationHandle

	suspend fun startDownloadSubscription(
		filePath: String,
		url: String,
		userAgent: String,
		proxyUrl: String?,
		tun: Boolean,
	): ProfileOperationHandle
}

internal class ProfileStore(
	private val directory: String,
	legacy: String? = null,
	private val backend: DesktopProfileBackend,
) {
	private val migrated by lazy {
		legacy?.let { path ->
			Profile(name = backend.fileName(path), filePath = path, isActive = true, fileSize = backend.fileSize(path))
		}
	}

	fun load(): List<Profile> = backend.readIndex(directory)?.let(ProfileListJson::decode) ?: listOfNotNull(migrated)

	private fun save(profiles: List<Profile>): List<Profile> {
		backend.writeIndex(directory, ProfileListJson.encode(profiles))
		return profiles
	}

	suspend fun addLocal(
		path: String,
		tun: Boolean,
	): List<Profile> {
		val info = backend.inspectFile(path)
		val size = validate(info.absolutePath, tun, remote = false)
		val profiles = load()
		val existing = profiles.firstOrNull { it.type == ProfileType.LOCAL && it.filePath == info.absolutePath }
		val profile =
			existing?.copy(fileSize = size)
				?: Profile(name = info.name, filePath = info.absolutePath, fileSize = size)
		return save(ProfileList(profiles).add(profile, ProfileList.Import.ActivateAndPrepend))
	}

	suspend fun select(
		id: String,
		tun: Boolean,
	): List<Profile> {
		val profiles = load()
		val profile = profiles.single { it.id == id }
		val size = validate(profile.filePath, tun, profile.type == ProfileType.REMOTE)
		return save(ProfileList(profiles).activate(id, size))
	}

	suspend fun verify(
		id: String,
		tun: Boolean,
	): List<Profile> {
		val profiles = load()
		val profile = profiles.single { it.id == id }
		val size = validate(profile.filePath, tun, profile.type == ProfileType.REMOTE)
		return if (size != profile.fileSize) {
			save(checkNotNull(ProfileList(profiles).updateSize(id, size)))
		} else {
			profiles
		}
	}

	fun rename(
		id: String,
		name: String,
	): List<Profile> {
		val clean = sanitizeName(name)
		return save(checkNotNull(ProfileList(load()).rename(id, clean)))
	}

	fun updateSubscription(
		id: String,
		name: String,
		userAgent: String? = null,
		proxyUrl: String? = null,
	): List<Profile> {
		val cleanName = sanitizeName(name)
		val cleanUa = sanitizeUserAgent(userAgent)
		val cleanProxy = sanitizeProxyUrl(proxyUrl)
		return save(checkNotNull(ProfileList(load()).editSubscription(id, cleanName, cleanUa, cleanProxy)))
	}

	fun remove(id: String): List<Profile> {
		val removal = checkNotNull(ProfileList(load()).remove(id, activateFirst = false))
		val remaining = save(removal.remaining)
		if (removal.removed.type == ProfileType.REMOTE && removal.fileUnused) {
			backend.deleteDownload(directory, removal.removed.id, removal.removed.filePath)
		}
		return remaining
	}

	suspend fun subscribe(
		name: String,
		url: String,
		tun: Boolean,
		userAgent: String? = null,
		proxyUrl: String? = null,
	): List<Profile> {
		val cleanName = sanitizeName(name)
		val cleanUa = sanitizeUserAgent(userAgent)
		val cleanProxy = sanitizeProxyUrl(proxyUrl)
		val profile =
			Profile(
				name = cleanName,
				filePath = "",
				url = url.trim(),
				type = ProfileType.REMOTE,
				userAgent = cleanUa,
				proxyUrl = cleanProxy,
			)
		val next = ProfileList(load()).add(profile, ProfileList.Import.ActivateAndPrepend)
		return download(profile, next, tun)
	}

	suspend fun refresh(
		id: String,
		tun: Boolean,
	): List<Profile> {
		val profiles = load()
		return download(profiles.single { it.id == id && it.type == ProfileType.REMOTE }, profiles, tun)
	}

	private suspend fun download(
		profile: Profile,
		profiles: List<Profile>,
		tun: Boolean,
	): List<Profile> {
		val validatedUrl = validateSubscriptionUrl(checkNotNull(profile.url))
		val userAgent = sanitizeUserAgent(profile.userAgent) ?: DEFAULT_USER_AGENT
		val proxyUrl = sanitizeProxyUrl(profile.proxyUrl)
		val staged = backend.prepareSubscriptionFile(directory, profile.id)
		var handle: ProfileOperationHandle? = null
		val result =
			try {
				handle = backend.startDownloadSubscription(staged.filePath, validatedUrl, userAgent, proxyUrl, tun)
				val size = handle.awaitSize()
				save(checkNotNull(ProfileList(profiles).downloaded(profile.id, size, staged.filePath)))
			} catch (e: Throwable) {
				withContext(NonCancellable) {
					handle?.cancelAndWait()
					backend.cleanupStagedDownload(staged.filePath, removeFolder = profile.filePath.isEmpty())
				}
				throw e
			} finally {
				handle?.close()
			}
		if (profile.filePath.isNotEmpty() && !ProfileList(result).usesFile(profile.filePath)) {
			backend.deleteDownload(directory, profile.id, profile.filePath)
		}
		return result
	}

	private suspend fun validate(
		filePath: String,
		tun: Boolean,
		remote: Boolean,
	): Long {
		val handle = backend.startCheckProfile(filePath, tun, remote)
		return try {
			handle.awaitSize()
		} catch (e: Throwable) {
			withContext(NonCancellable) { handle.cancelAndWait() }
			throw e
		} finally {
			handle.close()
		}
	}
}

internal fun sanitizeName(name: String): String {
	val trimmed = name.trim()
	require(trimmed.isNotEmpty() && trimmed.length <= 128 && trimmed.none(Char::isISOControl))
	return trimmed
}

internal fun sanitizeUserAgent(userAgent: String?): String? {
	val trimmed = userAgent?.trim()?.takeIf(String::isNotEmpty) ?: return null
	require(trimmed.length <= 256 && trimmed.none(Char::isISOControl))
	return trimmed
}

internal fun validateSubscriptionUrl(url: String): String {
	val trimmed = url.trim()
	require(trimmed.isNotEmpty() && trimmed.none { it.isISOControl() || it.isWhitespace() })
	val schemeEnd = trimmed.indexOf("://")
	require(schemeEnd > 0)
	val scheme = trimmed.substring(0, schemeEnd).lowercase()
	require(scheme == "http" || scheme == "https")
	val remainder = trimmed.substring(schemeEnd + 3)
	val authority = remainder.substringBefore('/').substringBefore('?').substringBefore('#')
	require(authority.isNotEmpty() && '@' !in authority)
	val host =
		if (authority.startsWith('[')) {
			val close = authority.indexOf(']')
			require(close > 1)
			authority.substring(1, close)
		} else {
			authority.substringBefore(':')
		}
	require(host.isNotEmpty())
	return trimmed
}

internal fun sanitizeProxyUrl(proxyUrl: String?): String? {
	val trimmed = proxyUrl?.trim()?.takeIf(String::isNotEmpty) ?: return null
	require(trimmed.none { it.isISOControl() || it.isWhitespace() })
	val schemeEnd = trimmed.indexOf("://")
	require(schemeEnd > 0)
	val scheme = trimmed.substring(0, schemeEnd).lowercase()
	require(scheme in setOf("http", "socks", "socks5", "socks5h"))
	val remainder = trimmed.substring(schemeEnd + 3)
	require('?' !in remainder && '#' !in remainder && '@' !in remainder)
	val slash = remainder.indexOf('/')
	val authority =
		if (slash >= 0) {
			require(slash == remainder.lastIndex)
			remainder.substring(0, slash)
		} else {
			remainder
		}
	val host: String
	val portText: String
	if (authority.startsWith('[')) {
		val close = authority.indexOf(']')
		require(close > 1 && close + 1 < authority.length && authority[close + 1] == ':')
		host = authority.substring(1, close)
		portText = authority.substring(close + 2)
	} else {
		val colon = authority.lastIndexOf(':')
		require(colon > 0 && authority.indexOf(':') == colon)
		host = authority.substring(0, colon)
		portText = authority.substring(colon + 1)
	}
	require(host.isNotEmpty() && portText.isNotEmpty() && portText.all(Char::isDigit))
	val port = portText.toIntOrNull()
	require(port != null && port in 1..65535)
	return trimmed
}

private val webAddress = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

internal fun String.hideUrls(): String = replace(webAddress, "…")

internal fun extractValidationDetail(stderr: String): String? {
	val line =
		stderr
			.lineSequence()
			.map { it.trim() }
			.firstOrNull { it.isNotEmpty() }
			?.removePrefix("Error:")
			?.trim()
			?.replace(Regex("\\s+"), " ")
			?.hideUrls()
			?.take(MAX_VALIDATION_ERROR_CHARS)
	return line?.takeIf { it.isNotEmpty() }
}

internal class DesktopProfiles(
	private val scope: CoroutineScope,
	private val store: ProfileStore,
) {
	var items by mutableStateOf(emptyList<Profile>())
		private set
	val selected get() = ProfileList(items).active
	var busy by mutableStateOf(false)
		private set
	private var failure by mutableStateOf<Pair<String, String?>?>(null)
	private var verifiedName by mutableStateOf<String?>(null)
	val error get() = failure?.let { (key, detail) -> listOfNotNull(label(key), detail).joinToString("\n") }
	val notice get() = verifiedName?.let { "${label("profileValid")}  ·  $it" }

	init {
		change("profileReadFailed") { load() }
	}

	fun clearError() {
		failure = null
	}

	fun clearNotice() {
		verifiedName = null
	}

	fun verify(
		profile: Profile,
		tun: Boolean,
	) {
		change("invalidProfile", verifiedProfile = profile.name.hideUrls()) {
			verify(profile.id, tun)
		}
	}

	fun change(
		message: String = "invalidProfile",
		verifiedProfile: String? = null,
		operation: suspend ProfileStore.() -> List<Profile>,
	) {
		if (busy) return
		busy = true
		failure = null
		verifiedName = null
		scope.launch {
			try {
				items = withContext(ioDispatcher) { store.operation() }
				verifiedName = verifiedProfile
			} catch (e: CancellationException) {
				throw e
			} catch (e: ProfileValidationException) {
				failure = message to e.detail
			} catch (_: Exception) {
				// Transport exceptions may contain the complete subscription URL.
				failure = message to null
			} finally {
				busy = false
			}
		}
	}
}
