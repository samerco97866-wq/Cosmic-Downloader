package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.MiqassApp
import com.example.R
import com.example.domain.model.ActiveDownloadItem
import com.example.domain.model.DownloadTaskStatus
import com.example.domain.model.ProcessingStage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

/**
 * Grouped Foreground Service acting as a pure consumer of `DownloadCoordinator.tasks`:
 * - Posts ONE group summary notification (holding the foreground service lock + bulk actions).
 * - Posts ONE individual child notification per active/queued/paused/waiting download with
 *   exact 0.1% progress, speed, remaining time, FFmpeg stage, and independent Pause/Resume/Cancel.
 * - Throttles updates per notification ID so Android SystemUI never drops grouped updates.
 */
class DownloadForegroundService : Service() {

  companion object {
    const val CHANNEL_ID = "cosmic_downloads_channel"
    const val GROUP_KEY = "com.example.DOWNLOAD_QUEUE"
    const val SUMMARY_NOTIF_ID = 4100
    const val ACTION_CANCEL_TASK = "com.example.action.CANCEL_TASK"
    const val ACTION_PAUSE_TASK = "com.example.action.PAUSE_TASK"
    const val ACTION_RESUME_TASK = "com.example.action.RESUME_TASK"
    const val ACTION_PAUSE_ALL = "com.example.action.PAUSE_ALL"
    const val ACTION_RESUME_ALL = "com.example.action.RESUME_ALL"
    const val ACTION_CANCEL_ALL = "com.example.action.CANCEL_ALL"
    const val EXTRA_TASK_ID = "extra_task_id"

    private const val SUMMARY_THROTTLE_MS = 450L
    private const val CHILD_THROTTLE_MS = 400L

    /** Stable positive notification ID guaranteed not to collide with SUMMARY_NOTIF_ID (4100). */
    fun taskNotificationId(taskId: String): Int {
      val positive = taskId.hashCode().and(0x7FFFFFFF)
      return 10_000 + (positive % 900_000)
    }
  }

  private lateinit var notificationManager: NotificationManager
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var observerJob: Job? = null
  private var wakeLock: PowerManager.WakeLock? = null

  private val lastChildUpdateMs = HashMap<String, Long>()
  private val lastChildSignature = HashMap<String, String>()
  private val activeChildNotifIds = HashSet<Int>()
  private val postedTerminalIds = HashSet<String>()
  private var lastSummaryUpdateMs = 0L
  private var lastSummarySignature = ""

  override fun onCreate() {
    super.onCreate()
    notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    createNotificationChannel()

    val coordinator = (application as MiqassApp).container.downloadCoordinator
    observerJob =
      serviceScope.launch {
        coordinator.tasks.collectLatest { tasks ->
          syncFromSingleSourceOfTruth(tasks)
        }
      }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val coordinator = (application as MiqassApp).container.downloadCoordinator
    when (intent?.action) {
      ACTION_CANCEL_TASK -> {
        intent.getStringExtra(EXTRA_TASK_ID)?.let { coordinator.cancel(it) }
        return START_NOT_STICKY
      }
      ACTION_PAUSE_TASK -> {
        intent.getStringExtra(EXTRA_TASK_ID)?.let { coordinator.pause(it) }
        return START_STICKY
      }
      ACTION_RESUME_TASK -> {
        ensureForegroundStarted(coordinator.tasks.value)
        intent.getStringExtra(EXTRA_TASK_ID)?.let { coordinator.resume(it) }
        return START_STICKY
      }
      ACTION_PAUSE_ALL -> {
        coordinator.pauseAll()
        return START_STICKY
      }
      ACTION_RESUME_ALL -> {
        ensureForegroundStarted(coordinator.tasks.value)
        coordinator.resumeAll()
        return START_STICKY
      }
      ACTION_CANCEL_ALL -> {
        coordinator.cancelAll()
        return START_NOT_STICKY
      }
    }

    ensureForegroundStarted(coordinator.tasks.value)
    return START_STICKY
  }

