package rs.wings.desktop

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import uniffi.wings_controller.DesktopCoreHandle
import uniffi.wings_controller.DesktopException
import java.io.File

internal class DesktopCore(
	private val executable: File,
) : DesktopCoreRunner {
	init {
		DesktopNativeLibrary.ensureLoaded()
	}

	override suspend fun run(
		profilePath: String,
		onReady: (DesktopControllerApi) -> Unit,
	) {
		val handle =
			try {
				DesktopCoreHandle.start(executable.absolutePath, profilePath)
			} catch (e: DesktopException) {
				throw e.toIoException()
			}
		try {
			val info = handle.sessionInfo()
			val session = SessionInfo(info.port, info.secret, info.endpoints)
			DesktopController(session).use { controller ->
				onReady(controller)
				try {
					handle.waitExit()
				} catch (e: DesktopException) {
					throw e.toIoException()
				}
			}
		} finally {
			withContext(NonCancellable) {
				handle.stop()
				handle.close()
			}
		}
	}

	suspend fun run(
		profile: File,
		onReady: (DesktopControllerApi) -> Unit,
	) = run(profile.absolutePath, onReady)

	companion object {
		fun bundled(): DesktopCore = DesktopCore(bundledFile())

		fun bundledFile(): File {
			val name = if (System.getProperty("os.name").startsWith("Windows")) "wings-desktop-core.exe" else "wings-desktop-core"
			val resources = checkNotNull(System.getProperty("compose.application.resources.dir")) { label("missingCore") }
			return File(resources, name)
		}
	}
}
