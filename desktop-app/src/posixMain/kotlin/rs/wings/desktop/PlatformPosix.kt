@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package rs.wings.desktop

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.F_OK
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix.SIGKILL
import platform.posix.SIGPIPE
import platform.posix.SIGTERM
import platform.posix.SIG_IGN
import platform.posix.WNOHANG
import platform.posix._exit
import platform.posix.access
import platform.posix.close
import platform.posix.dup2
import platform.posix.execv
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fork
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.fwrite
import platform.posix.getenv
import platform.posix.kill
import platform.posix.localtime_r
import platform.posix.pipe
import platform.posix.read
import platform.posix.rename
import platform.posix.signal
import platform.posix.time_tVar
import platform.posix.tm
import platform.posix.unlink
import platform.posix.waitpid
import platform.posix.write

internal expect fun posixMkdir(path: String)

internal actual fun formatLocalTimestamp(epochMillis: Long): String =
	memScoped {
		val seconds = alloc<time_tVar>()
		seconds.value = epochMillis / 1000L
		val out = alloc<tm>()
		if (localtime_r(seconds.ptr, out.ptr) == null) return@memScoped epochMillis.toString()
		val year = out.tm_year + 1900
		val month = out.tm_mon + 1
		val day = out.tm_mday
		val hour = out.tm_hour
		val minute = out.tm_min
		val second = out.tm_sec
		"${year.pad4()}-${month.pad2()}-${day.pad2()} ${hour.pad2()}:${minute.pad2()}:${second.pad2()}"
	}

private fun Int.pad2(): String = toString().padStart(2, '0')

private fun Int.pad4(): String = toString().padStart(4, '0')

internal actual fun envVar(name: String): String? = getenv(name)?.toKString()

internal actual fun userHomeDirectory(): String = envVar("HOME")?.takeIf { it.isNotBlank() } ?: "."

internal actual fun nativeCoreExecutableName(): String = "wings-desktop-core"

internal actual fun pathSeparator(): Char = '/'

internal actual fun isFilePresent(path: String): Boolean = access(path, F_OK) == 0

internal actual fun readTextFile(path: String): String? {
	val file = fopen(path, "rb") ?: return null
	return try {
		if (fseek(file, 0, SEEK_END) != 0) return null
		val size = ftell(file)
		if (size <= 0L) return ""
		if (fseek(file, 0, SEEK_SET) != 0) return null
		val bytes = ByteArray(size.toInt())
		val readCount =
			bytes.usePinned { pinned ->
				fread(pinned.addressOf(0), 1u, bytes.size.toULong(), file).toInt()
			}
		bytes.decodeToString(0, readCount)
	} finally {
		fclose(file)
	}
}

private fun ensureParentDirs(path: String) {
	val parent = parentDirectory(path) ?: return
	val parts = parent.split('/').filter { it.isNotEmpty() }
	val sb = StringBuilder(if (parent.startsWith("/")) "/" else "")
	for (part in parts) {
		if (sb.length > 1 || (sb.length == 1 && sb[0] != '/')) sb.append('/')
		sb.append(part)
		posixMkdir(sb.toString())
	}
}

internal actual fun writeTextFileAtomic(
	path: String,
	content: String,
) {
	ensureParentDirs(path)
	val tempPath = "$path.tmp"
	val bytes = content.encodeToByteArray()
	val file = fopen(tempPath, "wb") ?: error("Cannot open $tempPath for writing")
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
			fclose(file)
		}
	if (wrote != bytes.size) {
		unlink(tempPath)
		error("Short write to $tempPath")
	}
	if (rename(tempPath, path) != 0) {
		unlink(tempPath)
		error("Failed to rename $tempPath to $path")
	}
}

internal actual fun spawnCtlProcess(executablePath: String): CtlProcess {
	signal(SIGPIPE, SIG_IGN)
	memScoped {
		val stdinPipe = allocArray<IntVar>(2)
		val stdoutPipe = allocArray<IntVar>(2)
		if (pipe(stdinPipe) != 0) error("pipe(stdin) failed")
		if (pipe(stdoutPipe) != 0) {
			close(stdinPipe[0])
			close(stdinPipe[1])
			error("pipe(stdout) failed")
		}
		val pid = fork()
		if (pid < 0) {
			close(stdinPipe[0])
			close(stdinPipe[1])
			close(stdoutPipe[0])
			close(stdoutPipe[1])
			error("fork() failed")
		}
		if (pid == 0) {
			dup2(stdinPipe[0], 0)
			dup2(stdoutPipe[1], 1)
			close(stdinPipe[0])
			close(stdinPipe[1])
			close(stdoutPipe[0])
			close(stdoutPipe[1])
			val argv = allocArray<CPointerVar<ByteVar>>(3)
			argv[0] = executablePath.cstr.ptr
			argv[1] = "--ctl".cstr.ptr
			argv[2] = null
			execv(executablePath, argv)
			_exit(127)
		}
		close(stdinPipe[0])
		close(stdoutPipe[1])
		return PosixCtlProcess(pid, stdinPipe[1], stdoutPipe[0])
	}
}

private class PosixCtlProcess(
	private val pid: Int,
	private var writeFd: Int,
	private var readFd: Int,
) : CtlProcess {
	private val readBuffer = ByteArray(4096)
	private var readPos = 0
	private var readLen = 0
	private var closed = false

	override fun writeLine(line: String) {
		val fd = writeFd
		if (fd < 0) error("Control process stdin is closed")
		val bytes = "$line\n".encodeToByteArray()
		var offset = 0
		bytes.usePinned { pinned ->
			while (offset < bytes.size) {
				val written = write(fd, pinned.addressOf(offset), (bytes.size - offset).toULong())
				if (written <= 0L) error("Failed writing to control process")
				offset += written.toInt()
			}
		}
	}

	override fun readLine(): String? {
		val fd = readFd
		if (fd < 0) return null
		val accumulator = mutableListOf<Byte>()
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
			val n =
				readBuffer.usePinned { pinned ->
					read(fd, pinned.addressOf(0), readBuffer.size.toULong()).toInt()
				}
			if (n <= 0) {
				return if (accumulator.isEmpty()) null else accumulator.toByteArray().decodeToString()
			}
			readPos = 0
			readLen = n
		}
	}

	override fun close() {
		if (closed) return
		closed = true
		if (writeFd >= 0) {
			close(writeFd)
			writeFd = -1
		}
		if (readFd >= 0) {
			close(readFd)
			readFd = -1
		}
		memScoped {
			val status = alloc<IntVar>()
			if (waitpid(pid, status.ptr, WNOHANG) == 0) {
				kill(pid, SIGTERM)
				if (waitpid(pid, status.ptr, WNOHANG) == 0) {
					kill(pid, SIGKILL)
					waitpid(pid, status.ptr, 0)
				}
			}
		}
	}
}
