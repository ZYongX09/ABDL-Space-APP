/*
 * SPDX-License-Identifier: GPL-3.0-only
 * Modified for ABDL Space, 2026.
 */
package org.joinmastodon.android.security.data

import android.content.Context
import org.joinmastodon.android.MastodonApp
import org.joinmastodon.android.security.domain.AndroidElapsedRealtimeProvider

object SecurityComponents {
	@Volatile
	private var repository: SecurityRepository? = null

	fun createRepository(context: Context): SecurityRepository {
		val applicationContext = context.applicationContext
		requireMainProcess(applicationContext)
		repository?.let { return it }
		return synchronized(this) {
			repository ?: run {
				val keyProvider = AndroidKeystoreBiometricKeyProvider(applicationContext.packageName)
				IoSecurityRepository(SecurityRepositoryImpl(
					store = EncryptedPreferencesSecurityStore(applicationContext),
					pinCipher = AndroidKeystorePinCipher(applicationContext.packageName),
					elapsedRealtimeProvider = AndroidElapsedRealtimeProvider,
					bootSessionMarkerProvider = AndroidBootSessionMarkerProvider(applicationContext),
					biometricKeyCleanup = keyProvider::deleteSecretKey,
				)).also { repository = it }
			}
		}
	}

	private fun requireMainProcess(context: Context) {
		val processName = MastodonApp.getCurrentProcessName(context)
		check(isMainProcess(context.packageName, processName)) {
			"Security repository is available only in the main process"
		}
	}

	internal fun isMainProcess(packageName: String, processName: String?): Boolean =
		packageName == processName
}
