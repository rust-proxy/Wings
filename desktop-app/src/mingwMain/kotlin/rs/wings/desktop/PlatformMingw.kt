@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package rs.wings.desktop

import androidx.compose.ui.graphics.Color
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix._wfopen
import platform.posix.fclose
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.fwrite
import platform.posix.getenv
import platform.posix.memset
import platform.windows.CREATE_NO_WINDOW
import platform.windows.CloseHandle
import platform.windows.CreateDirectoryW
import platform.windows.CreateFileW
import platform.windows.CreatePipe
import platform.windows.CreateProcessW
import platform.windows.DWORDVar
import platform.windows.DeleteFileW
import platform.windows.DwmGetColorizationColor
import platform.windows.FILETIME
import platform.windows.FILE_ATTRIBUTE_NORMAL
import platform.windows.FILE_SHARE_READ
import platform.windows.FILE_SHARE_WRITE
import platform.windows.FileTimeToLocalFileTime
import platform.windows.FileTimeToSystemTime
import platform.windows.GENERIC_WRITE
import platform.windows.GetEnvironmentVariableW
import platform.windows.GetFileAttributesW
import platform.windows.GetModuleFileNameW
import platform.windows.HANDLE
import platform.windows.HANDLEVar
import platform.windows.HANDLE_FLAG_INHERIT
import platform.windows.INVALID_FILE_ATTRIBUTES
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.LOCKFILE_EXCLUSIVE_LOCK
import platform.windows.LockFileEx
import platform.windows.MOVEFILE_REPLACE_EXISTING
import platform.windows.MoveFileExW
import platform.windows.OPEN_ALWAYS
import platform.windows.OVERLAPPED
import platform.windows.PROCESS_INFORMATION
import platform.windows.ReadFile
import platform.windows.SECURITY_ATTRIBUTES
import platform.windows.STARTF_USESTDHANDLES
import platform.windows.STARTUPINFOW
import platform.windows.SYSTEMTIME
import platform.windows.SetHandleInformation
import platform.windows.TRUE
import platform.windows.TerminateProcess
import platform.windows.WAIT_TIMEOUT
import platform.windows.WaitForSingleObject
import platform.windows.WriteFile

internal actual val windowHitTest: WindowHitTest? = null

private const val WINDOWS_EPOCH_DIFF_MS = 11644473600000L

internal actual fun formatLocalTimestamp(epochMillis: Long): String =
	memScoped {
		val ticks = (epochMillis + WINDOWS_EPOCH_DIFF_MS) * 10_000L
		val utc = alloc<FILETIME>()
		utc.dwLowDateTime = (ticks and 0xFFFF_FFFFL).toUInt()
		utc.dwHighDateTime = ((ticks ushr 32) and 0xFFFF_FFFFL).toUInt()
		val local = alloc<FILETIME>()
		val sys = alloc<SYSTEMTIME>()
		if (FileTimeToLocalFileTime(utc.ptr, local.ptr) == 0 || FileTimeToSystemTime(local.ptr, sys.ptr) == 0) {
			return@memScoped epochMillis.toString()
		}
		"${sys.wYear.toInt().pad4()}-${sys.wMonth.toInt().pad2()}-${sys.wDay.toInt().pad2()} " +
			"${sys.wHour.toInt().pad2()}:${sys.wMinute.toInt().pad2()}:${sys.wSecond.toInt().pad2()}"
	}

private fun Int.pad2(): String = toString().padStart(2, '0')

private fun Int.pad4(): String = toString().padStart(4, '0')

internal actual fun envVar(name: String): String? = getenv(name)?.toKString()

internal actual fun userHomeDirectory(): String {
	val size = GetEnvironmentVariableW("USERPROFILE", null, 0u)
	if (size > 1u) {
		val buf = UShortArray(size.toInt())
		val len = buf.usePinned { GetEnvironmentVariableW("USERPROFILE", it.addressOf(0), size) }
		if (len in 1u until size) return buf.toKStringFromUtf16(len.toInt())
	}
	return envVar("HOME")?.takeIf { it.isNotBlank() } ?: "."
}

internal actual fun currentExecutablePath(): String? {
	val buf = UShortArray(4096)
	val len =
		buf.usePinned { pinned ->
			GetModuleFileNameW(null, pinned.addressOf(0), buf.size.toUInt()).toInt()
		}
	return if (len > 0) buf.toKStringFromUtf16(len) else null
}

private fun UShortArray.toKStringFromUtf16(length: Int): String = CharArray(length) { this[it].toInt().toChar() }.concatToString()

