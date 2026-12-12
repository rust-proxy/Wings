package rs.wings.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import rs.wings.android.model.Profile
import rs.wings.android.model.ProfileListJson
import rs.wings.android.model.ProfileType
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

private const val MAX_DOWNLOAD = 8 * 1024 * 1024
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
		return save(listOf(profile.copy(isActive = true)) + profiles.filterNot { it.id == profile.id }.map { it.copy(isActive = false) })
	}

	fun select(
		id: String,
		tun: Boolean,
	): List<Profile> {
		val profiles = load()
		val profile = profiles.single { it.id == id }
		val file = File(profile.filePath)
		validate(file, tun, profile.type == ProfileType.REMOTE)
		return save(
			profiles.map {
				if (it.id == id) {
					it.copy(isActive = true, fileSize = file.length())
				} else {
					it.copy(isActive = false)
				}
			},
		)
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
			save(profiles.map { if (it.id == id) it.copy(fileSize = size) else it })
		} else {
			profiles
		}
	}

	fun rename(
		id: String,
		name: String,
	): List<Profile> {
		val clean = sanitizeName(name)
		val profiles = load()
		val updated = profiles.single { it.id == id }.copy(name = clean)
		return save(profiles.map { if (it.id == id) updated else it })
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
		val profiles = load()
		val profile = profiles.single { it.id == id && it.type == ProfileType.REMOTE }
		val updated = profile.copy(name = cleanName, userAgent = cleanUa, proxyUrl = cleanProxy)
		return save(profiles.map { if (it.id == id) updated else it })
	}

	fun remove(id: String): List<Profile> {
		val profiles = load()
		val removed = profiles.single { it.id == id }
		val remaining = save(profiles.filterNot { it.id == id })
		if (removed.type == ProfileType.REMOTE) deleteDownload(removed)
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
				isActive = true,
				userAgent = cleanUa,
				proxyUrl = cleanProxy,
			)
		return download(profile, load().map { it.copy(isActive = false) }, tun)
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
		val proxy = parseProxy(profile.proxyUrl)
		val userAgent = sanitizeUserAgent(profile.userAgent) ?: DEFAULT_USER_AGENT
		ensureDirectory()
		val folder = downloadFolder(profile)
		Files.createDirectories(folder.toPath())
		val file = Files.createTempFile(folder.toPath(), "download-", ".yaml").toFile()
		val result =
			try {
				val connection =
					(if (proxy != null) uri.toURL().openConnection(proxy) else uri.toURL().openConnection()) as HttpURLConnection
				try {
					connection.connectTimeout = 10_000
					connection.readTimeout = 15_000
					connection.setRequestProperty("User-Agent", userAgent)
					check(connection.responseCode == 200)
					val data = connection.inputStream.use { it.readNBytes(MAX_DOWNLOAD + 1) }
					require(data.size in 1..MAX_DOWNLOAD)
					require(connection.contentLengthLong < 0 || connection.contentLengthLong == data.size.toLong())
					file.writeBytes(data)
				} finally {
					connection.disconnect()
				}
				validate(file, tun, remote = true)
				val updated = profile.copy(filePath = file.absolutePath, fileSize = file.length(), lastUpdated = System.currentTimeMillis())
				val next = if (profile.filePath.isEmpty()) listOf(updated) + profiles else profiles.map { if (it.id == profile.id) updated else it }
				save(next)
			} catch (e: Exception) {
				file.delete()
				folder.delete()
				throw e
			}
		if (profile.filePath.isNotEmpty()) deleteDownload(profile)
		return result
	}

	private fun validate(
		file: File,
		tun: Boolean,
		remote: Boolean,
	) {
		if (!file.isFile) throw ProfileValidationException(label("missingProfile"))
		val args = mutableListOf(DesktopCore.bundledFile().absolutePath, "--check-profile", file.absolutePath, if (tun) "tun" else "manual")
		if (remote) args += "remote"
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
			val completed = process.waitFor(15, TimeUnit.SECONDS)
			if (!completed) {
				process.destroyForcibly()
				throw IllegalStateException(label("invalidProfile"))
			}
			reader.join(1000)
			if (process.exitValue() != 0) {
				val detail = extractValidationDetail(stderrBytes.decodeToString())
				if (detail != null) {
					throw ProfileValidationException(detail)
				}
				throw IllegalStateException(label("invalidProfile"))
			}
		} finally {
			if (process.isAlive) process.destroyForcibly()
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
	parseProxy(trimmed)
	return trimmed
}

internal fun parseProxy(proxyUrl: String?): Proxy? {
	val trimmed = proxyUrl?.trim()?.takeIf(String::isNotEmpty) ?: return null
	require(trimmed.none(Char::isISOControl))
	val uri = URI(trimmed)
	require(uri.host != null && uri.port in 1..65535 && uri.userInfo == null)
	require(uri.path.orEmpty() in listOf("", "/") && uri.query == null && uri.fragment == null)
	val type =
		when (uri.scheme?.lowercase()) {
			"http" -> Proxy.Type.HTTP
			"socks", "socks5", "socks5h" -> Proxy.Type.SOCKS
			else -> throw IllegalArgumentException("Unsupported proxy scheme")
		}
	return Proxy(type, InetSocketAddress.createUnresolved(uri.host, uri.port))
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
	val selected get() = items.firstOrNull { it.isActive }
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
