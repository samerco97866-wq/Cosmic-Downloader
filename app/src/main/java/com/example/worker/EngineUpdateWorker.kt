package com.example.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MiqassApp
import com.example.data.engine.EngineUpdateResult
import java.util.concurrent.TimeUnit

class EngineUpdateWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val container = (applicationContext as MiqassApp).container
    val (res, _) = container.ytDlpEngine.updateEngine()
    return when (res) {
      EngineUpdateResult.UPDATED,
      EngineUpdateResult.ALREADY_UP_TO_DATE -> {
        container.preferencesRepository.setLastEngineUpdateMillis(System.currentTimeMillis())
        Result.success()
      }
      EngineUpdateResult.FAILED -> Result.retry()
    }
  }

  companion object {
    private const val WORK_NAME = "miqass_ytdlp_auto_update"

    fun schedule(context: Context, enabled: Boolean, wifiOnly: Boolean) {
      runCatching {
        val wm = WorkManager.getInstance(context)
        if (!enabled) {
          wm.cancelUniqueWork(WORK_NAME)
          return
        }
        val constraints =
          Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val request =
          PeriodicWorkRequestBuilder<EngineUpdateWorker>(3, TimeUnit.DAYS)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(
          WORK_NAME,
          ExistingPeriodicWorkPolicy.UPDATE,
          request,
        )
      }
    }
  }
}
