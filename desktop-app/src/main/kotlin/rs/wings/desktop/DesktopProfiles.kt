package rs.wings.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import rs.wings.shared.model.Profile
import rs.wings.shared.model.ProfileList
import rs.wings.shared.model.ProfileListJson
import rs.wings.shared.model.ProfileType
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

private const val MAX_VALIDATION_ERROR_BYTES = 4096
private const val MAX_VALIDATION_ERROR_CHARS = 240
private const val DEFAULT_USER_AGENT = "Wings Desktop"

internal class ProfileValidationException(
	val detail: String,
) : IllegalStateException(detail)

internal class ProfileStore(
	private val directory: File,
	legacy: String? = null,
) {
	private val index = directory.resolve("profiles.json")
	private val migrated by lazy {
		legacy?.let { File(it) }?.let { Profile(name = it.name, filePath = it.path, isActive = true, fileSize = it.length()) }
	}

	fun load(): List<Profile> =
		if (index.exists()) {
			ProfileListJson.decode(index.readText())
		} else {
			listOfNotNull(migrated)
		}

	private fun save(profiles: List<Profile>): List<Profile> {
		ensureDirectory()
		val temp = Files.createTempFile(directory.toPath(), "profiles-", ".tmp")
		try {
			Files.writeString(temp, ProfileListJson.encode(profiles))
			Files.move(temp, index.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
		} finally {
			Files.deleteIfExists(temp)
		}
		return profiles
	}

	private fun ensureDirectory() {
		val path = directory.toPath()
		if ("posix" in path.fileSystem.supportedFileAttributeViews()) {
			Files.createDirectories(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
		} else {
			Files.createDirectories(path)
		}
	}

	fun addLocal(
		file: File,
		tun: Boolean,
	): List<Profile> {
		val absolute = file.absoluteFile
		validate(absolute, tun, remote = false)
		val profiles = load()
		val existing = profiles.firstOrNull { it.type == ProfileType.LOCAL && File(it.filePath) == absolute }
		val profile =
			existing?.copy(fileSize = absolute.length())
				?: Profile(name = absolute.name, filePath = absolute.absolutePath, fileSize = absolute.length())
		return save(ProfileList(profiles).add(profile, ProfileList.Import.ActivateAndPrepend))
	}

	fun select(
		id: String,
		tun: Boolean,
	): List<Profile> {
		val profiles = load()
		val profile = profiles.single { it.id == id }
		val file = File(profile.filePath)
		validate(file, tun, profile.type == ProfileType.REMOTE)
		return save(ProfileList(profiles).activate(id, file.length()))
	}

	fun verify(
		id: String,
		tun: Boolean,
	): List<Profile> {
		val profiles = load()
		val profile = profiles.single { it.id == id }
		val file = File(profile.filePath)
		validate(file, tun, profile.type == ProfileType.REMOTE)
		val size = file.length()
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
		if (removal.removed.type == ProfileType.REMOTE && removal.fileUnused) deleteDownload(removal.removed)
		return remaining
	}

	private fun deleteDownload(profile: Profile) {
		val file = File(profile.filePath)
		val folder = downloadFolder(profile)
		if (file.parentFile == folder && file.name.startsWith("download-") && file.extension == "yaml") {
			file.delete()
			file.parentFile.delete()
		}
	}

	fun subscribe(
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

	fun refresh(
		id: String,
		tun: Boolean,
	): List<Profile> {
		val profiles = load()
		return download(profiles.single { it.id == id && it.type == ProfileType.REMOTE }, profiles, tun)
	}

	private fun downloadFolder(profile: Profile): File {
		require(
			java.util.UUID
				.fromString(profile.id)
				.toString() == profile.id,
		)
		val folder = directory.resolve(profile.id)
		require(!Files.isSymbolicLink(folder.toPath()))
		return folder
	}

	private fun download(
		profile: Profile,
		profiles: List<Profile>,
		tun: Boolean,
	): List<Profile> {
		val uri = URI(checkNotNull(profile.url))
		require(uri.scheme in listOf("https", "http") && uri.host != null && uri.userInfo == null)
		val request =
			buildJsonObject {
				put("url", uri.toString())
				put("userAgent", sanitizeUserAgent(profile.userAgent) ?: DEFAULT_USER_AGENT)
				put("proxyUrl", sanitizeProxyUrl(profile.proxyUrl))
			}
		ensureDirectory()
		val folder = downloadFolder(profile)
		Files.createDirectories(folder.toPath())
		val file = Files.createTempFile(folder.toPath(), "download-", ".yaml").toFile()
		val result =
			try {
				validate(file, tun, remote = true, download = request)
				save(checkNotNull(ProfileList(profiles).downloaded(profile.id, file.length(), file.absolutePath)))
			} catch (e: Exception) {
				file.deleteAfterExit()
				if (profile.filePath.isEmpty()) folder.deleteAfterExit()
				throw e
			}
		if (profile.filePath.isNotEmpty() && !ProfileList(result).usesFile(profile.filePath)) deleteDownload(profile)
		return result
	}

	private fun File.deleteAfterExit() {
		// Windows may briefly retain the killed child's working directory after onExit.
		repeat(5) {
			if (delete() || !exists()) return
			Thread.sleep(10)
		}
		delete()
	}

	private fun validate(
		file: File,
		tun: Boolean,
		remote: Boolean,
		download: JsonObject? = null,
	) {
		if (!file.isFile) throw ProfileValidationException(label("missingProfile"))
		val command = if (download == null) "--check-profile" else "--download-subscription"
		val args = mutableListOf(DesktopCore.bundledFile().absolutePath, command, file.absolutePath, if (tun) "tun" else "manual")
		if (remote && download == null) args += "remote"
		val process =
			ProcessBuilder(args)
				.directory(file.parentFile)
				.redirectOutput(ProcessBuilder.Redirect.DISCARD)
				.redirectError(ProcessBuilder.Redirect.PIPE)
				.start()
		var stderrBytes = ByteArray(0)
		val reader =
			Thread {
				stderrBytes =
					try {
						process.errorStream.use { it.readNBytes(MAX_VALIDATION_ERROR_BYTES) }
					} catch (_: Exception) {
						ByteArray(0)
					}
			}.apply {
				isDaemon = true
				start()
			}
		try {
			// Subscription URLs and download options must never appear in the command line.
			process.outputStream.bufferedWriter(Charsets.UTF_8).use {
				if (download != null) it.write("$download\n")
			}
			val timeout = if (download == null) 15L else 60L
			check(process.waitFor(timeout, TimeUnit.SECONDS)) { label("invalidProfile") }
			reader.join(1000)
			if (process.exitValue() != 0) {
				val detail = extractValidationDetail(stderrBytes.decodeToString())
				if (detail != null) {
					throw ProfileValidationException(detail)
				}
				throw IllegalStateException(label("invalidProfile"))
			}
		} finally {
			// Wait for a cancelled download to release its file before the caller removes it.
			if (process.isAlive) process.destroyForcibly().onExit().join()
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

internal fun sanitizeProxyUrl(proxyUrl: String?): String? {
	val trimmed = proxyUrl?.trim()?.takeIf(String::isNotEmpty) ?: return null
	require(trimmed.none(Char::isISOControl))
	val uri = URI(trimmed)
	require(uri.host != null && uri.port in 1..65535 && uri.userInfo == null)
	require(uri.path.orEmpty() in listOf("", "/") && uri.query == null && uri.fragment == null)
	require(uri.scheme?.lowercase() in listOf("http", "socks", "socks5", "socks5h"))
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
		operation: ProfileStore.() -> List<Profile>,
	) {
		if (busy) return
		busy = true
		failure = null
		verifiedName = null
		scope.launch {
			try {
				items = runInterruptible(Dispatchers.IO) { store.operation() }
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
