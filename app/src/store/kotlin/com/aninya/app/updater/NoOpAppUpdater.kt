package com.aninya.app.updater

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Заглушка автоапдейтера для `store`-флейвора (RuStore / F-Droid обновляют приложение сами).
 */
@Singleton
class NoOpAppUpdater @Inject constructor() : AppUpdater {

    override val isSupported: Boolean = false

    override suspend fun checkForUpdate(
        repoSlug: String,
        currentVersion: String,
    ): AppResult<AppUpdateInfo?> = AppResult.Success(null)

    override suspend fun downloadAndInstall(
        update: AppUpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): AppResult<Unit> = AppResult.Error(
        AppError.Unknown(appText(TextRes.string.aninya_the_app_store_manages_updates_for_this)),
    )
}
