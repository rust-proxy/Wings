package rs.wings.android.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import rs.wings.android.diagnostics.ProxyDiagnostics
import rs.wings.shared.service.SessionFailure
import rs.wings.shared.service.VpnSessionState

internal val VpnSessionState.wireCode: Int
	get() =
		when (this) {
			VpnSessionState.Stopped, is VpnSessionState.Failed -> 0
			is VpnSessionState.Starting -> 1
			is VpnSessionState.Ready -> 2
		}

// Terminal messages have no mixed port. Old observers still read code 0 as stopped.
internal val VpnSessionState.wirePort: Int
	get() =
		when ((this as? VpnSessionState.Failed)?.reason) {
			SessionFailure.Startup -> -1
			SessionFailure.UnexpectedExit -> -2
			null -> mixedPort ?: 0
		}

internal fun vpnSessionStateFromWire(
	code: Int,
	port: Int,
): VpnSessionState? =
	when (code) {
		0 ->
			when (port) {
				-1 -> VpnSessionState.Failed(SessionFailure.Startup)
				-2 -> VpnSessionState.Failed(SessionFailure.UnexpectedExit)
				else -> VpnSessionState.Stopped
			}
		1 -> VpnSessionState.Starting(port.takeIf { it > 0 })
		2 -> VpnSessionState.Ready(port.takeIf { it > 0 })
		else -> null
	}

/** A UI-process mirror of the started VPN service. Observing never starts or keeps it alive. */
internal class ProxySession(
	private val context: Context,
) {
	companion object {
		const val OBSERVE = "rs.wings.android.OBSERVE_SESSION"
		const val SUBSCRIBE = 1
		const val STATE = 2
		const val STOP_FOR_RESTART = 3
	}

	private val snapshot = MutableStateFlow<VpnSessionState>(VpnSessionState.Stopped)
	val state = snapshot.asStateFlow()

	private var observers = 0

	private sealed class Binding(
		open val client: Connection?,
	) {
		data object Detached : Binding(null)

		class Waiting(
			override val client: Connection,
		) : Binding(client)

		class Connected(
			override val client: Connection,
			val binder: IBinder,
		) : Binding(client) {
			var stopping = false
		}
	}

	private var binding: Binding = Binding.Detached

	fun stop() {
		context.startService(Intent(context, TunService::class.java).setAction(ProxyServiceSession.STOP))
		// Binder death can race the terminal message from the VPN process.
		(binding as? Binding.Connected)?.stopping = true
	}

	suspend fun restart(intent: Intent) {
		val connected = binding as? Binding.Connected ?: return
		connected.stopping = true
		stopAndAwaitExit(connected.binder)
		snapshot.value = VpnSessionState.Stopped
		reconnect()
		ContextCompat.startForegroundService(context, intent)
		// Binder death can arrive before ActivityManager removes the old process record.
		// Redeliver an unacknowledged start once. TunService ignores it if already started.
		val ready =
			withTimeoutOrNull(30_000) {
				if (withTimeoutOrNull(3_000) { state.first { it != VpnSessionState.Stopped } } == null) {
					ContextCompat.startForegroundService(context, intent)
					state.first { it != VpnSessionState.Stopped }
				}
				state.first { it.coreReady || !it.running }.coreReady
			}
		check(ready == true) { "VPN service did not report startup" }
	}

	private suspend fun stopAndAwaitExit(binder: IBinder) {
		// A stopped state can arrive before the old native sockets and TUN are closed.
		// Wait for this specific process to die, independently of Activity bindings.
		val exited = CompletableDeferred<Unit>()
		val death = IBinder.DeathRecipient { exited.complete(Unit) }
		try {
			binder.linkToDeath(death, 0)
		} catch (_: DeadObjectException) {
			return
		}
		try {
			Messenger(binder).send(Message.obtain(null, STOP_FOR_RESTART))
			checkNotNull(withTimeoutOrNull(30_000) { exited.await() }) { "VPN service did not exit" }
		} catch (_: DeadObjectException) {
			// It already exited between registration and the stop request.
		} finally {
			binder.unlinkToDeath(death, 0)
		}
	}

	fun attach() {
		if (++observers != 1) return
		reconnect()
	}

	private fun reconnect() {
		if (observers == 0) return
		binding.client?.let(context::unbindService)
		val client = Connection()
		binding = Binding.Waiting(client)
		val intent = Intent(context, TunService::class.java).setAction(OBSERVE)
		// Binding without BIND_AUTO_CREATE also observes subsequent starts.
		context.bindService(intent, client, 0)
	}

	fun detach() {
		if (--observers != 0) return
		binding.client?.let(context::unbindService)
		binding = Binding.Detached
		snapshot.value = VpnSessionState.Stopped
	}

	private inner class Connection : ServiceConnection {
		override fun onServiceConnected(
			name: ComponentName,
			service: IBinder,
		) {
			if (binding.client !== this) return
			val connected = Binding.Connected(this, service)
			binding = connected
			val handler =
				Handler(Looper.getMainLooper()) { message ->
					if (binding === connected && message.what == STATE) {
						vpnSessionStateFromWire(message.arg1, message.arg2)?.let { snapshot.value = it }
					}
					true
				}
			try {
				Messenger(service).send(Message.obtain(null, SUBSCRIBE).apply { replyTo = Messenger(handler) })
			} catch (_: RemoteException) {
				onServiceDisconnected(name)
			}
		}

		override fun onServiceDisconnected(name: ComponentName) {
			if (binding.client !== this) return
			ProxyDiagnostics.recover(context, afterDisconnect = true)
			snapshot.value = snapshot.value.onCoreExit(requested = (binding as? Binding.Connected)?.stopping == true)
			reconnect()
		}

		override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
	}
}
