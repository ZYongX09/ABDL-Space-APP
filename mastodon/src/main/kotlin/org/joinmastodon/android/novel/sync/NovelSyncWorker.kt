package org.joinmastodon.android.novel.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.joinmastodon.android.api.novels.PrivateNovelApi
import org.joinmastodon.android.api.session.AccountSession
import org.joinmastodon.android.api.session.AccountSessionManager
import org.joinmastodon.android.novel.NovelAccountDataCleaner
import org.joinmastodon.android.novel.app.NovelSessionExpiredException
import org.joinmastodon.android.novel.app.NovelSessionRequests
import org.joinmastodon.android.novel.importer.NovelImportCoordinator
import org.joinmastodon.android.security.AppSecurity
import org.joinmastodon.android.security.AuthTracker
import org.joinmastodon.android.security.AuthenticationStatus
import org.joinmastodon.reader.data.NovelDatabase

class NovelSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
		val accountId = inputData.getString(KEY_ACCOUNT_ID) ?: return@withContext Result.failure()
		try {
			val manager = AccountSessionManager.getInstance()
			val account = NovelAccountDataCleaner.withAccountLock { manager.tryGetAccount(accountId)?.let(::SyncAccount) }
				?: return@withContext Result.failure()
			val access = NovelSyncAccess.capture()
			account.authority.requireActive()
			if (access == null) return@withContext Result.retry()
			val requireAccess = { access.requireActive() }
			val guard: suspend () -> Unit = { account.authority.requireActive(); requireAccess() }
			guard()
			// A persisted worker may run before the deferred startup cleanup hook.
			NovelAccountDataCleaner.pendingCleanupAccounts(applicationContext)
			val lease = account.enterOperation() ?: return@withContext Result.retry()
			lease.use {
				guard()
				val database = NovelDatabase.open(applicationContext, accountId)
				try {
					val remote = PrivateNovelSyncRemote(PrivateNovelApi(account.session), account.authority, requireAccess)
					val store = RoomNovelSyncStore(accountId, database, guard)
					val syncResult = NovelSyncEngine(accountId, remote, store, guard = guard).use { it.sync() }
					guard()
					if (syncResult.retryNeeded) Result.retry() else Result.success()
				} finally { database.close() }
			}
		} catch (error: CancellationException) {
			throw error
		} catch (_: NovelSyncLockedException) {
			Result.retry()
		} catch (_: NovelSessionExpiredException) {
			Result.failure()
		} catch (_: IOException) {
			Result.retry()
		} catch (_: IllegalStateException) {
			Result.failure()
		}
	}

	companion object {
		private const val KEY_ACCOUNT_ID = "account_id"
		private val startupProbe = Executors.newSingleThreadExecutor { runnable ->
			Thread(runnable, "novel-sync-outbox-probe").apply { isDaemon = true }
		}

		@JvmStatic fun enqueueOnStartup(context: Context, selected: AccountSession?, sessions: List<AccountSession>) {
			val appContext = context.applicationContext
			val (current, background) = NovelAccountDataCleaner.withAccountLock {
				selected?.let(::SyncAccount) to sessions.filterNot { it.getID() == selected?.getID() }.map(::SyncAccount)
			}
			// Access is resolved only on the probe thread. If locked, don't open the DB;
			// an unknown result preserves the existing work, gated again inside the worker.
			val access by lazy(LazyThreadSafetyMode.NONE) { runBlocking { NovelSyncAccess.capture() } }
			scheduleNovelStartupSync(current, background, startupProbe, { account ->
				account.hasPending(appContext) { access }
			}) { account -> account.enqueueIfActive(appContext) }
		}

		@JvmStatic fun enqueueForSelectedAccount(context: Context, session: AccountSession) {
			NovelAccountDataCleaner.withAccountLock { SyncAccount(session).enqueueIfActive(context) }
		}

		@JvmStatic fun accountTag(accountId: String) = "novel-sync-account:${NovelImportCoordinator.accountHash(accountId)}"
		@JvmStatic fun workName(accountId: String) = "novel-sync:${NovelImportCoordinator.accountHash(accountId)}"
		@JvmStatic fun enqueue(context: Context, accountId: String) {
			val request = OneTimeWorkRequestBuilder<NovelSyncWorker>()
				.setInputData(Data.Builder().putString(KEY_ACCOUNT_ID, accountId).build())
				.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
				.addTag(accountTag(accountId)).build()
			WorkManager.getInstance(context).enqueueUniqueWork(workName(accountId), ExistingWorkPolicy.KEEP, request)
		}
		@JvmStatic fun cancelAccount(context: Context, accountId: String) = WorkManager.getInstance(context).cancelAllWorkByTag(accountTag(accountId))
	}

	private class SyncAccount(val session: AccountSession) {
		val accountId: String = session.getID()
		private val generation = NovelAccountDataCleaner.captureGeneration(accountId)
		val authority = NovelSessionRequests.capture(session)

		fun enterOperation() = NovelAccountDataCleaner.withAccountLock {
			authority.requireActive()
			NovelAccountDataCleaner.enterOperation(accountId, generation)
		}

		fun hasPending(context: Context, getAccess: () -> NovelSyncAccess?): Boolean? {
			val lease = enterOperation() ?: return null
			return lease.use {
				val path = context.getDatabasePath(NovelDatabase.databaseName(accountId)).toPath()
				if (Files.notExists(path)) return@use false
				val access = getAccess() ?: return@use null
				authority.requireActive()
				access.requireActive()
				val database = NovelDatabase.open(context, accountId)
				try {
					database.syncDao().hasPending(accountId).also { access.requireActive() }
				} finally { database.close() }
			}
		}

		fun enqueueIfActive(context: Context) = enqueueNovelSyncIfActive(authority) { enqueue(context, accountId) }
	}
}

