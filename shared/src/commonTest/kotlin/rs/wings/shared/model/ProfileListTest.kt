package rs.wings.shared.model

import rs.wings.shared.model.ProfileList.Import
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProfileListTest {
	private val local = Profile(id = "local", name = "Home", filePath = "/local.yaml", isActive = true)
	private val remote =
		Profile(
			id = "remote",
			name = local.name,
			filePath = "/remote.yaml",
			type = ProfileType.REMOTE,
			url = "https://example.invalid/sub",
			autoUpdate = true,
		)

	@Test
	fun appendPreservesAnExistingSelectionOrLegacyPath() {
		val empty = ProfileList(emptyList())
		assertEquals(listOf(local.copy(isActive = false)), empty.add(local, Import.Append))
		val initial = empty.add(local.copy(isActive = false), Import.ActivateFirst)
		assertEquals(listOf(local), initial)
		val appended = ProfileList(initial).add(remote.copy(isActive = true), Import.ActivateFirst)
		assertEquals(listOf(local, remote), appended)
		assertEquals(local, ProfileList(appended).active)
	}

	@Test
	fun reimportMovesOneProfileToFrontAndSwitchingKeepsOrder() {
		val original = listOf(local, remote)
		val moved = ProfileList(original).add(remote, Import.ActivateAndPrepend)
		assertEquals(listOf(remote.copy(isActive = true), local.copy(isActive = false)), moved)
		assertEquals(listOf(remote, local.copy(fileSize = 45)), ProfileList(moved).activate(local.id, fileSize = 45))
		assertEquals(listOf(local, remote), original)
	}

	@Test
	fun removalChoosesFallbackOnlyWhenRequestedAndProtectsSharedFiles() {
		val sharedPath = remote.copy(filePath = local.filePath)
		val list = ProfileList(listOf(local, sharedPath))
		val fallback = assertNotNull(list.remove(local.id, activateFirst = true))
		assertFalse(fallback.fileUnused)
		assertEquals(sharedPath.copy(isActive = true), fallback.activated)
		assertEquals(fallback.activated, fallback.remaining.single())
		val last = assertNotNull(ProfileList(fallback.remaining).remove(remote.id, activateFirst = true))
		assertTrue(last.remaining.isEmpty())
		assertTrue(last.fileUnused)
		assertNull(last.activated)
		val unselected = assertNotNull(list.remove(local.id, activateFirst = false))
		assertEquals(listOf(sharedPath), unselected.remaining)
		assertNull(unselected.activated)
		val inactive = assertNotNull(list.remove(remote.id, activateFirst = true))
		assertEquals(listOf(local), inactive.remaining)
		assertNull(inactive.activated)
	}

	@Test
	fun downloadsMergeWithLatestMetadataWithoutRestoringDeletedEntries() {
		val renamed = assertNotNull(ProfileList(listOf(local, remote)).rename(remote.id, "Other"))
		val updated = assertNotNull(ProfileList(renamed).downloaded(remote.id, 30, updatedAt = 5))
		assertEquals(listOf(local, remote.copy(name = "Other", fileSize = 30, lastUpdated = 5)), updated)
		val edited = assertNotNull(ProfileList(updated).editSubscription(remote.id, "New", "Client", null))
		val moved = assertNotNull(ProfileList(edited).downloaded(remote.id, 40, "/next.yaml", updatedAt = 6))
		val expected = remote.copy(name = "New", userAgent = "Client", filePath = "/next.yaml", fileSize = 40, lastUpdated = 6)
		assertEquals(listOf(local, expected), moved)
		assertEquals(listOf(local, expected.copy(fileSize = 50)), ProfileList(moved).updateSize(remote.id, 50))
		val deleted = ProfileList(listOf(local))
		assertNull(deleted.downloaded(remote.id, 99))
		assertNull(deleted.rename(remote.id, "Late"))
		assertFailsWith<IllegalArgumentException> { deleted.downloaded(local.id, 99) }
	}
}
