package rs.wings.desktop

import kotlinx.coroutines.CoroutineScope
import uniffi.wings_controller.DesktopException
import uniffi.wings_controller.DesktopProfileTask
import uniffi.wings_controller.desktopCleanupStagedDownload
import uniffi.wings_controller.desktopDeleteDownload
import uniffi.wings_controller.desktopFileSize
import uniffi.wings_controller.desktopInspectFile
import uniffi.wings_controller.desktopPrepareSubscriptionFile
import uniffi.wings_controller.desktopReadProfileIndex
import uniffi.wings_controller.desktopWriteProfileIndex
import java.io.File

internal class RustProfileBackend(
	private val executable: () -> File = DesktopCore::bundledFile,
) : DesktopProfileBackend {
	init {
		DesktopNativeLibrary.ensureLoaded()
	}

	override fun readIndex(directory: String): String? =
		try {
			desktopReadProfileIndex(directory)
		} catch (e: DesktopException) {
			throw e.toProfileException()
		}

	override fun writeIndex(
		directory: String,
		content: String,
	) {
		try {
			desktopWriteProfileIndex(directory, content)
		} catch (e: DesktopException) {
			throw e.toProfileException()
		}
	}

	override fun inspectFile(path: String): LocalFileMetadata =
		try {
			val info = desktopInspectFile(path)
			LocalFileMetadata(info.absolutePath, info.name, info.size.toLong())
		} catch (e: DesktopException) {
			throw e.toProfileException()
		}

	override fun fileSize(path: String): Long = desktopFileSize(path).toLong()

	override fun fileName(path: String): String = File(path).name

	override fun prepareSubscriptionFile(
		directory: String,
		profileId: String,
	): StagedSubscriptionFile =
		try {
			val staged = desktopPrepareSubscriptionFile(directory, profileId)
			StagedSubscriptionFile(staged.folderPath, staged.filePath)
		} catch (e: DesktopException) {
			throw e.toProfileException()
		}

	override fun deleteDownload(
		directory: String,
		profileId: String,
		filePath: String,
	) {
		try {
			desktopDeleteDownload(directory, profileId, filePath)
		} catch (e: DesktopException) {
			throw e.toProfileException()
		}
	}

	override fun cleanupStagedDownload(
		filePath: String,
		removeFolder: Boolean,
	) = desktopCleanupStagedDownload(filePath, removeFolder)

	override suspend fun startCheckProfile(
		filePath: String,
		tun: Boolean,
		remote: Boolean,
	): ProfileOperationHandle =
		try {
			RustProfileOperationHandle(DesktopProfileTask.checkProfile(executable().absolutePath, filePath, tun, remote))
		} catch (e: DesktopException) {
			throw e.toProfileException()
		}

	override suspend fun startDownloadSubscription(
		filePath: String,
		url: String,
		userAgent: String,
		proxyUrl: String?,
		tun: Boolean,
	): ProfileOperationHandle =
		try {
			RustProfileOperationHandle(
				DesktopProfileTask.downloadSubscription(executable().absolutePath, filePath, url, userAgent, proxyUrl, tun),
			)
		} catch (e: DesktopException) {
			throw e.toProfileException()
		}
}

private class RustProfileOperationHandle(
	private val task: DesktopProfileTask,
) : ProfileOperationHandle {
	override suspend fun awaitSize(): Long =
		try {
			task.awaitResult().toLong()
		} catch (e: DesktopException) {
			throw e.toProfileException()
		}

	override suspend fun cancelAndWait() = task.cancelAndWait()

	override fun close() = task.close()
}

internal fun DesktopSession(scope: CoroutineScope): DesktopSession =
	DesktopSession(scope, DesktopCore.bundled(), TunService(DesktopCore.bundledFile()))

internal fun ProfileStore(
	directory: File,
	legacy: String? = null,
): ProfileStore = ProfileStore(directory.absolutePath, legacy, RustProfileBackend())
