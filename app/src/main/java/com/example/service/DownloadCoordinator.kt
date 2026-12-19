package com.example.service

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.engine.EngineResult
import com.example.data.engine.NetworkMonitor
import com.example.data.engine.SavedMediaResult
import com.example.data.engine.YtDlpEngine
import com.example.data.local.DownloadHistoryEntity
import com.example.data.local.DownloadHistoryRepository
import com.example.data.local.DownloadTaskDao
import com.example.data.local.DownloadTaskEntity
import com.example.domain.model.ActiveDownloadItem
import com.example.domain.model.AudioFormatOption
import com.example.domain.model.AudioFormatType
import com.example.domain.model.DetectedPlatform
import com.example.domain.model.DownloadError
import com.example.domain.model.DownloadTaskStatus
import com.example.domain.model.MediaFormatUtils
import com.example.domain.model.MediaInfo
import com.example.domain.model.PlatformRegistry
import com.example.domain.model.ProcessingStage
import com.example.domain.model.QualityFallbackResolver
import com.example.domain.model.TimeSegment
import com.example.domain.model.VideoQualityOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class DownloadRequestSpec(
  val id: String = UUID.randomUUID().toString(),
  val url: String,
  val title: String,
  val platform: DetectedPlatform,
  val platformLabel: String,
  val thumbnailUrl: String?,
  val isAudio: Boolean,
  val videoOption: VideoQualityOption?,
  val audioOption: AudioFormatOption?,
  val infoJsonPath: String? = null,
  val segment: TimeSegment,
  val requestedQualityLabel: String? = null,
  val actualQualityLabel: String? = null,
  val groupId: String? = null,
  val groupTitle: String? = null,
)

typealias TaskDownloadExecutor =
  suspend (
    entity: DownloadTaskEntity,
    maxConcurrentDownloads: Int,
    onProgress: (percent: Float, etaSeconds: Long, speedText: String, stage: ProcessingStage) -> Unit,
  ) -> EngineResult<SavedMediaResult>

/**
 * Multi-download concurrent queue manager:
 * - Runs up to `maxConcurrentDownloads` (default 2, configurable 1..5) separate yt-dlp processes
 *   simultaneously, each keyed by its unique `entity.id`.
 * - Single source of truth (`tasks` StateFlow backed by Room `download_tasks`) feeding both
 *   the in-app UI and the grouped foreground notification.
 * - Preserves deterministic `queueOrder` across restarts, `moveToTop()`, and network drop/return.
 */
