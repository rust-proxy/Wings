package rs.wings.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64

@Serializable
internal data class TunStatus(
	val installed: Boolean,
	val id: String? = null,
	val pid: Long? = null,
	val name: String? = null,
	val error: String? = null,
	val supportsOverview: Boolean = false,
	val supportsConnections: Boolean = false,
)

internal class TunService(
	private val core: File,
) {
	private suspend fun process(
		command: List<String>,
		timeoutMs: Long = 50_000,
	): String =
		withContext(Dispatchers.IO) {
			val proc = ProcessBuilder(command).redirectErrorStream(true).start()
			try {
				withTimeoutOrNull(timeoutMs) {
					coroutineScope {
						val output = async(Dispatchers.IO) { proc.inputStream.bufferedReader().use { it.readText() } }
						try {
							proc.outputStream.close()
							proc.onExit().await()
							val text = output.await().trim()
							if (proc.exitValue() != 0) throw IOException(text.take(1200).ifBlank { label("serviceFailure") })
							text
						} finally {
							if (proc.isAlive) proc.destroyForcibly()
						}
					}
				} ?: throw IOException(label("serviceTimeout"))
			} finally {
				if (proc.isAlive) proc.destroyForcibly()
			}
		}

	private suspend fun request(
		op: String,
		args: Map<String, String> = emptyMap(),
	): JsonElement =
		withContext(Dispatchers.IO) {
			val request =
				buildJsonObject {
					put("op", op)
					args.forEach { (key, value) -> put(key, value) }
				}
			val reply = json.parseToJsonElement(DesktopController.requestTun(request.toString())).jsonObject
			reply["error"]?.let { throw IOException(it.jsonPrimitive.content) }
			reply.getValue("ok")
		}

	suspend fun status(): TunStatus = json.decodeFromJsonElement(request("status"))

	suspend fun stop(id: String) {
		request("stop", mapOf("id" to id))
	}

	suspend fun start(
		file: File,
		name: String,
	): TunStatus {
		val profile =
			withContext(Dispatchers.IO) {
				file.inputStream().use {
					val bytes = it.readNBytes(2 * 1024 * 1024 + 1)
					require(bytes.size <= 2 * 1024 * 1024) { label("profileSize") }
					bytes.decodeToString(throwOnInvalidSequence = true)
				}
			}
		return json.decodeFromJsonElement(request("start", mapOf("profile" to profile, "name" to name)))
	}

	suspend fun manage(install: Boolean) {
		val action = if (install) "install" else "uninstall"
		val os = System.getProperty("os.name")
		val windows = os.startsWith("Windows")
		val resource = if (windows) "/service/manage-windows.ps1" else "/service/manage-unix.sh"
		val script = checkNotNull(javaClass.getResource(resource)).readText()
		val command =
			if (windows) {
				if (install) {
					val packaged = File(System.getenv("ProgramFiles"), "Wings/app/resources/wings-desktop-core.exe")
					require(core.canonicalFile == packaged.canonicalFile) { label("msiRequired") }
				}
				val system = File(System.getenv("SystemRoot"), "System32")
				val ps = File(system, "WindowsPowerShell/v1.0/powershell.exe").absolutePath
				val sid =
					Regex("S-1-[0-9-]+").find(process(listOf(File(system, "whoami.exe").absolutePath, "/user", "/fo", "csv", "/nh")))?.value
						?: error(label("serviceFailure"))

				fun encoded(text: String) = Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_16LE))
				val elevated = encoded("& {\n$script\n} '$action' '$sid'")
				val launch =
					"try { exit (Start-Process -FilePath ([Diagnostics.Process]::GetCurrentProcess().MainModule.FileName) " +
						"-ArgumentList '-NoProfile -NonInteractive -EncodedCommand $elevated' " +
						"-Verb RunAs -WindowStyle Hidden -Wait -PassThru).ExitCode } catch { Write-Error \$_; exit 1 }"
				listOf(ps, "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded(launch))
			} else {
				val uid = process(listOf("/usr/bin/id", "-u"))
				val digest =
					withContext(Dispatchers.IO) {
						val hash = MessageDigest.getInstance("SHA-256")
						core.inputStream().use { stream ->
							val buf = ByteArray(64 * 1024)
							var length = stream.read(buf)
							while (length >= 0) {
								hash.update(buf, 0, length)
								length = stream.read(buf)
							}
						}
						java.util.HexFormat
							.of()
							.formatHex(hash.digest())
					}
				val args = listOf("/bin/sh", "-c", script, "wings-tun", action, uid, core.absolutePath, digest)
				if (os.startsWith("Mac")) {
					val authorize =
						"""
						on run argv
							set cmd to ""
							repeat with a in argv
								set cmd to cmd & " " & quoted form of a
							end repeat
							do shell script cmd with administrator privileges
						end run
						""".trimIndent()
					listOf("/usr/bin/osascript", "-e", authorize, "--") + args
				} else {
					listOf("/usr/bin/pkexec") + args
				}
			}
		process(command, timeoutMs = 180_000)
	}
}
