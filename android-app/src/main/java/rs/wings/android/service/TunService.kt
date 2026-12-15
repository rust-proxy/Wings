package rs.wings.android.service

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.widget.Toast
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import rs.wings.android.R
import uniffi.wings_core.ClashInstanceInterface
import uniffi.wings_core.ProfileOverride
import uniffi.wings_core.SessionException
import uniffi.wings_core.runClash

// Android defaults to all apps if no addAllowedApplication call succeeds.
internal fun applyVpnAppFilter(
	allowed: Boolean,
	apps: List<String>,
	add: (String) -> Boolean,
): Boolean {
	val applied = apps.count(add)
	return !allowed || applied > 0
}

internal fun VpnService.Builder.applyAppFilter(
	packages: PackageManager,
	allowed: Boolean,
	apps: List<String>,
): Boolean =
	applyVpnAppFilter(allowed, apps) { app ->
		try {
			if (allowed) {
				// Some Android builds accept missing names in addAllowedApplication.
				// Resolve the package for this user before counting it as a VPN target.
				packages.getPackageUid(app, 0)
				addAllowedApplication(app)
			} else {
				addDisallowedApplication(app)
			}
			true
		} catch (_: PackageManager.NameNotFoundException) {
			false
		}
	}

@SuppressLint("VpnServicePolicy")
class TunService : VpnService() {
	private val session = ProxyServiceSession(this, ::runSession)

	override fun onBind(intent: Intent): IBinder? = session.bind(intent) ?: super.onBind(intent)

	override fun onUnbind(intent: Intent): Boolean {
		session.unbind(intent)
		return super.onUnbind(intent)
	}

	override fun onStartCommand(
		intent: Intent?,
		flags: Int,
		startId: Int,
	): Int = session.start(intent)

	override fun onRevoke() {
		Handler(Looper.getMainLooper()).post { session.stop() }
	}

	override fun onDestroy() {
		session.stop()
		super.onDestroy()
	}

	private suspend fun runSession(
		config: JSONObject,
		ready: (Int) -> Unit,
	) {
		val builder =
			Builder()
				.setSession("Wings")
				.addAddress("10.0.0.1", 30)
				.addRoute("0.0.0.0", 0)
				.addDnsServer("10.0.0.2")
				.allowBypass()
		val ipv6 = config.getBoolean("ipv6")
		if (ipv6) {
			builder.addAddress("fd42:ca:1::1", 128)
			builder.addRoute("::", 0)
		}
		val allowed = config.getString("mode") == "ALLOWED"
		if (!allowed) builder.addDisallowedApplication(packageName)
		val apps = config.getJSONArray("apps")
		val names = List(apps.length()) { apps.getString(it) }
		if (!builder.applyAppFilter(packageManager, allowed, names)) {
			Toast.makeText(this, R.string.app_selector_allowlist_empty, Toast.LENGTH_LONG).show()
			return
		}

		val path = config.getString("path")
		val fakeIp = config.getBoolean("fakeIp")
		val fd = checkNotNull(builder.establish()) { "VPN permission revoked" }.use { it.detachFd() }
		// clash-rs takes ownership through AsyncDevice::from_fd. Reclaim the fd here only
		// when runClash fails before spawning the native task.
		val clash =
			try {
				// Finish the ownership handoff even if Android revokes the session during startup.
				withContext(NonCancellable) {
					runClash(
						path,
						cacheDir.path,
						ProfileOverride(fd, allowLan = config.optBoolean("allowLan"), fakeIp = fakeIp, ipv6 = ipv6),
					)
				}
			} catch (e: Exception) {
				ParcelFileDescriptor.adoptFd(fd).close()
				throw e
			}
		clash.use { it.runVpn(ready) }
	}
}

internal suspend fun ClashInstanceInterface.runVpn(ready: (Int) -> Unit) {
	var stopped = false
	try {
		currentCoroutineContext().ensureActive()
		awaitReady()
		currentCoroutineContext().ensureActive()
		ready(mixedPort().toInt())
		awaitStopped()
		stopped = true
	} finally {
		shutdown()
		if (!stopped) {
			// Startup can time out with a live kernel. Wait for TUN cleanup before exiting.
			withContext(NonCancellable) {
				withTimeoutOrNull(5_000) {
					try {
						awaitStopped()
					} catch (_: SessionException) {
						// Preserve the original startup, exit or cancellation result.
					}
				}
			}
		}
	}
}