internal actual fun nativeCoreExecutableName(): String = "wings-desktop-core.exe"

internal actual fun pathSeparator(): Char = '\\'

internal actual fun isFilePresent(path: String): Boolean = GetFileAttributesW(path) != INVALID_FILE_ATTRIBUTES

internal actual fun readTextFile(path: String): String? {
	val file =
		memScoped { _wfopen(path.wcstr.ptr, "rb".wcstr.ptr) }
			?: if (!isFilePresent(path)) return null else error("Cannot read preferences")
	return try {
		check(fseek(file, 0, SEEK_END) == 0)
		val size = ftell(file)
		if (size <= 0) return ""
		check(fseek(file, 0, SEEK_SET) == 0)
		val bytes = ByteArray(size)
		val readCount =
			bytes.usePinned { pinned ->
				fread(pinned.addressOf(0), 1u, bytes.size.toULong(), file).toInt()
			}
		check(readCount == bytes.size)
		bytes.decodeToString(throwOnInvalidSequence = true)
	} finally {
		fclose(file)
	}
}

private fun ensureWindowsParentDirs(path: String) {
	val parent = parentDirectory(path) ?: return
	val normalized = parent.replace('/', '\\')
	var index = normalized.indexOf('\\')
	while (index >= 0) {
		val prefix = normalized.substring(0, index)
		if (prefix.isNotEmpty() && !prefix.endsWith(':')) {
			CreateDirectoryW(prefix, null)
		}
		index = normalized.indexOf('\\', index + 1)
	}
	CreateDirectoryW(normalized, null)
}

internal actual fun withPreferenceLock(
	path: String,
	action: () -> Unit,
) {
	ensureWindowsParentDirs(path)
	val handle =
		CreateFileW(
			path,
			GENERIC_WRITE.toUInt(),
			(FILE_SHARE_READ or FILE_SHARE_WRITE).toUInt(),
			null,
			OPEN_ALWAYS.toUInt(),
			FILE_ATTRIBUTE_NORMAL.toUInt(),
			null,
		)
	check(handle != INVALID_HANDLE_VALUE)
	try {
		memScoped {
			val offset = alloc<OVERLAPPED>()
			memset(offset.ptr, 0, sizeOf<OVERLAPPED>().toULong())
			check(LockFileEx(handle, LOCKFILE_EXCLUSIVE_LOCK.toUInt(), 0u, 1u, 0u, offset.ptr) != 0)
			action()
		}
	} finally {
		CloseHandle(handle)
	}
}

internal actual fun writeTextFileAtomic(
	path: String,
	content: String,
) {
	val tempPath = "$path.tmp"
	val bytes = content.encodeToByteArray()
	val file = memScoped { _wfopen(tempPath.wcstr.ptr, "wb".wcstr.ptr) } ?: error("Cannot open preferences for writing")
	val wrote =
		try {
			if (bytes.isEmpty()) {
				0
			} else {
				bytes.usePinned { pinned ->
					fwrite(pinned.addressOf(0), 1u, bytes.size.toULong(), file).toInt()
				}
			}
		} finally {
			if (fclose(file) != 0) {
				DeleteFileW(tempPath)
				error("Failed to flush preferences")
			}
		}
	if (wrote != bytes.size) {
		DeleteFileW(tempPath)
		error("Short write to $tempPath")
	}
	if (MoveFileExW(tempPath, path, MOVEFILE_REPLACE_EXISTING.toUInt()) == 0) {
		DeleteFileW(tempPath)
		error("Failed to move $tempPath to $path")
	}
}

