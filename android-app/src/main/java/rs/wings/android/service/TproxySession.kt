package rs.wings.android.service

import java.util.UUID

/** Only the supervisor that installed a journal may undo it after the core exits. */
internal class TproxySession(
	val child: Process,
) {
	interface Journal {
		val owner: String?

		fun remove()
	}

	val id: String = UUID.randomUUID().toString()

	fun awaitExit(
		withLockedJournal: ((Journal) -> Unit) -> Unit,
		retry: (Exception) -> Unit,
	) {
		// Do not hold the manager lock here. Stop and restart need it to terminate the child.
		child.waitFor()
		repeat(3) { attempt ->
			try {
				withLockedJournal { journal ->
					if (journal.owner == id) journal.remove()
				}
				return
			} catch (e: Exception) {
				if (attempt == 2) throw e
				retry(e)
			}
		}
	}
}
