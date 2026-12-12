package rs.wings.android.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class TproxySessionTest {
	private class Journal(
		override var owner: String?,
	) : TproxySession.Journal {
		var removals = 0

		override fun remove() {
			removals++
			owner = null
		}
	}

	// Give the supervisor a real subprocess, without requiring root or installing rules.
	object Child {
		@JvmStatic
		fun main(args: Array<String>) {
			println("ready")
			System.`in`.read()
		}
	}

	private fun withChild(block: (TproxySession) -> Unit) {
		val java = File(System.getProperty("java.home"), "bin/java")
		val classes = listOf(Child::class.java, Unit::class.java)
		val path =
			classes.joinToString(File.pathSeparator) {
				val source = checkNotNull(it.protectionDomain?.codeSource)
				File(source.location.toURI()).path
			}
		val child = ProcessBuilder(java.path, "-cp", path, Child::class.java.name).redirectErrorStream(true).start()
		try {
			assertTrue(child.inputStream.bufferedReader().useLines { lines -> lines.any { it == "ready" } })
			block(TproxySession(child))
		} finally {
			child.destroyForcibly().waitFor()
		}
	}

	@Test(timeout = 15_000)
	fun coreDeathCleansOnlyAfterExitAndRetriesWithFreshJournal() {
		withChild { session ->
			val journal = Journal(session.id)
			var locks = 0
			val monitor =
				CompletableFuture.runAsync {
					session.awaitExit(
						withLockedJournal = { cleanup ->
							assertFalse(session.child.isAlive)
							if (++locks == 1) error("temporary lock failure")
							cleanup(journal)
						},
						retry = {},
					)
				}
			assertTrue(session.child.isAlive)
			session.child.destroyForcibly()
			monitor.get(5, TimeUnit.SECONDS)
			assertEquals(2, locks)
			assertEquals(1, journal.removals)
		}
	}

	@Test(timeout = 15_000)
	fun explicitStopAndReplacementCannotBeUndoneByOldSupervisor() {
		withChild { session ->
			session.child.outputStream.close()
			for (owner in listOf(null, "replacement")) {
				val journal = Journal(owner)
				session.awaitExit({ cleanup -> cleanup(journal) }, { throw it })
				assertEquals(0, journal.removals)
				assertEquals(owner, journal.owner)
			}
		}
	}

	@Test(timeout = 15_000)
	fun cleanupRetryDoesNotRemoveNewSession() {
		withChild { session ->
			session.child.outputStream.close()
			val journal = Journal(session.id)
			var locks = 0
			session.awaitExit(
				withLockedJournal = { cleanup ->
					if (++locks == 1) error("temporary lock failure")
					cleanup(journal)
				},
				retry = { journal.owner = "replacement" },
			)
			assertEquals(2, locks)
			assertEquals(0, journal.removals)
		}
	}
}