internal actual fun spawnCtlProcess(executablePath: String): CtlProcess =
	memScoped {
		val sa = alloc<SECURITY_ATTRIBUTES>()
		sa.nLength = kotlinx.cinterop.sizeOf<SECURITY_ATTRIBUTES>().toUInt()
		sa.bInheritHandle = TRUE
		sa.lpSecurityDescriptor = null

		val stdinRead = alloc<HANDLEVar>()
		val stdinWrite = alloc<HANDLEVar>()
		val stdoutRead = alloc<HANDLEVar>()
		val stdoutWrite = alloc<HANDLEVar>()

		if (CreatePipe(stdinRead.ptr, stdinWrite.ptr, sa.ptr, 0u) == 0) {
			error("CreatePipe(stdin) failed")
		}
		if (CreatePipe(stdoutRead.ptr, stdoutWrite.ptr, sa.ptr, 0u) == 0) {
			CloseHandle(stdinRead.value)
			CloseHandle(stdinWrite.value)
			error("CreatePipe(stdout) failed")
		}
		SetHandleInformation(stdinWrite.value, HANDLE_FLAG_INHERIT.toUInt(), 0u)
		SetHandleInformation(stdoutRead.value, HANDLE_FLAG_INHERIT.toUInt(), 0u)

		val si = alloc<STARTUPINFOW>()
		si.cb = kotlinx.cinterop.sizeOf<STARTUPINFOW>().toUInt()
		si.dwFlags = STARTF_USESTDHANDLES.toUInt()
		si.hStdInput = stdinRead.value
		si.hStdOutput = stdoutWrite.value
		si.hStdError = null

		val pi = alloc<PROCESS_INFORMATION>()
		val command = "\"$executablePath\" --ctl"
		val cmdBuf = UShortArray(command.length + 1) { if (it < command.length) command[it].code.toUShort() else 0u }
		val created =
			cmdBuf.usePinned { pinned ->
				CreateProcessW(
					executablePath,
					pinned.addressOf(0),
					null,
					null,
					TRUE,
					CREATE_NO_WINDOW.toUInt(),
					null,
					null,
					si.ptr,
					pi.ptr,
				)
			}
		CloseHandle(stdinRead.value)
		CloseHandle(stdoutWrite.value)
		if (created == 0) {
			CloseHandle(stdinWrite.value)
			CloseHandle(stdoutRead.value)
			error("CreateProcessW failed for $executablePath")
		}
		CloseHandle(pi.hThread)
		Win32CtlProcess(pi.hProcess!!, stdinWrite.value!!, stdoutRead.value!!)
	}

private class Win32CtlProcess(
	private val processHandle: HANDLE,
	private var stdinWrite: HANDLE?,
	private var stdoutRead: HANDLE?,
) : CtlProcess {
	private val readBuffer = ByteArray(4096)
	private var readPos = 0
	private var readLen = 0
	private var closed = false

	override fun writeLine(line: String) {
		val handle = stdinWrite ?: error("Control process stdin is closed")
		val bytes = "$line\n".encodeToByteArray()
		var offset = 0
		memScoped {
			val written = alloc<DWORDVar>()
			bytes.usePinned { pinned ->
				while (offset < bytes.size) {
					val ok =
						WriteFile(
							handle,
							pinned.addressOf(offset),
							(bytes.size - offset).toUInt(),
							written.ptr,
							null,
						)
					if (ok == 0 || written.value == 0u) error("WriteFile to control process failed")
					offset += written.value.toInt()
				}
			}
		}
	}

	override fun readLine(): String? {
		val handle = stdoutRead ?: return null
		val accumulator = mutableListOf<Byte>()
		memScoped {
			val bytesRead = alloc<DWORDVar>()
			while (true) {
				while (readPos < readLen) {
					val b = readBuffer[readPos++]
					if (b == '\n'.code.toByte()) {
						val trimmed =
							if (accumulator.isNotEmpty() && accumulator.last() == '\r'.code.toByte()) {
								accumulator.subList(0, accumulator.size - 1)
							} else {
								accumulator
							}
						return trimmed.toByteArray().decodeToString()
					}
					accumulator.add(b)
				}
				val ok =
					readBuffer.usePinned { pinned ->
						ReadFile(handle, pinned.addressOf(0), readBuffer.size.toUInt(), bytesRead.ptr, null)
					}
				val count = bytesRead.value.toInt()
				if (ok == 0 || count <= 0) {
					return if (accumulator.isEmpty()) null else accumulator.toByteArray().decodeToString()
				}
				readPos = 0
				readLen = count
			}
		}
	}

	override fun close() {
		if (closed) return
		closed = true
		stdinWrite?.let { CloseHandle(it) }
		stdinWrite = null
		stdoutRead?.let { CloseHandle(it) }
		stdoutRead = null
		if (WaitForSingleObject(processHandle, 1500u) == WAIT_TIMEOUT.toUInt()) {
			TerminateProcess(processHandle, 1u)
			WaitForSingleObject(processHandle, 1500u)
		}
		CloseHandle(processHandle)
	}
}

internal actual suspend fun systemAccentColor(): Color? =
	memScoped {
		val argb = alloc<DWORDVar>()
		val opaque = alloc<IntVar>()
		if (DwmGetColorizationColor(argb.ptr, opaque.ptr) == 0) Color(argb.value.toInt()).copy(alpha = 1f) else null
	}