internal fun <T : Any> scheduleNovelStartupSync(
	current: T?,
	background: List<T>,
	executor: Executor,
	hasPending: (T) -> Boolean?,
	enqueueIfActive: (T) -> Unit,
) {
	current?.let(enqueueIfActive)
	if (background.isEmpty()) return
	executor.execute {
		for (account in background) {
			val pending = try { hasPending(account) } catch (_: Exception) { null }
			if (pending != false) enqueueIfActive(account)
		}
	}
}

// The final check and submission are ordered against logout's revoke / cancel.
internal fun enqueueNovelSyncIfActive(authority: NovelSessionRequests.Authority, enqueue: () -> Unit): Unit =
	NovelAccountDataCleaner.withAccountLock { if (authority.isActive()) enqueue() }

private class NovelSyncLockedException : IllegalStateException("Novel sync requires unlocked app access")

internal class NovelSyncAccess private constructor(private val tracker: AuthTracker, private val protectedGeneration: Long?) {
	fun requireActive(): Unit = synchronized(tracker) {
		if (!tracker.isAccessKnownValid() ||
			((protectedGeneration != null || tracker.isProtectionEnabled()) && tracker.sessionGeneration() != protectedGeneration)) {
			throw NovelSyncLockedException()
		}
	}

	companion object {
		suspend fun capture(tracker: AuthTracker? = AppSecurity.authTrackerOrNull()): NovelSyncAccess? {
			tracker ?: return null
			val generation = tracker.sessionGeneration()
			if (!tracker.isAccessKnownValid()) {
				val status = try {
					tracker.shouldAuthenticate()
				} catch (error: CancellationException) {
					throw error
				} catch (_: Exception) {
					return null
				}
				if (status != AuthenticationStatus.Valid) return null
			}
			return synchronized(tracker) {
				if (!tracker.isAccessKnownValid() || (tracker.isProtectionEnabled() && generation != tracker.sessionGeneration())) null
				else NovelSyncAccess(tracker, generation.takeIf { tracker.isProtectionEnabled() })
			}
		}
	}
}