  private fun ensureForegroundStarted(tasks: List<ActiveDownloadItem>) {
    val summary = buildSummaryNotification(tasks)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      startForeground(
        SUMMARY_NOTIF_ID,
        summary,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
      )
    } else {
      startForeground(SUMMARY_NOTIF_ID, summary)
    }
  }

  private suspend fun syncFromSingleSourceOfTruth(tasks: List<ActiveDownloadItem>) {
    val now = System.currentTimeMillis()

    // 1. One-shot completion/failure notifications
    tasks.forEach { item ->
      if ((item.status == DownloadTaskStatus.COMPLETED || item.status == DownloadTaskStatus.FAILED) &&
        postedTerminalIds.add(item.id)
      ) {
        if (item.status == DownloadTaskStatus.COMPLETED) {
          postCompletionNotification(item)
        } else {
          postFailureNotification(item)
        }
      } else if (item.status != DownloadTaskStatus.COMPLETED && item.status != DownloadTaskStatus.FAILED) {
        postedTerminalIds.remove(item.id)
      }
    }

    val ongoingQueue =
      tasks.filter {
        it.status == DownloadTaskStatus.DOWNLOADING ||
          it.status == DownloadTaskStatus.PROCESSING ||
          it.status == DownloadTaskStatus.STARTING ||
          it.status == DownloadTaskStatus.QUEUED
      }

    val pausedOrWaiting =
      tasks.filter {
        it.status == DownloadTaskStatus.PAUSED || it.status == DownloadTaskStatus.WAITING_FOR_NETWORK
      }

    val visibleChildren = ongoingQueue + pausedOrWaiting
    val desiredChildNotifIds = HashSet<Int>(visibleChildren.size)

    // 2. Post/update individual progress notification per visible queue item
    visibleChildren.forEach { item ->
      val childId = taskNotificationId(item.id)
      desiredChildNotifIds.add(childId)
      val sig = "${item.status.name}:${item.processingStage.name}:${item.queueOrder}"
      val lastSig = lastChildSignature[item.id]
      val lastMs = lastChildUpdateMs[item.id] ?: 0L
      val stateChanged = sig != lastSig
      if (stateChanged || now - lastMs >= CHILD_THROTTLE_MS) {
        lastChildSignature[item.id] = sig
        lastChildUpdateMs[item.id] = now
        notificationManager.notify(childId, buildChildNotification(item))
      }
    }

    // 3. Remove any child notification that completed, failed, was cancelled, or moved to Trash
    val staleIds = activeChildNotifIds.filterNot { it in desiredChildNotifIds }
    staleIds.forEach { staleId -> notificationManager.cancel(staleId) }
    activeChildNotifIds.clear()
    activeChildNotifIds.addAll(desiredChildNotifIds)

    val visibleTaskIds = visibleChildren.mapTo(HashSet()) { it.id }
    lastChildSignature.keys.retainAll(visibleTaskIds)
    lastChildUpdateMs.keys.retainAll(visibleTaskIds)

    // 4. Summary notification & WakeLock lifecycle
    if (ongoingQueue.isNotEmpty()) {
      acquireWakeLockIfNeeded()
      val summarySig =
        "${ongoingQueue.size}:${pausedOrWaiting.size}:${ongoingQueue.count { it.status == DownloadTaskStatus.DOWNLOADING }}:${ongoingQueue.count { it.status == DownloadTaskStatus.QUEUED }}"
      if (summarySig != lastSummarySignature || now - lastSummaryUpdateMs >= SUMMARY_THROTTLE_MS) {
        lastSummarySignature = summarySig
        lastSummaryUpdateMs = now
        notificationManager.notify(SUMMARY_NOTIF_ID, buildSummaryNotification(tasks))
      }
      return
    }

    releaseWakeLockIfHeld()

    if (pausedOrWaiting.isNotEmpty()) {
      stopForeground(STOP_FOREGROUND_DETACH)
      lastSummarySignature = "paused:${pausedOrWaiting.size}"
      notificationManager.notify(SUMMARY_NOTIF_ID, buildSummaryNotification(tasks))
    } else {
      delay(250L)
      activeChildNotifIds.forEach { notificationManager.cancel(it) }
      activeChildNotifIds.clear()
      lastSummarySignature = ""
      stopForeground(STOP_FOREGROUND_REMOVE)
      stopSelf()
    }
  }

  private fun acquireWakeLockIfNeeded() {
    try {
      if (wakeLock == null) {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock =
          pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CosmicDownloader:DownloadWakeLock").apply {
            setReferenceCounted(false)
          }
      }
      if (wakeLock?.isHeld == false) {
        wakeLock?.acquire(60 * 60 * 1000L) // Safety cap: 1 hour per active session
      }
    } catch (_: Exception) {}
  }

  private fun releaseWakeLockIfHeld() {
    try {
      if (wakeLock?.isHeld == true) {
        wakeLock?.release()
      }
    } catch (_: Exception) {}
  }

  private fun buildSummaryNotification(tasks: List<ActiveDownloadItem>): Notification {
    val openAppIntent =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val runningList =
      tasks.filter {
        it.status == DownloadTaskStatus.DOWNLOADING ||
          it.status == DownloadTaskStatus.PROCESSING ||
          it.status == DownloadTaskStatus.STARTING
      }
    val queuedCount = tasks.count { it.status == DownloadTaskStatus.QUEUED }
    val pausedCount = tasks.count { it.status == DownloadTaskStatus.PAUSED }
    val waitingCount = tasks.count { it.status == DownloadTaskStatus.WAITING_FOR_NETWORK }

    val summaryText =
      when {
        runningList.isNotEmpty() || queuedCount > 0 ->
          getString(R.string.notif_group_summary_active, runningList.size, queuedCount)
        waitingCount > 0 -> getString(R.string.notif_group_summary_waiting, waitingCount)
        pausedCount > 0 -> getString(R.string.notif_group_summary_paused, pausedCount)
        else -> getString(R.string.notif_preparing)
      }

    val isOngoing = runningList.isNotEmpty() || queuedCount > 0
    val combinedProgress =
      if (runningList.isNotEmpty()) {
        val avgPct = runningList.map { it.progressPercent.coerceIn(0f, 100f) }.average().toFloat()
        (avgPct * 10f).roundToInt().coerceIn(0, 1000)
      } else {
        0
      }

    val builder =
      NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(
          if (isOngoing) android.R.drawable.stat_sys_download
          else android.R.drawable.ic_media_pause
        )
        .setContentTitle(getString(R.string.app_name))
        .setContentText(summaryText)
        .setGroup(GROUP_KEY)
        .setGroupSummary(true)
        .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
        .setOnlyAlertOnce(true)
        .setOngoing(isOngoing)
        .setSilent(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setContentIntent(openAppIntent)

    if (runningList.isNotEmpty()) {
      val indeterminate = runningList.all { it.progressPercent <= 0f }
      builder.setProgress(1000, if (indeterminate) 0 else combinedProgress, indeterminate)
    }

    if (runningList.isNotEmpty() || queuedCount > 0) {
      builder.addAction(
        android.R.drawable.ic_media_pause,
        getString(R.string.btn_pause_all),
        bulkActionPendingIntent(ACTION_PAUSE_ALL, 9001),
      )
    }
    if (pausedCount > 0 || waitingCount > 0) {
      builder.addAction(
        android.R.drawable.ic_media_play,
        getString(R.string.btn_resume_all),
        bulkActionPendingIntent(ACTION_RESUME_ALL, 9002),
      )
    }
    if (isOngoing || pausedCount > 0 || waitingCount > 0) {
      builder.addAction(
        android.R.drawable.ic_menu_close_clear_cancel,
        getString(R.string.btn_cancel_all),
        bulkActionPendingIntent(ACTION_CANCEL_ALL, 9003),
      )
    }

    return builder.build()
  }

  private fun buildChildNotification(item: ActiveDownloadItem): Notification {
    val openAppIntent =
      PendingIntent.getActivity(
        this,
        taskNotificationId(item.id),
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val pctText = item.formattedPercent()
    val scaledProgress = (item.progressPercent * 10f).roundToInt().coerceIn(0, 1000)

    val statusLine =
      when (item.status) {
        DownloadTaskStatus.STARTING -> getString(R.string.state_starting)
        DownloadTaskStatus.QUEUED -> getString(R.string.state_queued)
        DownloadTaskStatus.PROCESSING -> {
          val stageLabel =
            when (item.processingStage) {
              ProcessingStage.CONVERTING -> getString(R.string.stage_converting)
              ProcessingStage.TRIMMING -> getString(R.string.stage_trimming)
              ProcessingStage.SAVING -> getString(R.string.stage_saving)
              else -> getString(R.string.stage_merging)
            }
          "$stageLabel ($pctText)"
        }
        DownloadTaskStatus.DOWNLOADING -> {
          val speedPart = if (item.speedText.isNotBlank()) " • ${item.speedText}" else ""
          val etaPart =
            if (item.etaSeconds > 0L) " • ${getString(R.string.eta_remaining, item.formattedEta())}"
            else ""
          "$pctText$speedPart$etaPart"
        }
        DownloadTaskStatus.PAUSED -> "$pctText • ${getString(R.string.state_paused)}"
        DownloadTaskStatus.WAITING_FOR_NETWORK -> "$pctText • ${getString(R.string.state_waiting_network)}"
        else -> getString(R.string.notif_preparing)
      }

    val isOngoing =
      item.status == DownloadTaskStatus.STARTING ||
        item.status == DownloadTaskStatus.QUEUED ||
        item.status == DownloadTaskStatus.DOWNLOADING ||
        item.status == DownloadTaskStatus.PROCESSING

    val baseReqCode = taskNotificationId(item.id) * 10

    val builder =
      NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(
          if (item.status == DownloadTaskStatus.PAUSED || item.status == DownloadTaskStatus.WAITING_FOR_NETWORK) {
            android.R.drawable.ic_media_pause
          } else {
            android.R.drawable.stat_sys_download
          }
        )
        .setContentTitle(item.title)
        .setContentText(statusLine)
        .setSubText(item.actualQualityLabel ?: item.formatLabel)
        .setGroup(GROUP_KEY)
        .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
        .setSortKey(item.queueOrder.toString().padStart(16, '0'))
        .setOnlyAlertOnce(true)
        .setOngoing(isOngoing)
        .setSilent(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setContentIntent(openAppIntent)

    val indeterminate =
      (item.status == DownloadTaskStatus.STARTING && item.progressPercent <= 0f) ||
        (item.status == DownloadTaskStatus.QUEUED && item.progressPercent <= 0f)
    builder.setProgress(1000, if (indeterminate) 0 else scaledProgress, indeterminate)

    when (item.status) {
      DownloadTaskStatus.STARTING,
      DownloadTaskStatus.QUEUED,
      DownloadTaskStatus.DOWNLOADING -> {
        builder.addAction(
          android.R.drawable.ic_media_pause,
          getString(R.string.btn_pause),
          serviceActionPendingIntent(ACTION_PAUSE_TASK, item.id, baseReqCode + 1),
        )
        builder.addAction(
          android.R.drawable.ic_menu_close_clear_cancel,
          getString(R.string.btn_cancel),
          serviceActionPendingIntent(ACTION_CANCEL_TASK, item.id, baseReqCode + 2),
        )
      }
      DownloadTaskStatus.PAUSED,
      DownloadTaskStatus.WAITING_FOR_NETWORK -> {
        builder.addAction(
          android.R.drawable.ic_media_play,
          getString(R.string.btn_resume),
          serviceActionPendingIntent(ACTION_RESUME_TASK, item.id, baseReqCode + 3),
        )
        builder.addAction(
          android.R.drawable.ic_menu_close_clear_cancel,
          getString(R.string.btn_cancel),
          serviceActionPendingIntent(ACTION_CANCEL_TASK, item.id, baseReqCode + 2),
        )
      }
      DownloadTaskStatus.PROCESSING -> {
        builder.addAction(
          android.R.drawable.ic_menu_close_clear_cancel,
          getString(R.string.btn_cancel),
          serviceActionPendingIntent(ACTION_CANCEL_TASK, item.id, baseReqCode + 2),
        )
      }
      else -> Unit
    }

    return builder.build()
  }

  private fun serviceActionPendingIntent(
    actionName: String,
    taskId: String,
    requestCode: Int,
  ): PendingIntent {
    val intent =
      Intent(this, DownloadForegroundService::class.java).apply {
        action = actionName
        putExtra(EXTRA_TASK_ID, taskId)
      }
    return PendingIntent.getService(
      this,
      requestCode.absoluteValue,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  private fun bulkActionPendingIntent(actionName: String, requestCode: Int): PendingIntent {
    val intent = Intent(this, DownloadForegroundService::class.java).apply { action = actionName }
    return PendingIntent.getService(
      this,
      requestCode,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  private fun postCompletionNotification(item: ActiveDownloadItem) {
    val notifId = taskNotificationId(item.id)
    val openIntent =
      item.savedUri?.let { uriStr ->
        Intent(Intent.ACTION_VIEW).apply {
          setDataAndType(Uri.parse(uriStr), item.mimeType ?: "*/*")
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      } ?: Intent(this, MainActivity::class.java)

    val pending =
      PendingIntent.getActivity(
        this,
        notifId,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val notif =
      NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download_done)
        .setContentTitle(getString(R.string.notif_complete_title))
        .setContentText("${item.title} (${item.formatLabel})")
        .setSubText(getString(R.string.app_name))
        .setAutoCancel(true)
        .setContentIntent(pending)
        .build()

    notificationManager.notify(notifId, notif)
  }

  private fun postFailureNotification(item: ActiveDownloadItem) {
    val notifId = taskNotificationId(item.id)
    val openApp =
      PendingIntent.getActivity(
        this,
        notifId,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val notif =
      NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_notify_error)
        .setContentTitle(getString(R.string.notif_failed_title))
        .setContentText(item.title)
        .setSubText(getString(R.string.app_name))
        .setAutoCancel(true)
        .setContentIntent(openApp)
        .build()
    notificationManager.notify(notifId, notif)
  }

  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel =
        NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
          )
          .apply { description = getString(R.string.notif_channel_desc) }
      notificationManager.createNotificationChannel(channel)
    }
  }

  override fun onDestroy() {
    observerJob?.cancel()
    serviceScope.cancel()
    releaseWakeLockIfHeld()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null
}
