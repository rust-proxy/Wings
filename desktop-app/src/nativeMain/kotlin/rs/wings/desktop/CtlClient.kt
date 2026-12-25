package rs.wings.desktop

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

internal class CtlException(
	val kind: String,
	message: String,
	val detail: String? = null,
	val path: String? = null,
	val code: Int? = null,
) : Exception(message)

internal fun CtlException.toUserException(): Exception =
	when (kind) {
		"missingProfile" -> IllegalStateException("${label("missingProfile")}: ${path.orEmpty()}", this)
		"startupExit" -> IllegalStateException(detail ?: label("startupExit"), this)
		"startupTimeout" -> IllegalStateException(label("startupTimeout"), this)
		"coreExit" -> IllegalStateException(detail ?: "${label("coreExit")} ${code ?: -1}", this)
		"validation" -> IllegalStateException(detail ?: message, this)
		"invalidProfile" -> IllegalStateException(label("invalidProfile"), this)
		"profileSizeLimit" -> IllegalStateException(label("profileSize"), this)
		"msiRequired" -> IllegalStateException(label("msiRequired"), this)
		"serviceTimeout" -> IllegalStateException(label("serviceTimeout"), this)
		"serviceFailure" -> IllegalStateException(detail ?: label("serviceFailure"), this)
		"controllerRequest", "io" -> IllegalStateException(detail ?: message, this)
		else -> IllegalStateException(message ?: kind, this)
	}

internal fun CtlException.toProfileException(): Exception =
	when (kind) {
		"missingProfile" -> ProfileValidationException(label("missingProfile"))
		"validation" -> ProfileValidationException(detail ?: label("invalidProfile"))
		"invalidProfile" -> IllegalStateException(label("invalidProfile"), this)
		else -> toUserException()
	}

@Serializable
private data class WireCtlError(
	val kind: String,
	val message: String,
	val detail: String? = null,
	val path: String? = null,
	val code: Int? = null,
)

@Serializable
private data class WireCtlResponse(
	val id: Long,
	val result: JsonElement? = null,
	val error: WireCtlError? = null,
)

private val emptyParams = buildJsonObject {}

internal class CtlClient(
	private val executablePath: () -> String,
) : AutoCloseable {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	private val lifecycleLock = Mutex()
	private val writeLock = Mutex()
	private val pendingLock = Mutex()
	private var nextId = 1L
	private var process: CtlProcess? = null
	private val pending = mutableMapOf<Long, CompletableDeferred<WireCtlResponse>>()

	private suspend fun ensureProcess(): CtlProcess =
		lifecycleLock.withLock {
			process?.let { return it }
			val path = executablePath()
			val spawned =
				try {
					spawnCtlProcess(path)
				} catch (e: Exception) {
					throw CtlException("io", e.message ?: label("missingCore"), detail = e.message)
				}
			process = spawned
			scope.launch { readLoop(spawned) }
			spawned
		}

	private suspend fun readLoop(proc: CtlProcess) {
		try {
			while (true) {
				val line = proc.readLine() ?: break
				if (line.isBlank()) continue
				val response = runCatching { json.decodeFromString<WireCtlResponse>(line) }.getOrNull() ?: continue
				val deferred = pendingLock.withLock { pending.remove(response.id) }
				deferred?.complete(response)
			}
		} catch (e: Exception) {
			failAllPending(proc, CtlException("io", e.message ?: "Control channel closed", detail = e.message))
			return
		}
		failAllPending(proc, CtlException("io", "Control process exited"))
	}

	private suspend fun failAllPending(
		proc: CtlProcess,
		error: CtlException,
	) {
		lifecycleLock.withLock {
			if (process === proc) {
				process = null
			}
		}
		try {
			proc.close()
		} catch (_: Exception) {
		}
		val waiting =
			pendingLock.withLock {
				val list = pending.values.toList()
				pending.clear()
				list
			}
		waiting.forEach { it.completeExceptionally(error) }
	}

	suspend fun call(
		method: String,
		params: JsonObject = emptyParams,
	): JsonElement {
		val proc = ensureProcess()
		val deferred = CompletableDeferred<WireCtlResponse>()
		val requestId =
			pendingLock.withLock {
				val id = nextId++
				pending[id] = deferred
				id
			}
		val payload =
			buildJsonObject {
				put("id", requestId)
				put("method", method)
				put("params", params)
			}.toString()
		try {
			writeLock.withLock {
				proc.writeLine(payload)
			}
		} catch (e: Exception) {
			pendingLock.withLock { pending.remove(requestId) }
			failAllPending(proc, CtlException("io", e.message ?: "Failed to write control request", detail = e.message))
			throw CtlException("io", e.message ?: "Failed to write control request", detail = e.message)
		}
		val response = deferred.await()
		response.error?.let { err ->
			throw CtlException(err.kind, err.message, err.detail, err.path, err.code)
		}
		return response.result ?: emptyParams
	}

	fun callBlocking(
		method: String,
		params: JsonObject = emptyParams,
	): JsonElement = runBlocking { call(method, params) }

	inline fun <reified T> decodeResult(element: JsonElement): T = json.decodeFromJsonElement(element)

	override fun close() {
		runBlocking {
			val current =
				lifecycleLock.withLock {
					val existing = process
					process = null
					existing
				}
			try {
				current?.close()
			} catch (_: Exception) {
			}
			val waiting =
				pendingLock.withLock {
					val list = pending.values.toList()
					pending.clear()
					list
				}
			val closed = CtlException("io", "Control client closed")
			waiting.forEach { it.completeExceptionally(closed) }
		}
		scope.cancel()
	}
}
