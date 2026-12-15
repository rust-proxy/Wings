package rs.wings.android.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import rs.wings.shared.service.SessionFailure
import rs.wings.shared.service.VpnSessionState
import uniffi.wings_core.ClashInstanceInterface
import uniffi.wings_core.SessionException

class VpnSessionTest {
	private class Kernel : ClashInstanceInterface {
		val ready = CompletableDeferred<Unit>()
		val stopped = CompletableDeferred<Unit>()
		var cleanedUp = false

		override suspend fun awaitReady() = ready.await()

		override fun mixedPort(): UShort = 7890u

		override suspend fun awaitStopped() {
			stopped.await()
			cleanedUp = true
		}

		override fun shutdown() {
			stopped.complete(Unit)
		}
	}

	@Test
	fun failureSurvivesTerminalMessageAndBinderDeath() {
		for (reason in SessionFailure.entries) {
			val failure = VpnSessionState.Failed(reason)
			assertEquals(0, failure.wireCode)
			val decoded = vpnSessionStateFromWire(failure.wireCode, failure.wirePort)
			assertEquals(failure, decoded?.onCoreExit())
		}
		assertEquals(7890, VpnSessionState.Starting(7890).wirePort)
		assertEquals(VpnSessionState.Stopped, VpnSessionState.Ready().onCoreExit(requested = true))
	}

	@Test
	fun readinessPrecedesPortPublicationAndExitReachesTheService() =
		runTest {
			val kernel = Kernel()
			val port = CompletableDeferred<Int>()
			val failure = SessionException.UnexpectedExit()
			val job =
				launch(start = CoroutineStart.UNDISPATCHED) {
					try {
						kernel.runVpn { port.complete(it) }
						error("Expected kernel exit")
					} catch (e: SessionException) {
						assertTrue(e is SessionException.UnexpectedExit)
					}
				}
			assertFalse(port.isCompleted)
			kernel.ready.complete(Unit)
			assertEquals(7890, port.await())
			kernel.stopped.completeExceptionally(failure)
			job.join()
		}

	@Test
	fun startupTimeoutAndCancellationWaitForCleanupWithoutPublishingReady() =
		runTest {
			val timeout = Kernel()
			val failure = SessionException.ReadyTimeout()
			timeout.ready.completeExceptionally(failure)
			try {
				timeout.runVpn { error("Published ready after timeout") }
				error("Expected startup timeout")
			} catch (e: SessionException) {
				assertTrue(e is SessionException.ReadyTimeout)
			}
			assertTrue(timeout.cleanedUp)
			val cancelled = Kernel()
			val job = launch(start = CoroutineStart.UNDISPATCHED) { cancelled.runVpn { error("Published ready after stop") } }
			job.cancelAndJoin()
			assertTrue(job.isCancelled)
			assertTrue(cancelled.cleanedUp)
		}
}
