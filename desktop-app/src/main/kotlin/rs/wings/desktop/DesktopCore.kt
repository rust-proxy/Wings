package rs.wings.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class DesktopCore(
	private val executable: File,
) {
	suspend fun run(
		profile: File,
		onReady: (DesktopController) -> Unit,
	): Unit =
		coroutineScope {
			val file = profile.absoluteFile
			require(file.isFile) { "${label("missingProfile")}: $file" }
			val process = ProcessBuilder(executable.absolutePath, file.absolutePath).directory(file.parentFile).start()
			try {
				val errors =
					async(Dispatchers.IO) {
						process.errorStream.bufferedReader().useLines { lines ->
							val tail = ArrayDeque<String>()
							lines.forEach {
								if (tail.size == 6) tail.removeFirst()
								tail.addLast(it.take(500))
							}
							tail.joinToString("\n")
						}
					}
				val handshake =
					async(Dispatchers.IO) {
						process.inputStream.bufferedReader().readLine()
					}
				val line =
					withTimeoutOrNull(60_000) {
						handshake.await() ?: throw IOException(errors.await().ifBlank { label("startupExit") })
					} ?: throw IOException(label("startupTimeout"))
				val session = json.decodeFromString<SessionInfo>(line)
				DesktopController(session).use { controller ->
					val ready =
						withTimeoutOrNull(60_000) {
							while (process.isAlive) {
								try {
									controller.checkReady()
									return@withTimeoutOrNull true
								} catch (_: IOException) {
									delay(100)
								}
							}
							false
						}
					if (ready == null) throw IOException(label("startupTimeout"))
					if (ready) {
						onReady(controller)
						process.onExit().await()
					}
					throw IOException(errors.await().ifBlank { "${label("coreExit")} ${process.exitValue()}" })
				}
			} finally {
				withContext(NonCancellable + Dispatchers.IO) {
					try {
						process.outputStream.close()
					} finally {
						if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly().waitFor()
						process.inputStream.close()
						process.errorStream.close()
					}
				}
			}
		}

	companion object {
		fun bundled(): DesktopCore = DesktopCore(bundledFile())

		fun bundledFile(): File {
			val name = if (System.getProperty("os.name").startsWith("Windows")) "wings-desktop-core.exe" else "wings-desktop-core"
			val resources = checkNotNull(System.getProperty("compose.application.resources.dir")) { label("missingCore") }
			return File(resources, name)
		}
	}
}