class DownloadCoordinator(
  private val context: Context,
  private val engine: YtDlpEngine,
  private val historyRepository: DownloadHistoryRepository,
  private val taskDao: DownloadTaskDao,
  private val networkMonitor: NetworkMonitor,
  maxConcurrentFlow: Flow<Int>? = null,
  private val autoStartService: Boolean = true,
  private val enableAutoRetry: Boolean = true,
  private val customInfoResolver: (suspend (String) -> EngineResult<MediaInfo>)? = null,
  private val customExecutor: TaskDownloadExecutor? = null,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val schedulerLock = Any()
  private val inMemoryEntities = ConcurrentHashMap<String, DownloadTaskEntity>()
  private val runningJobs = ConcurrentHashMap<String, Job>()
  private val pausedIds = ConcurrentHashMap.newKeySet<String>()
  private val cancelledIds = ConcurrentHashMap.newKeySet<String>()
  private val networkInterruptedIds = ConcurrentHashMap.newKeySet<String>()
  private val nextOrder = AtomicLong(System.currentTimeMillis())
  private val maxConcurrentRef = AtomicInteger(DEFAULT_MAX_CONCURRENT)

  private val _tasks = MutableStateFlow<List<ActiveDownloadItem>>(emptyList())
  val tasks: StateFlow<List<ActiveDownloadItem>> = _tasks.asStateFlow()

  private val _maxConcurrent = MutableStateFlow(DEFAULT_MAX_CONCURRENT)
  val maxConcurrent: StateFlow<Int> = _maxConcurrent.asStateFlow()

  var onTaskUpdated: ((ActiveDownloadItem) -> Unit)? = null
  var onQueueEmpty: (() -> Unit)? = null

  companion object {
    const val DEFAULT_MAX_CONCURRENT = 2
    const val MIN_CONCURRENT = 1
    const val MAX_CONCURRENT = 5
  }

  init {
    // Observe configurable concurrency limit from DataStore if provided
    if (maxConcurrentFlow != null) {
      scope.launch {
        maxConcurrentFlow.collectLatest { limit ->
          setMaxConcurrentDownloads(limit)
        }
      }
    }

    // 1. Restore persisted tasks from Room across app/process restarts in queueOrder
    scope.launch {
      val savedEntities = taskDao.getAllOnce()
      if (savedEntities.isNotEmpty()) {
        val online = networkMonitor.checkCurrentlyOnline()
        val maxExistingOrder = savedEntities.maxOfOrNull { it.queueOrder } ?: 0L
        if (maxExistingOrder >= nextOrder.get()) {
          nextOrder.set(maxExistingOrder + 1L)
        }
        val restoredNew =
          savedEntities
            .filterNot { inMemoryEntities.containsKey(it.id) || cancelledIds.contains(it.id) }
            .map { entity ->
              val currentStatus =
                runCatching { DownloadTaskStatus.valueOf(entity.statusName) }
                  .getOrDefault(DownloadTaskStatus.FAILED)
              val nextStatus =
                when (currentStatus) {
                  DownloadTaskStatus.STARTING,
                  DownloadTaskStatus.DOWNLOADING,
                  DownloadTaskStatus.PROCESSING,
                  DownloadTaskStatus.QUEUED ->
                    if (online) DownloadTaskStatus.QUEUED else DownloadTaskStatus.WAITING_FOR_NETWORK
                  else -> currentStatus
                }
              val updated =
                if (nextStatus != currentStatus) {
                  entity.copy(
                    statusName = nextStatus.name,
                    updatedAtMillis = System.currentTimeMillis(),
                  ).also { taskDao.upsert(it) }
                } else {
                  entity
                }
              val prev = inMemoryEntities.putIfAbsent(updated.id, updated)
              if (prev == null) updated.toActiveItem() else null
            }
            .filterNotNull()
        if (restoredNew.isNotEmpty()) {
          _tasks.update { existing ->
            val existingIds = existing.mapTo(HashSet()) { it.id }
            val uniqueRestored = restoredNew.filterNot { it.id in existingIds }
            if (uniqueRestored.isEmpty()) existing else sortTasks(existing + uniqueRestored)
          }
          dispatchQueue()
        }
      }
    }

    // 2. Watch real-time network connectivity for automatic pause & ordered resume
    scope.launch {
      networkMonitor.isOnline.collectLatest { online ->
        if (!online) {
          handleNetworkLost()
        } else {
          handleNetworkRestored()
        }
      }
    }
  }

  fun setMaxConcurrentDownloads(limit: Int) {
    val coerced = limit.coerceIn(MIN_CONCURRENT, MAX_CONCURRENT)
    maxConcurrentRef.set(coerced)
    _maxConcurrent.value = coerced
    dispatchQueue()
  }

  internal fun closeForTest() {
    scope.cancel()
  }

  private fun handleNetworkLost() {
    val toInterrupt =
      synchronized(schedulerLock) {
        _tasks.value
          .filter {
            it.status == DownloadTaskStatus.STARTING ||
              it.status == DownloadTaskStatus.DOWNLOADING ||
              it.status == DownloadTaskStatus.QUEUED
          }
          .map { it.id to (it.status == DownloadTaskStatus.STARTING || it.status == DownloadTaskStatus.DOWNLOADING) }
      }
    toInterrupt.forEach { (id, wasRunning) ->
      if (wasRunning) {
        networkInterruptedIds.add(id)
        engine.cancelProcess(id)
        cancelActiveJob(id)
      }
      updateTask(id) {
        it.copy(
          status = DownloadTaskStatus.WAITING_FOR_NETWORK,
          processingStage = ProcessingStage.NONE,
          speedText = "",
        )
      }
    }
  }

  private fun handleNetworkRestored() {
    val waitingOrdered =
      synchronized(schedulerLock) {
        _tasks.value
          .filter { it.status == DownloadTaskStatus.WAITING_FOR_NETWORK && !pausedIds.contains(it.id) && !cancelledIds.contains(it.id) }
          .sortedBy { it.queueOrder }
      }
    if (waitingOrdered.isEmpty()) return
    waitingOrdered.forEach { item ->
      networkInterruptedIds.remove(item.id)
      updateTask(item.id) {
        it.copy(
          status = DownloadTaskStatus.QUEUED,
          processingStage = ProcessingStage.NONE,
        )
      }
    }
    dispatchQueue()
  }

  fun enqueue(spec: DownloadRequestSpec): DownloadTaskStatus {
    val now = System.currentTimeMillis()
    val order =
      synchronized(schedulerLock) {
        val currentMax = _tasks.value.maxOfOrNull { it.queueOrder } ?: 0L
        val candidate = maxOf(nextOrder.incrementAndGet(), currentMax + 1L)
        nextOrder.set(candidate)
        candidate
      }

    val formatLabel =
      if (spec.isAudio) spec.audioOption?.format?.label ?: "Audio"
      else spec.videoOption?.label ?: "Video"

    val formatSelector =
      if (spec.isAudio) spec.audioOption?.sourceFormatId
      else spec.videoOption?.formatSelector

    val preferredContainer =
      if (spec.isAudio) spec.audioOption?.format?.extension ?: "mp3"
      else spec.videoOption?.preferredContainer ?: "mp4"

    val isDirectHttp =
      if (spec.isAudio) spec.audioOption?.isDirectHttp ?: false
      else spec.videoOption?.isDirectHttp ?: false

    val segmentLabel =
      if (spec.segment.enabled && spec.segment.endSeconds > spec.segment.startSeconds) {
        "${MediaFormatUtils.formatDurationHms(spec.segment.startSeconds)} - ${MediaFormatUtils.formatDurationHms(spec.segment.endSeconds)}"
      } else {
        null
      }

    val isOptimistic =
      if (spec.isAudio) spec.audioOption?.isOptimistic == true || spec.audioOption?.sourceFormatId.isNullOrBlank()
      else spec.videoOption?.isOptimistic == true || spec.videoOption?.formatSelector.isNullOrBlank()

    val requestedQualityLabel = spec.requestedQualityLabel ?: formatLabel
    val actualQualityLabel =
      spec.actualQualityLabel ?: if (!isOptimistic) formatLabel else null

    val online = networkMonitor.checkCurrentlyOnline()
    val initialStatus =
      if (online) DownloadTaskStatus.QUEUED else DownloadTaskStatus.WAITING_FOR_NETWORK

    val workDirPath = engine.getPersistentWorkDir(spec.id).absolutePath
    val entity =
      DownloadTaskEntity(
        id = spec.id,
        sourceUrl = spec.url,
        title = spec.title,
        platformKey = spec.platform.key,
        platformName = spec.platformLabel,
        thumbnailUrl = spec.thumbnailUrl,
        isAudio = spec.isAudio,
        formatLabel = formatLabel,
        videoHeight = spec.videoOption?.height ?: 720,
        formatSelector = if (isOptimistic) null else formatSelector,
        audioFormatName = spec.audioOption?.format?.name,
        preferredContainer = preferredContainer,
        isDirectHttp = isDirectHttp,
        infoJsonPath = spec.infoJsonPath,
        segmentEnabled = spec.segment.enabled,
        segmentStartSec = spec.segment.startSeconds,
        segmentEndSec = spec.segment.endSeconds,
        segmentAccurateCuts = spec.segment.accurateCuts,
        segmentLabel = segmentLabel,
        progressPercent = 0f,
        speedText = "",
        etaSeconds = 0L,
        statusName = initialStatus.name,
        queueOrder = order,
        enqueuedAtMillis = now,
        tapToFirstProgressMs = null,
        savedUri = null,
        displayPath = null,
        mimeType = null,
        verifiedMediaInfo = null,
        errorKind = null,
        errorDetail = null,
        rawErrorDetails = null,
        workDirPath = workDirPath,
        requestedQualityLabel = requestedQualityLabel,
        actualQualityLabel = actualQualityLabel,
        groupId = spec.groupId,
        groupTitle = spec.groupTitle,
      )

    Log.d(
      "CosmicDownload",
      "enqueue id=${spec.id} audio=${spec.isAudio} h=${entity.videoHeight} opt=$isOptimistic req='$requestedQualityLabel' act='$actualQualityLabel' sel='${entity.formatSelector}' infoJson=${spec.infoJsonPath != null} status=$initialStatus",
    )

    inMemoryEntities[spec.id] = entity
    val item = entity.toActiveItem()
    _tasks.update { sortTasks(it + item) }
    onTaskUpdated?.invoke(item)

    scope.launch {
      taskDao.upsert(entity)
    }

    if (online) {
      dispatchQueue()
    }
    return _tasks.value.firstOrNull { it.id == spec.id }?.status ?: initialStatus
  }

  /**
   * Moves a queued, paused, or network-waiting item to the very front of the queue so it is
   * started next as soon as a download slot is available.
   */
  fun moveToTop(id: String) {
    val newOrder =
      synchronized(schedulerLock) {
        val current = _tasks.value
        val target = current.firstOrNull { it.id == id } ?: return
        if (target.status == DownloadTaskStatus.COMPLETED ||
          target.status == DownloadTaskStatus.CANCELLED ||
          target.status == DownloadTaskStatus.FAILED
        ) {
          return
        }
        val minOrder =
          current
            .filter {
              it.id != id && it.status.isPendingOrActive()
            }
            .minOfOrNull { it.queueOrder }
            ?: target.queueOrder
        minOrder - 1L
      }
    updateTask(id) { it.copy(queueOrder = newOrder) }
    dispatchQueue()
  }

  fun pause(id: String) {
    pausedIds.add(id)
    networkInterruptedIds.remove(id)
    engine.cancelProcess(id)
    cancelActiveJob(id)
    updateTask(id) {
      it.copy(
        status = DownloadTaskStatus.PAUSED,
        processingStage = ProcessingStage.NONE,
        speedText = "",
      )
    }
    dispatchQueue()
    checkQueueEmptyAndNotify()
  }

  fun pauseAll() {
    val targets =
      synchronized(schedulerLock) {
        _tasks.value
          .filter {
            it.status == DownloadTaskStatus.STARTING ||
              it.status == DownloadTaskStatus.DOWNLOADING ||
              it.status == DownloadTaskStatus.QUEUED ||
              it.status == DownloadTaskStatus.WAITING_FOR_NETWORK
          }
          .map { it.id }
      }
    targets.forEach { id ->
      pausedIds.add(id)
      networkInterruptedIds.remove(id)
      engine.cancelProcess(id)
      cancelActiveJob(id)
      updateTask(id) {
        it.copy(
          status = DownloadTaskStatus.PAUSED,
          processingStage = ProcessingStage.NONE,
          speedText = "",
        )
      }
    }
    checkQueueEmptyAndNotify()
  }

  fun resume(id: String) {
    pausedIds.remove(id)
    cancelledIds.remove(id)
    networkInterruptedIds.remove(id)
    val nextStatus =
      if (networkMonitor.checkCurrentlyOnline()) DownloadTaskStatus.QUEUED
      else DownloadTaskStatus.WAITING_FOR_NETWORK
    updateTask(id) {
      it.copy(
        status = nextStatus,
        processingStage = ProcessingStage.NONE,
        enqueuedAtMillis = System.currentTimeMillis(),
        error = null,
        rawErrorDetails = null,
      )
    }
    if (nextStatus == DownloadTaskStatus.QUEUED) {
      dispatchQueue()
    }
  }

  fun resumeAll() {
    val online = networkMonitor.checkCurrentlyOnline()
    val targets =
      synchronized(schedulerLock) {
        _tasks.value
          .filter {
            it.status == DownloadTaskStatus.PAUSED ||
              it.status == DownloadTaskStatus.WAITING_FOR_NETWORK
          }
          .sortedBy { it.queueOrder }
          .map { it.id }
      }
    val nextStatus = if (online) DownloadTaskStatus.QUEUED else DownloadTaskStatus.WAITING_FOR_NETWORK
    targets.forEach { id ->
      pausedIds.remove(id)
      cancelledIds.remove(id)
      networkInterruptedIds.remove(id)
      updateTask(id) {
        it.copy(
          status = nextStatus,
          processingStage = ProcessingStage.NONE,
          enqueuedAtMillis = System.currentTimeMillis(),
          error = null,
          rawErrorDetails = null,
        )
      }
    }
    if (online && targets.isNotEmpty()) {
      dispatchQueue()
    }
  }

  fun retry(id: String) {
    resume(id)
  }

  fun cancel(id: String) {
    cancelledIds.add(id)
    pausedIds.remove(id)
    networkInterruptedIds.remove(id)
    engine.cancelProcess(id)
    cancelActiveJob(id)
    engine.deletePersistentWorkDir(id)
    updateTask(id) {
      it.copy(
        status = DownloadTaskStatus.CANCELLED,
        processingStage = ProcessingStage.NONE,
        speedText = "",
      )
    }
    dispatchQueue()
    checkQueueEmptyAndNotify()
  }

  fun cancelAll() {
    val targets =
      synchronized(schedulerLock) {
        _tasks.value
          .filter { it.status.isPendingOrActive() }
          .map { it.id }
      }
    targets.forEach { id ->
      cancelledIds.add(id)
      pausedIds.remove(id)
      networkInterruptedIds.remove(id)
      engine.cancelProcess(id)
      cancelActiveJob(id)
      engine.deletePersistentWorkDir(id)
      updateTask(id) {
        it.copy(
          status = DownloadTaskStatus.CANCELLED,
          processingStage = ProcessingStage.NONE,
          speedText = "",
        )
      }
    }
    checkQueueEmptyAndNotify()
  }

  fun pauseGroup(groupId: String) {
    val targets =
      synchronized(schedulerLock) {
        _tasks.value
          .filter {
            it.groupId == groupId &&
              (it.status == DownloadTaskStatus.STARTING ||
                it.status == DownloadTaskStatus.DOWNLOADING ||
                it.status == DownloadTaskStatus.QUEUED ||
                it.status == DownloadTaskStatus.WAITING_FOR_NETWORK)
          }
          .map { it.id }
      }
    targets.forEach { id ->
      pausedIds.add(id)
      networkInterruptedIds.remove(id)
      engine.cancelProcess(id)
      cancelActiveJob(id)
      updateTask(id) {
        it.copy(
          status = DownloadTaskStatus.PAUSED,
          processingStage = ProcessingStage.NONE,
          speedText = "",
        )
      }
    }
    dispatchQueue()
    checkQueueEmptyAndNotify()
  }

  fun resumeGroup(groupId: String) {
    val online = networkMonitor.checkCurrentlyOnline()
    val targets =
      synchronized(schedulerLock) {
        _tasks.value
          .filter {
            it.groupId == groupId &&
              (it.status == DownloadTaskStatus.PAUSED ||
                it.status == DownloadTaskStatus.WAITING_FOR_NETWORK)
          }
          .sortedBy { it.queueOrder }
          .map { it.id }
      }
    val nextStatus = if (online) DownloadTaskStatus.QUEUED else DownloadTaskStatus.WAITING_FOR_NETWORK
    targets.forEach { id ->
      pausedIds.remove(id)
      cancelledIds.remove(id)
      networkInterruptedIds.remove(id)
      updateTask(id) {
        it.copy(
          status = nextStatus,
          processingStage = ProcessingStage.NONE,
          enqueuedAtMillis = System.currentTimeMillis(),
          error = null,
          rawErrorDetails = null,
        )
      }
    }
    if (online && targets.isNotEmpty()) {
      dispatchQueue()
    }
  }

  fun cancelGroup(groupId: String) {
    val targets =
      synchronized(schedulerLock) {
        _tasks.value
          .filter { it.groupId == groupId && it.status.isPendingOrActive() }
          .map { it.id }
      }
    targets.forEach { id ->
      cancelledIds.add(id)
      pausedIds.remove(id)
      networkInterruptedIds.remove(id)
      engine.cancelProcess(id)
      cancelActiveJob(id)
      engine.deletePersistentWorkDir(id)
      updateTask(id) {
        it.copy(
          status = DownloadTaskStatus.CANCELLED,
          processingStage = ProcessingStage.NONE,
          speedText = "",
        )
      }
    }
    dispatchQueue()
    checkQueueEmptyAndNotify()
  }

  fun deleteTaskToTrash(id: String, deletePhoneFile: Boolean) {
    cancelledIds.add(id)
    pausedIds.remove(id)
    networkInterruptedIds.remove(id)
    engine.cancelProcess(id)
    cancelActiveJob(id)
    engine.deletePersistentWorkDir(id)

    val memEntity = inMemoryEntities.remove(id)
    _tasks.update { list -> list.filterNot { it.id == id } }
    dispatchQueue()
    scope.launch {
      val entity = memEntity ?: taskDao.getById(id)
      if (entity != null) {
        historyRepository.moveTaskToTrash(entity, deletePhoneFile)
        taskDao.deleteById(id)
      }
      checkQueueEmptyAndNotify()
    }
  }

  private val cancellingJobs = ConcurrentHashMap.newKeySet<Job>()

  private fun cancelActiveJob(id: String): Job? {
    val old = runningJobs.remove(id)
    if (old != null) {
      cancellingJobs.add(old)
      old.cancel()
      old.invokeOnCompletion { cancellingJobs.remove(old) }
    }
    return old
  }

  /**
   * Starts up to `maxConcurrent` QUEUED downloads ordered by `queueOrder ASC`, each in its own
   * independent coroutine and yt-dlp process ID. Uses CoroutineStart.LAZY so `runningJobs` is
   * reserved atomically inside `schedulerLock` before any coroutine begins executing.
   */
  private fun dispatchQueue() {
    val pendingJobs = mutableListOf<Pair<DownloadTaskEntity, Job>>()
    synchronized(schedulerLock) {
      if (!networkMonitor.checkCurrentlyOnline()) return
      // Clean finished jobs from map defensively
      runningJobs.entries.removeIf { !it.value.isActive }
      val availableSlots = (maxConcurrentRef.get() - runningJobs.size).coerceAtLeast(0)
      if (availableSlots <= 0) return

      val candidates =
        _tasks.value
          .filter {
            it.status == DownloadTaskStatus.QUEUED &&
              !runningJobs.containsKey(it.id) &&
              !pausedIds.contains(it.id) &&
              !cancelledIds.contains(it.id)
          }
          .sortedBy { it.queueOrder }
          .take(availableSlots)

      candidates.forEach { item ->
        val entity = inMemoryEntities[item.id] ?: return@forEach
        val startingEntity =
          entity.copy(
            statusName = DownloadTaskStatus.STARTING.name,
            updatedAtMillis = System.currentTimeMillis(),
          )
        inMemoryEntities[item.id] = startingEntity
        var launchedJob: Job? = null
        val job =
          scope.launch(start = CoroutineStart.LAZY) {
            try {
              // Wait briefly if a previously cancelled job on this queue is still unwinding
              val draining = cancellingJobs.toList()
              draining.forEach { prev -> withTimeoutOrNull(400L) { prev.join() } }
              if (pausedIds.contains(startingEntity.id) ||
                cancelledIds.contains(startingEntity.id) ||
                !networkMonitor.checkCurrentlyOnline()
              ) {
                return@launch
              }
              executeTask(startingEntity)
            } finally {
              launchedJob?.let { runningJobs.remove(startingEntity.id, it) }
              dispatchQueue()
              checkQueueEmptyAndNotify()
            }
          }
        launchedJob = job
        runningJobs[item.id] = job
        pendingJobs.add(startingEntity to job)
      }
    }

    if (pendingJobs.isEmpty()) return

    pendingJobs.forEach { (entity, _) ->
      updateTask(entity.id) {
        it.copy(
          status = DownloadTaskStatus.STARTING,
          processingStage = ProcessingStage.NONE,
          enqueuedAtMillis = System.currentTimeMillis(),
        )
      }
    }
    startForegroundServiceSafely()
    pendingJobs.forEach { (_, job) -> job.start() }
  }

  private fun startForegroundServiceSafely() {
    if (!autoStartService) return
    try {
      val serviceIntent = Intent(context, DownloadForegroundService::class.java)
      ContextCompat.startForegroundService(context, serviceIntent)
    } catch (_: Exception) {}
  }

  private suspend fun executeTask(entity: DownloadTaskEntity) {
    var workingEntity = entity
    val platform = PlatformRegistry.detect(workingEntity.sourceUrl)
    var audioFormat =
      workingEntity.audioFormatName?.let { name ->
        AudioFormatType.entries.firstOrNull { it.name == name }
      }

    // Silent optimistic resolution: if the user tapped Download before analysis finished
    // (or a playlist entry wasn't Stage-2 inspected yet), resolve the real formats quietly here.
    val needsResolution = workingEntity.formatSelector.isNullOrBlank()
    if (needsResolution) {
      Log.d("CosmicDownload", "optimistic_resolve id=${workingEntity.id} url=${workingEntity.sourceUrl.take(80)}")
      val infoResult =
        customInfoResolver?.invoke(workingEntity.sourceUrl)
          ?: engine.inspectUrlProgressive(workingEntity.sourceUrl) {}

      if (cancelledIds.contains(workingEntity.id) || pausedIds.contains(workingEntity.id)) {
        return
      }
      if (networkInterruptedIds.contains(workingEntity.id) || !networkMonitor.checkCurrentlyOnline()) {
        updateTask(workingEntity.id) {
          it.copy(
            status = DownloadTaskStatus.WAITING_FOR_NETWORK,
            processingStage = ProcessingStage.NONE,
            speedText = "",
          )
        }
        return
      }

      when (infoResult) {
        is EngineResult.Failure -> {
          val err = infoResult.error
          if (err is DownloadError.NoInternet || !networkMonitor.checkCurrentlyOnline()) {
            updateTask(workingEntity.id) {
              it.copy(
                status = DownloadTaskStatus.WAITING_FOR_NETWORK,
                processingStage = ProcessingStage.NONE,
                speedText = "",
              )
            }
            return
          } else if (isFatalNonRetryableError(err)) {
            Log.w("CosmicDownload", "optimistic_fatal id=${workingEntity.id} err=${err::class.simpleName}")
            updateTask(workingEntity.id) {
              it.copy(
                status = DownloadTaskStatus.FAILED,
                processingStage = ProcessingStage.NONE,
                speedText = "",
                error = err,
                rawErrorDetails = ensureRawDetails(err),
              )
            }
            return
          } else {
            // Do NOT fail just because fast pre-analysis timed out or erred!
            // Fall through seamlessly to the proven live full-URL path with a safe selector
            // that strictly prefers the user's chosen quality first, then closest lower.
            val safeSelector =
              if (workingEntity.isAudio) DownloadRequestBuilder.buildSafeAudioSelector()
              else DownloadRequestBuilder.buildSafeVideoSelector(workingEntity.videoHeight)
            val fallbackActual =
              workingEntity.requestedQualityLabel
                ?: if (workingEntity.isAudio) (audioFormat ?: AudioFormatType.MP3_320).label
                else if (workingEntity.videoHeight > 0) "${workingEntity.videoHeight}p" else "Best"
            Log.w(
              "CosmicDownload",
              "optimistic_fallback_to_full_url id=${workingEntity.id} err=${err::class.simpleName} sel='$safeSelector'",
            )
            workingEntity =
              workingEntity.copy(
                formatSelector = safeSelector,
                actualQualityLabel = workingEntity.actualQualityLabel ?: fallbackActual,
                infoJsonPath = null,
                isDirectHttp = false,
              )
            inMemoryEntities[workingEntity.id] = workingEntity
            updateTask(workingEntity.id) { current ->
              current.copy(
                formatSelector = workingEntity.formatSelector,
                actualQualityLabel = workingEntity.actualQualityLabel,
                infoJsonPath = null,
                isDirectHttp = false,
              )
            }
          }
        }
        is EngineResult.Success -> {
          val info = infoResult.data
          val upgradedTitle =
            if (workingEntity.title.isBlank() || workingEntity.title == workingEntity.platformName) info.title
            else workingEntity.title
          val upgradedThumb = workingEntity.thumbnailUrl ?: info.thumbnailUrl

          if (workingEntity.isAudio) {
            val targetFmt = audioFormat ?: AudioFormatType.MP3_192
            val resolved = QualityFallbackResolver.resolveAudioOption(targetFmt, info.audioOptions)
            if (resolved == null) {
              val err =
                DownloadError.QualityUnavailable(
                  requestedQuality = workingEntity.requestedQualityLabel ?: targetFmt.label,
                  rawDetails = "No audio stream available for ${workingEntity.sourceUrl}",
                )
              updateTask(workingEntity.id) {
                it.copy(
                  status = DownloadTaskStatus.FAILED,
                  processingStage = ProcessingStage.NONE,
                  speedText = "",
                  error = err,
                  rawErrorDetails = ensureRawDetails(err),
                )
              }
              return
            }
            audioFormat = resolved.format
            workingEntity =
              workingEntity.copy(
                title = upgradedTitle,
                thumbnailUrl = upgradedThumb,
                formatLabel = resolved.format.label,
                actualQualityLabel = resolved.format.label,
                audioFormatName = resolved.format.name,
                formatSelector = resolved.sourceFormatId ?: DownloadRequestBuilder.buildSafeAudioSelector(),
                preferredContainer = resolved.format.extension,
                isDirectHttp = resolved.isDirectHttp,
                infoJsonPath = null,
              )
          } else {
            val resolved = QualityFallbackResolver.resolveVideoOption(workingEntity.videoHeight, info.videoOptions)
            if (resolved == null) {
              val err =
                DownloadError.QualityUnavailable(
                  requestedQuality = workingEntity.requestedQualityLabel ?: "${workingEntity.videoHeight}p",
                  rawDetails = "No video stream available for ${workingEntity.sourceUrl}",
                )
              updateTask(workingEntity.id) {
                it.copy(
                  status = DownloadTaskStatus.FAILED,
                  processingStage = ProcessingStage.NONE,
                  speedText = "",
                  error = err,
                  rawErrorDetails = ensureRawDetails(err),
                )
              }
              return
            }
            workingEntity =
              workingEntity.copy(
                title = upgradedTitle,
                thumbnailUrl = upgradedThumb,
                formatLabel = resolved.label,
                actualQualityLabel = resolved.label,
                videoHeight = resolved.height,
                formatSelector = resolved.formatSelector,
                preferredContainer = resolved.preferredContainer,
                isDirectHttp = resolved.isDirectHttp,
                infoJsonPath = null,
              )
          }
          Log.d(
            "CosmicDownload",
            "optimistic_resolved id=${workingEntity.id} act='${workingEntity.actualQualityLabel}' sel='${workingEntity.formatSelector}'",
          )
          inMemoryEntities[workingEntity.id] = workingEntity
          updateTask(workingEntity.id) { current ->
            current.copy(
              title = workingEntity.title,
              thumbnailUrl = workingEntity.thumbnailUrl,
              formatLabel = workingEntity.formatLabel,
              actualQualityLabel = workingEntity.actualQualityLabel,
              videoHeight = workingEntity.videoHeight,
              audioFormatName = workingEntity.audioFormatName,
              formatSelector = workingEntity.formatSelector,
              preferredContainer = workingEntity.preferredContainer,
              isDirectHttp = workingEntity.isDirectHttp,
              infoJsonPath = null,
            )
          }
        }
      }
    }

    val taskId = workingEntity.id
    val segment =
      TimeSegment(
        enabled = workingEntity.segmentEnabled,
        startSeconds = workingEntity.segmentStartSec,
        endSeconds = workingEntity.segmentEndSec,
        accurateCuts = workingEntity.segmentAccurateCuts,
      )

    var lastPersistMillis = 0L
    var lastUiEmitMillis = 0L
    var lastKnownStatus = DownloadTaskStatus.STARTING
    var lastKnownStage = ProcessingStage.NONE
    var recordedStartMs = workingEntity.tapToFirstProgressMs
    val onProgress: (Float, Long, String, ProcessingStage) -> Unit = { percent, eta, speed, stage ->
      if (!cancelledIds.contains(taskId) &&
        !pausedIds.contains(taskId) &&
        !networkInterruptedIds.contains(taskId)
      ) {
        val hasRealProgress = percent > 0f || speed.isNotBlank()
        if (recordedStartMs == null && hasRealProgress) {
          recordedStartMs = (System.currentTimeMillis() - workingEntity.enqueuedAtMillis).coerceAtLeast(1L)
        }

        val nextStatus =
          when {
            stage != ProcessingStage.NONE -> DownloadTaskStatus.PROCESSING
            hasRealProgress -> DownloadTaskStatus.DOWNLOADING
            else -> DownloadTaskStatus.STARTING
          }
        val now = System.currentTimeMillis()
        val statusOrStageChanged = nextStatus != lastKnownStatus || stage != lastKnownStage
        val isBoundary = percent <= 0f || percent >= 100f
        if (statusOrStageChanged || isBoundary || (now - lastUiEmitMillis >= 140L)) {
          lastUiEmitMillis = now
          val shouldPersist = statusOrStageChanged || (now - lastPersistMillis >= 1200L)
          if (shouldPersist) {
            lastPersistMillis = now
            lastKnownStatus = nextStatus
            lastKnownStage = stage
          }
          updateTask(taskId, persistToDb = shouldPersist) { current ->
            current.copy(
              progressPercent = maxOf(current.progressPercent, percent).coerceAtMost(100f),
              etaSeconds = eta,
              speedText = speed,
              status = nextStatus,
              processingStage = stage,
              tapToFirstProgressMs = current.tapToFirstProgressMs ?: recordedStartMs,
            )
          }
        }
      }
    }

    val limitSnapshot = maxConcurrentRef.get()
    var result =
      if (customExecutor != null) {
        customExecutor.invoke(workingEntity, limitSnapshot, onProgress)
      } else {
        engine.downloadMedia(
          processId = workingEntity.id,
          url = workingEntity.sourceUrl,
          title = workingEntity.title,
          platform = platform,
          isAudio = workingEntity.isAudio,
          formatLabel = workingEntity.formatLabel,
          videoHeight = workingEntity.videoHeight,
          formatSelector = workingEntity.formatSelector,
          audioFormat = audioFormat,
          preferredContainer = workingEntity.preferredContainer,
          isDirectHttp = workingEntity.isDirectHttp,
          infoJsonPath = null,
          segment = segment,
          maxConcurrentDownloads = limitSnapshot,
          allowInternalRetry = enableAutoRetry,
          onProgress = onProgress,
        )
      }

    // Automatic safety-net retry for customExecutor (used in automated tests & custom runners).
    // Production engine.downloadMedia already performs exactly one internal full-URL retry.
    if (enableAutoRetry &&
      customExecutor != null &&
      result is EngineResult.Failure &&
      !cancelledIds.contains(taskId) &&
      !pausedIds.contains(taskId) &&
      !networkInterruptedIds.contains(taskId) &&
      networkMonitor.checkCurrentlyOnline() &&
      !isFatalNonRetryableError(result.error) &&
      !(result.error is DownloadError.Generic && result.error.detail == "Cancelled")
    ) {
      val firstError = result.error
      val retrySelector =
        if (workingEntity.isAudio) DownloadRequestBuilder.buildSafeAudioSelector()
        else DownloadRequestBuilder.buildSafeVideoSelector(workingEntity.videoHeight)
      val retryEntity =
        workingEntity.copy(
          formatSelector = retrySelector,
          infoJsonPath = null,
          isDirectHttp = false,
          preferredContainer =
            if (workingEntity.isAudio) (audioFormat ?: AudioFormatType.MP3_192).extension
            else "mp4",
        )
      Log.w(
        "CosmicDownload",
        "coordinator_auto_retry id=$taskId err=${firstError::class.simpleName} sel='$retrySelector'",
      )
      delay(150L)
      if (!cancelledIds.contains(taskId) && !pausedIds.contains(taskId) && networkMonitor.checkCurrentlyOnline()) {
        val retryResult = customExecutor.invoke(retryEntity, limitSnapshot, onProgress)
        result =
          if (retryResult is EngineResult.Failure) {
            val combinedRaw =
              buildString {
                appendLine("=== Attempt 1 ===")
                appendLine(ensureRawDetails(firstError))
                appendLine("=== Attempt 2 Auto-Retry (full_url) ===")
                append(ensureRawDetails(retryResult.error))
              }.trim()
            EngineResult.Failure(withCombinedRawDetails(retryResult.error, combinedRaw))
          } else {
            workingEntity = retryEntity
            retryResult
          }
      }
    }

    if (cancelledIds.remove(taskId)) {
      updateTask(taskId) {
        it.copy(
          status = DownloadTaskStatus.CANCELLED,
          processingStage = ProcessingStage.NONE,
          speedText = "",
        )
      }
      return
    }
    if (pausedIds.contains(taskId)) {
      updateTask(taskId) {
        it.copy(
          status = DownloadTaskStatus.PAUSED,
          processingStage = ProcessingStage.NONE,
          speedText = "",
        )
      }
      return
    }
    if (networkInterruptedIds.contains(taskId) || !networkMonitor.checkCurrentlyOnline()) {
      updateTask(taskId) {
        it.copy(
          status = DownloadTaskStatus.WAITING_FOR_NETWORK,
          processingStage = ProcessingStage.NONE,
          speedText = "",
        )
      }
      return
    }

    when (result) {
      is EngineResult.Success -> {
        val saved = result.data
        val verified = saved.verifiedMediaInfo.takeIf { it.isNotBlank() }
        val finalActualQuality = workingEntity.actualQualityLabel ?: workingEntity.formatLabel
        Log.i("CosmicDownload", "completed id=$taskId quality='$finalActualQuality' verified='${verified.orEmpty()}'")
        historyRepository.recordDownload(
          DownloadHistoryEntity(
            title = workingEntity.title,
            sourceUrl = workingEntity.sourceUrl,
            platformKey = workingEntity.platformKey,
            platformName = workingEntity.platformName,
            thumbnailUrl = workingEntity.thumbnailUrl,
            fileUri = saved.uri.toString(),
            displayPath = saved.displayPath,
            mimeType = saved.mimeType,
            isAudio = workingEntity.isAudio,
            formatLabel = workingEntity.formatLabel,
            segmentLabel = workingEntity.segmentLabel,
            fileSizeBytes = saved.sizeBytes,
            verifiedMediaInfo = verified,
            requestedQualityLabel = workingEntity.requestedQualityLabel,
            actualQualityLabel = finalActualQuality,
            groupId = workingEntity.groupId,
            groupTitle = workingEntity.groupTitle,
          )
        )

        updateTask(taskId) {
          it.copy(
            progressPercent = 100f,
            speedText = "",
            etaSeconds = 0L,
            status = DownloadTaskStatus.COMPLETED,
            processingStage = ProcessingStage.NONE,
            savedUri = saved.uri.toString(),
            displayPath = saved.displayPath,
            mimeType = saved.mimeType,
            verifiedMediaInfo = verified,
            actualQualityLabel = finalActualQuality,
            error = null,
            rawErrorDetails = null,
          )
        }
      }
      is EngineResult.Failure -> {
        val err = result.error
        if (err is DownloadError.Generic && err.detail == "Cancelled") {
          when {
            pausedIds.contains(taskId) ->
              updateTask(taskId) {
                it.copy(
                  status = DownloadTaskStatus.PAUSED,
                  processingStage = ProcessingStage.NONE,
                  speedText = "",
                )
              }
            networkInterruptedIds.contains(taskId) ->
              updateTask(taskId) {
                it.copy(
                  status = DownloadTaskStatus.WAITING_FOR_NETWORK,
                  processingStage = ProcessingStage.NONE,
                  speedText = "",
                )
              }
            else ->
              updateTask(taskId) {
                it.copy(
                  status = DownloadTaskStatus.CANCELLED,
                  processingStage = ProcessingStage.NONE,
                  speedText = "",
                )
              }
          }
        } else if (err is DownloadError.NoInternet || !networkMonitor.checkCurrentlyOnline()) {
          updateTask(taskId) {
            it.copy(
              status = DownloadTaskStatus.WAITING_FOR_NETWORK,
              processingStage = ProcessingStage.NONE,
              speedText = "",
            )
          }
          // If network looks online again (transient DNS blip), re-queue once cleanly
          delay(2500L)
          if (networkMonitor.checkCurrentlyOnline() &&
            !pausedIds.contains(taskId) &&
            !cancelledIds.contains(taskId) &&
            _tasks.value.firstOrNull { it.id == taskId }?.status == DownloadTaskStatus.WAITING_FOR_NETWORK
          ) {
            updateTask(taskId) {
              it.copy(status = DownloadTaskStatus.QUEUED, processingStage = ProcessingStage.NONE)
            }
            dispatchQueue()
          }
        } else {
          val rawDetails = ensureRawDetails(err)
          Log.e("CosmicDownload", "failed id=$taskId err=${err::class.simpleName} raw=${rawDetails.take(260)}")
          updateTask(taskId) {
            it.copy(
              status = DownloadTaskStatus.FAILED,
              processingStage = ProcessingStage.NONE,
              speedText = "",
              error = err,
              rawErrorDetails = rawDetails,
            )
          }
        }
      }
    }
  }

  private fun isFatalNonRetryableError(error: DownloadError): Boolean =
    error is DownloadError.DrmProtected ||
      error is DownloadError.LoginRequired ||
      error is DownloadError.PrivateOrDeleted ||
      error is DownloadError.GeoBlocked ||
      error is DownloadError.UnsupportedSite

  private fun ensureRawDetails(error: DownloadError): String =
    error.rawDetails.ifBlank {
      when (error) {
        is DownloadError.Generic -> error.detail.ifBlank { "Download error" }
        is DownloadError.QualityUnavailable -> "Requested quality unavailable: ${error.requestedQuality}"
        else -> error::class.simpleName ?: "Download error"
      }
    }

  private fun withCombinedRawDetails(error: DownloadError, combinedRaw: String): DownloadError =
    when (error) {
      is DownloadError.NoUrl -> DownloadError.NoUrl(combinedRaw)
      is DownloadError.NoInternet -> DownloadError.NoInternet(combinedRaw)
      is DownloadError.DrmProtected -> DownloadError.DrmProtected(combinedRaw)
      is DownloadError.LoginRequired -> DownloadError.LoginRequired(combinedRaw)
      is DownloadError.PrivateOrDeleted -> DownloadError.PrivateOrDeleted(combinedRaw)
      is DownloadError.GeoBlocked -> DownloadError.GeoBlocked(combinedRaw)
      is DownloadError.RateLimited -> DownloadError.RateLimited(combinedRaw)
      is DownloadError.UnsupportedSite -> DownloadError.UnsupportedSite(combinedRaw)
      is DownloadError.QualityUnavailable -> DownloadError.QualityUnavailable(error.requestedQuality, combinedRaw)
      is DownloadError.Generic -> DownloadError.Generic(error.detail, combinedRaw)
    }

  private fun checkQueueEmptyAndNotify() {
    val hasActive =
      _tasks.value.any {
        it.status == DownloadTaskStatus.STARTING ||
          it.status == DownloadTaskStatus.QUEUED ||
          it.status == DownloadTaskStatus.DOWNLOADING ||
          it.status == DownloadTaskStatus.PROCESSING
      }
    if (!hasActive) {
      onQueueEmpty?.invoke()
    }
  }

  private fun updateTask(
    id: String,
    persistToDb: Boolean = true,
    transform: (ActiveDownloadItem) -> ActiveDownloadItem,
  ) {
    var updatedItem: ActiveDownloadItem? = null
    _tasks.update { list ->
      var needsSort = false
      val mapped =
        list.map { item ->
          if (item.id == id) {
            val next = transform(item)
            if (next.status != item.status || next.queueOrder != item.queueOrder) {
              needsSort = true
            }
            updatedItem = next
            next
          } else {
            item
          }
        }
      if (needsSort) sortTasks(mapped) else mapped
    }
    updatedItem?.let { item ->
      onTaskUpdated?.invoke(item)
      val existing = inMemoryEntities[id]
      if (existing != null) {
        val nextEntity =
          existing.copy(
            title = item.title,
            thumbnailUrl = item.thumbnailUrl,
            formatLabel = item.formatLabel,
            videoHeight = item.videoHeight,
            formatSelector = item.formatSelector,
            audioFormatName = item.audioFormatName,
            preferredContainer = item.preferredContainer,
            isDirectHttp = item.isDirectHttp,
            infoJsonPath = item.infoJsonPath,
            progressPercent = item.progressPercent,
            speedText = item.speedText,
            etaSeconds = item.etaSeconds,
            statusName = item.status.name,
            queueOrder = item.queueOrder,
            tapToFirstProgressMs = item.tapToFirstProgressMs,
            savedUri = item.savedUri,
            displayPath = item.displayPath,
            mimeType = item.mimeType,
            verifiedMediaInfo = item.verifiedMediaInfo,
            errorKind = item.error?.let { it::class.simpleName },
            errorDetail = (item.error as? DownloadError.Generic)?.detail,
            rawErrorDetails = item.rawErrorDetails,
            requestedQualityLabel = item.requestedQualityLabel,
            actualQualityLabel = item.actualQualityLabel,
            groupId = item.groupId,
            groupTitle = item.groupTitle,
            updatedAtMillis = System.currentTimeMillis(),
          )
        inMemoryEntities[id] = nextEntity
        if (persistToDb) {
          scope.launch { taskDao.upsert(nextEntity) }
        }
      }
    }
  }

  private fun sortTasks(list: List<ActiveDownloadItem>): List<ActiveDownloadItem> =
    list.sortedWith(
      compareBy<ActiveDownloadItem>(
        { it.status.sortBucket() },
        { if (it.status.isPendingOrActive()) it.queueOrder else -it.enqueuedAtMillis },
      )
    )

  private fun DownloadTaskStatus.isPendingOrActive(): Boolean =
    this == DownloadTaskStatus.STARTING ||
      this == DownloadTaskStatus.QUEUED ||
      this == DownloadTaskStatus.DOWNLOADING ||
      this == DownloadTaskStatus.PROCESSING ||
      this == DownloadTaskStatus.PAUSED ||
      this == DownloadTaskStatus.WAITING_FOR_NETWORK

  private fun DownloadTaskStatus.sortBucket(): Int =
    when (this) {
      DownloadTaskStatus.STARTING,
      DownloadTaskStatus.DOWNLOADING,
      DownloadTaskStatus.PROCESSING,
      DownloadTaskStatus.QUEUED,
      DownloadTaskStatus.PAUSED,
      DownloadTaskStatus.WAITING_FOR_NETWORK -> 0
      DownloadTaskStatus.FAILED -> 1
      DownloadTaskStatus.COMPLETED,
      DownloadTaskStatus.CANCELLED -> 2
    }

  private fun DownloadTaskEntity.toActiveItem(): ActiveDownloadItem {
    val status =
      runCatching { DownloadTaskStatus.valueOf(statusName) }
        .getOrDefault(DownloadTaskStatus.FAILED)
    val err =
      if (status == DownloadTaskStatus.FAILED) {
        restoreError(errorKind, errorDetail, formatLabel, rawErrorDetails ?: "")
      } else null
    return ActiveDownloadItem(
      id = id,
      sourceUrl = sourceUrl,
      title = title,
      platformKey = platformKey,
      platformLabel = platformName,
      thumbnailUrl = thumbnailUrl,
      isAudio = isAudio,
      formatLabel = formatLabel,
      videoHeight = videoHeight,
      formatSelector = formatSelector,
      audioFormatName = audioFormatName,
      preferredContainer = preferredContainer,
      isDirectHttp = isDirectHttp,
      infoJsonPath = infoJsonPath,
      segmentEnabled = segmentEnabled,
      segmentStartSec = segmentStartSec,
      segmentEndSec = segmentEndSec,
      segmentAccurateCuts = segmentAccurateCuts,
      segmentLabel = segmentLabel,
      progressPercent = progressPercent,
      speedText = speedText,
      etaSeconds = etaSeconds,
      status = status,
      queueOrder = queueOrder,
      enqueuedAtMillis = enqueuedAtMillis,
      tapToFirstProgressMs = tapToFirstProgressMs,
      savedUri = savedUri,
      displayPath = displayPath,
      mimeType = mimeType,
      verifiedMediaInfo = verifiedMediaInfo,
      error = err,
      rawErrorDetails = rawErrorDetails,
      requestedQualityLabel = requestedQualityLabel,
      actualQualityLabel = actualQualityLabel,
      groupId = groupId,
      groupTitle = groupTitle,
    )
  }

  private fun restoreError(
    kind: String?,
    detail: String?,
    formatLabel: String,
    raw: String,
  ): DownloadError {
    return when (kind) {
      "NoUrl" -> DownloadError.NoUrl(raw)
      "NoInternet" -> DownloadError.NoInternet(raw)
      "DrmProtected" -> DownloadError.DrmProtected(raw)
      "LoginRequired" -> DownloadError.LoginRequired(raw)
      "PrivateOrDeleted" -> DownloadError.PrivateOrDeleted(raw)
      "GeoBlocked" -> DownloadError.GeoBlocked(raw)
      "RateLimited" -> DownloadError.RateLimited(raw)
      "UnsupportedSite" -> DownloadError.UnsupportedSite(raw)
      "QualityUnavailable" -> DownloadError.QualityUnavailable(formatLabel, raw)
      else -> DownloadError.Generic(detail ?: "Download failed", raw)
    }
  }
}
