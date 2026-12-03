package org.joinmastodon.android.novel.sync

import java.io.File
import java.io.IOException
import java.util.concurrent.Executor
import kotlinx.coroutines.runBlocking
import org.joinmastodon.android.novel.NovelAccountDataCleaner
import org.joinmastodon.android.novel.app.NovelSessionRequests
import org.joinmastodon.android.security.AuthTracker
import org.joinmastodon.android.security.ElapsedRealtimeClock
import org.joinmastodon.android.security.data.SecurityResult
import org.joinmastodon.android.security.domain.LockMethod
import org.joinmastodon.android.security.ui.FakeSecurityRepository
import org.joinmastodon.android.security.ui.securityState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelSyncWorkerContractTest {
	private val source = File(requireNotNull(System.getProperty("user.dir")), "src/main/kotlin/org/joinmastodon/android/novel/sync/NovelSyncWorker.kt").readText()

	@Test fun workerUsesEngineMetadataOrderAndRetriesTemporaryPushFailures() {
		assertTrue(source.contains("syncResult.retryNeeded"))
		assertTrue(source.contains("Result.retry()"))
		assertTrue(source.contains("guard = guard"))
		assertTrue(source.contains("ExistingWorkPolicy.KEEP"))
		assertTrue(source.contains("NetworkType.CONNECTED"))
		assertTrue(source.contains("cancelAllWorkByTag(accountTag(accountId))"))
	}

	@Test fun lifecycleHooksScheduleSyncWithoutReplacingUploadOrLogoutCleanup() {
		val java = File(requireNotNull(System.getProperty("user.dir")), "src/main/java/org/joinmastodon/android")
		val app = java.resolve("MastodonApp.java").readText()
		val sessions = java.resolve("api/session/AccountSessionManager.java").readText()
		assertTrue(app.contains("NovelSyncWorker.enqueueOnStartup(context,accounts.getLastActiveAccount(),sessions)"))
		assertTrue(app.contains("NovelUploadWorker.enqueuePending(context,session.getID())"))
		assertTrue(sessions.substringAfter("void addAccount(").substringBefore("List<AccountSession> getLoggedInAccounts(")
			.contains("NovelSyncWorker.enqueueForSelectedAccount(MastodonApp.context,session)"))
		assertTrue(sessions.substringAfter("void setLastActiveAccountID(").substringBefore("void removeAccount(")
			.contains("if(changed) NovelSyncWorker.enqueueForSelectedAccount(MastodonApp.context,selected)"))
		val logout = sessions.substringAfter("void removeAccount(").substringBefore("MastodonAPIController getUnauthenticatedApiController(")
		assertTrue(logout.contains("NovelAccountDataCleaner.clean(MastodonApp.context, id)"))
		assertTrue(logout.contains("if(selected!=null && selected.getID().equals(lastActiveAccountID))"))
		assertTrue(logout.contains("NovelSyncWorker.enqueueForSelectedAccount(MastodonApp.context,selected)"))
	}

	@Test fun startupSchedulesSelectedImmediatelyAndProbesBackgroundAsOneSerialBatch() {
		val executor = QueuedExecutor()
		val probed = mutableListOf<String>()
		val enqueued = mutableListOf<String>()
		scheduleNovelStartupSync("selected", listOf("clean", "pending", "error", "unknown"), executor, { account ->
			probed += account
			when (account) {
				"clean" -> false
				"pending" -> true
				"error" -> throw IOException("Cannot read outbox")
				else -> null
			}
		}) { enqueued += it }

		assertEquals(listOf("selected"), enqueued)
		assertTrue(probed.isEmpty())
		executor.tasks.single().run()
		assertEquals(listOf("clean", "pending", "error", "unknown"), probed)
		assertEquals(listOf("selected", "pending", "error", "unknown"), enqueued)
	}

	@Test fun resultFromBeforeLogoutCannotEnqueueForReloginOfSameAccount() {
		val id = "novel-sync-probe-stale"
		val executor = QueuedExecutor()
		val original = NovelSessionRequests.capture(id) { true }
		val enqueued = mutableListOf<String>()
		scheduleNovelStartupSync(null, listOf(original), executor, {
			// Logout after the probe has captured an account, but before submitting its result.
			NovelAccountDataCleaner.revoke(id) { }
			true
		}) { authority -> enqueueNovelSyncIfActive(authority) { enqueued += "stale" } }
		executor.tasks.single().run()
		val replacement = NovelSessionRequests.capture(id) { true }
		enqueueNovelSyncIfActive(replacement) { enqueued += "replacement" }
		assertEquals(listOf("replacement"), enqueued)
	}

	@Test fun appLockAndOldUnlockGenerationsNeverAuthorizeSync() = runBlocking<Unit> {
		val tracker = AuthTracker(FakeSecurityRepository(SecurityResult.Success(securityState(LockMethod.Pin))), ElapsedRealtimeClock { 1L })
		assertNull(NovelSyncAccess.capture(tracker))
		tracker.onAuthenticated()
		val access = requireNotNull(NovelSyncAccess.capture(tracker))
		access.requireActive()
		tracker.onMovingToBackground()
		assertTrue(runCatching { access.requireActive() }.exceptionOrNull() is IllegalStateException)
		tracker.onAuthenticated()
		assertTrue(runCatching { access.requireActive() }.exceptionOrNull() is IllegalStateException)
		assertNotNull(NovelSyncAccess.capture(tracker))
	}

	@Test fun unprotectedServiceColdStartCanSyncButUnknownLockStateCannot() = runBlocking<Unit> {
		val tracker = AuthTracker(FakeSecurityRepository(), ElapsedRealtimeClock { 1L })
		val access = requireNotNull(NovelSyncAccess.capture(tracker))
		tracker.onMovingToBackground()
		access.requireActive()
		val unknown = AuthTracker(FakeSecurityRepository(SecurityResult.StoreError), ElapsedRealtimeClock { 1L })
		assertNull(NovelSyncAccess.capture(unknown))
	}

	private class QueuedExecutor : Executor {
		val tasks = mutableListOf<Runnable>()
		override fun execute(command: Runnable) { tasks += command }
	}
}
