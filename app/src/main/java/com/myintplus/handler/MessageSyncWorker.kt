package com.myintplus.handler

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.multiprocess.RemoteWorkManager
import com.myintplus.AngApplication
import com.myintplus.AppConfig
import com.myintplus.core.LauncherManager
import com.myintplus.helper.MessageHelper
import com.myintplus.util.LogUtil
import java.util.concurrent.TimeUnit

class MessageSyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            if (!MmkvManager.isSignedIn()) {
                return Result.success()
            }
            val summary = SupabaseMessagingManager.syncAllForUser(
                context = applicationContext,
                postNotifications = true,
            )
            if (summary.removedSelectedServer) {
                LauncherManager.stopService(applicationContext)
            } else if (summary.updatedSelectedConnection) {
                LauncherManager.restartService(applicationContext)
            }
            MessageHelper.sendMsg2UI(
                applicationContext,
                AppConfig.MSG_MESSAGES_SYNCED,
                summary.serversChanged.toString(),
            )
            Result.success()
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "MessageSyncWorker: periodic sync error", e)
            Result.retry()
        }
    }

    companion object {
        fun schedule(context: Context = AngApplication.application) {
            if (!MmkvManager.isSignedIn() || !CloudSyncConfig.isConfigured()) {
                return
            }
            val request = PeriodicWorkRequestBuilder<MessageSyncWorker>(
                AppConfig.MESSAGE_SYNC_INTERVAL_MINUTES,
                TimeUnit.MINUTES,
            )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .addTag(AppConfig.MESSAGE_SYNC_TASK_NAME)
                .build()

            RemoteWorkManager.getInstance(context).enqueueUniquePeriodicWork(
                AppConfig.MESSAGE_SYNC_TASK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        fun cancel(context: Context = AngApplication.application) {
            RemoteWorkManager.getInstance(context).cancelUniqueWork(AppConfig.MESSAGE_SYNC_TASK_NAME)
        }
    }
}
