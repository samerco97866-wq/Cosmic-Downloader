package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Immutable
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.MiqassApp
import com.example.data.engine.EngineResult
import com.example.data.engine.EngineUpdateResult
import com.example.data.local.DownloadHistoryEntity
import com.example.data.local.TrashEntity
import com.example.data.local.UserPreferences
import com.example.domain.model.ActiveDownloadItem
import com.example.domain.model.AudioFormatOption
import com.example.domain.model.AudioFormatType
import com.example.domain.model.DetectedPlatform
import com.example.domain.model.DownloadError
import com.example.domain.model.DownloadTaskStatus
import com.example.domain.model.MediaInfo
import com.example.domain.model.MediaPreview
import com.example.domain.model.PlatformRegistry
import com.example.domain.model.PlaylistEntryItem
import com.example.domain.model.PlaylistInfo
import com.example.domain.model.PlaylistItemAvailability
import com.example.domain.model.PlaylistUrlKind
import com.example.domain.model.QualityFallbackResolver
import com.example.domain.model.StandardQualityDefaults
import com.example.domain.model.TimeSegment
import com.example.domain.model.VideoQualityOption
import com.example.service.DownloadRequestBuilder
import com.example.service.DownloadRequestSpec
import com.example.ui.components.localizedName
import com.example.worker.EngineUpdateWorker
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

@Immutable
data class MainUiState(
  val urlInput: String = "",
  val activeInspectUrl: String = "",
  val detectedPlatform: DetectedPlatform? = null,
  val isInspecting: Boolean = false,
  val preview: MediaPreview? = null,
  val mediaInfo: MediaInfo? = null,
  val formatsLoaded: Boolean = false,
  val videoOptions: List<VideoQualityOption> = StandardQualityDefaults.standardVideoOptions(),
  val audioOptions: List<AudioFormatOption> = StandardQualityDefaults.standardAudioOptions(),
  val selectedVideoHeight: Int = 1080,
  val selectedAudioFormat: AudioFormatType = AudioFormatType.MP3_320,
  val showOptionsSheet: Boolean = false,
  val inspectError: DownloadError? = null,
  val selectedTabIsAudio: Boolean = false,
  val selectedVideoOption: VideoQualityOption? = StandardQualityDefaults.standardVideoOptions().firstOrNull(),
  val selectedAudioOption: AudioFormatOption? = StandardQualityDefaults.standardAudioOptions().firstOrNull(),
  val segment: TimeSegment = TimeSegment(),
  // Playlist state
  val playlistUrlKind: PlaylistUrlKind = PlaylistUrlKind.SINGLE_VIDEO,
  val wholePlaylistMode: Boolean = false,
  val isLoadingPlaylistFlat: Boolean = false,
  val playlistInfo: PlaylistInfo? = null,
  val playlistError: DownloadError? = null,
  val playlistDetailLoadedCount: Int = 0,
  val playlistDetailTotalCount: Int = 0,
  // Engine update state
  val isUpdatingEngine: Boolean = false,
  val engineUpdateResult: EngineUpdateResult? = null,
  val engineUpdateError: String? = null,
)

@Immutable
data class EngineUpdateUiState(
  val isUpdatingEngine: Boolean = false,
  val engineUpdateResult: EngineUpdateResult? = null,
  val engineUpdateError: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
  private val container = (application as MiqassApp).container
  private val engine = container.ytDlpEngine
  private val coordinator = container.downloadCoordinator
  private val historyRepo = container.historyRepository
  private val prefsRepo = container.preferencesRepository
  private val cookieStore = container.cookieStore

  private var inspectJob: Job? = null
  private var prewarmJob: Job? = null
  private var playlistFlatJob: Job? = null
  private var playlistDetailJob: Job? = null
  private var lastAutoInspectedUrl: String? = null
  private val prioritizedPlaylistIndices = AtomicReference<List<Int>>(emptyList())

  private val _uiState = MutableStateFlow(MainUiState())
  val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

  val preferences: StateFlow<UserPreferences> =
    prefsRepo.preferences.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = UserPreferences(),
    )

  val activeDownloads: StateFlow<List<ActiveDownloadItem>> = coordinator.tasks

  val history: StateFlow<List<DownloadHistoryEntity>> =
    historyRepo.history.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = emptyList(),
    )

  val trash: StateFlow<List<TrashEntity>> =
    historyRepo.trash.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = emptyList(),
    )

  val cookieSummaries: StateFlow<Map<String, Int>> = cookieStore.summaries

  /** Scoped engine update flow so SettingsScreen never recomposes on URL/progress ticks. */
  val engineUpdateState: StateFlow<EngineUpdateUiState> =
    _uiState
      .map {
        EngineUpdateUiState(
          isUpdatingEngine = it.isUpdatingEngine,
          engineUpdateResult = it.engineUpdateResult,
          engineUpdateError = it.engineUpdateError,
        )
      }
      .distinctUntilChanged()
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = EngineUpdateUiState(),
      )

  fun updateUrlInput(raw: String) {
    val previousRaw = _uiState.value.urlInput
    val url = PlatformRegistry.extractFirstUrl(raw)
    val platform = url?.let { PlatformRegistry.detect(it) }
    _uiState.update {
      it.copy(
        urlInput = raw,
        detectedPlatform = platform,
        inspectError = if (raw.isBlank()) null else it.inspectError,
      )
    }

    if (raw.isBlank() || url == null) {
      prewarmJob?.cancel()
      if (raw.isBlank()) lastAutoInspectedUrl = null
      return
    }

    val likelyPasted = raw.length - previousRaw.length >= 6
    if (likelyPasted && url != lastAutoInspectedUrl) {
      lastAutoInspectedUrl = url
      prewarmJob?.cancel()
      inspectUrl(url)
    } else if (
      PlatformRegistry.detectPlaylistKind(url) != PlaylistUrlKind.PLAYLIST_OR_COLLECTION &&
      url != _uiState.value.mediaInfo?.url &&
      !(_uiState.value.isInspecting && _uiState.value.activeInspectUrl == url)
    ) {
      val singleUrl = PlatformRegistry.stripPlaylistParam(url)
      prewarmJob?.cancel()
      prewarmJob =
        viewModelScope.launch {
          delay(250L)
          engine.inspectUrlProgressive(singleUrl) {}
        }
    }
  }

  fun clearInput() {
    inspectJob?.cancel()
    prewarmJob?.cancel()
    playlistFlatJob?.cancel()
    playlistDetailJob?.cancel()
    lastAutoInspectedUrl = null
    _uiState.update {
      MainUiState(
        selectedTabIsAudio = it.selectedTabIsAudio,
        isUpdatingEngine = it.isUpdatingEngine,
        engineUpdateResult = it.engineUpdateResult,
        engineUpdateError = it.engineUpdateError,
      )
    }
  }

  fun dismissOptionsSheet() {
    _uiState.update { it.copy(showOptionsSheet = false) }
  }

  fun reopenOptionsSheet() {
    val state = _uiState.value
    if (state.mediaInfo != null || state.preview != null || state.playlistInfo != null || state.isInspecting) {
      _uiState.update { it.copy(showOptionsSheet = true) }
    }
  }

  fun inspectUrl(explicitInput: String? = null) {
    val targetInput = explicitInput ?: _uiState.value.urlInput
    val cleanUrl = PlatformRegistry.extractFirstUrl(targetInput)
    if (cleanUrl == null) {
      _uiState.update {
        it.copy(
          isInspecting = false,
          inspectError = DownloadError.NoUrl(),
          showOptionsSheet = false,
        )
      }
      return
    }

    if (cleanUrl != lastAutoInspectedUrl) {
      prewarmJob?.cancel()
    }
    inspectJob?.cancel()
    playlistFlatJob?.cancel()
    playlistDetailJob?.cancel()
    prioritizedPlaylistIndices.set(emptyList())
    lastAutoInspectedUrl = cleanUrl

    val detected = PlatformRegistry.detect(cleanUrl)
    val playlistKind = PlatformRegistry.detectPlaylistKind(cleanUrl)
    val prefs = preferences.value

    if (playlistKind == PlaylistUrlKind.PLAYLIST_OR_COLLECTION) {
      val stdVideo = StandardQualityDefaults.standardVideoOptions()
      val stdAudio = StandardQualityDefaults.standardAudioOptions()
      val defaultH = if (prefs.defaultVideoHeight in StandardQualityDefaults.STANDARD_VIDEO_HEIGHTS) prefs.defaultVideoHeight else 1080
      _uiState.update {
        it.copy(
          urlInput = cleanUrl,
          activeInspectUrl = cleanUrl,
          detectedPlatform = detected,
          playlistUrlKind = playlistKind,
          wholePlaylistMode = true,
          showOptionsSheet = true,
          isInspecting = false,
          formatsLoaded = false,
          preview = null,
          mediaInfo = null,
          videoOptions = stdVideo,
          audioOptions = stdAudio,
          selectedTabIsAudio = prefs.defaultAudioMode,
          selectedVideoHeight = defaultH,
          selectedAudioFormat = prefs.defaultAudioFormat,
          selectedVideoOption = stdVideo.firstOrNull { opt -> opt.height == defaultH } ?: stdVideo.firstOrNull(),
          selectedAudioOption = stdAudio.firstOrNull { opt -> opt.format == prefs.defaultAudioFormat } ?: stdAudio.firstOrNull(),
          inspectError = null,
          isLoadingPlaylistFlat = true,
          playlistInfo = null,
          playlistError = null,
          playlistDetailLoadedCount = 0,
          playlistDetailTotalCount = 0,
          segment = TimeSegment(enabled = false, startSeconds = 0.0, endSeconds = 0.0, accurateCuts = prefs.accurateCutsDefault),
        )
      }
      loadPlaylistFlat(cleanUrl)
      return
    }

    // SINGLE_VIDEO or VIDEO_IN_PLAYLIST: open sheet IMMEDIATELY with standard optimistic options
    val singleVideoUrl =
      if (playlistKind == PlaylistUrlKind.VIDEO_IN_PLAYLIST) PlatformRegistry.stripPlaylistParam(cleanUrl)
      else cleanUrl

    val cachedInfo = engine.getCachedInfo(singleVideoUrl) ?: engine.getCachedInfo(cleanUrl)
    val defaultH =
      if (cachedInfo != null) {
        QualityFallbackResolver.resolveVideoOption(prefs.defaultVideoHeight, cachedInfo.videoOptions)?.height ?: prefs.defaultVideoHeight
      } else {
        if (prefs.defaultVideoHeight in StandardQualityDefaults.STANDARD_VIDEO_HEIGHTS) prefs.defaultVideoHeight else 1080
      }

    if (cachedInfo != null) {
      val resolvedVideo =
        QualityFallbackResolver.resolveVideoOption(defaultH, cachedInfo.videoOptions)
          ?: cachedInfo.videoOptions.firstOrNull()
      val resolvedAudio =
        QualityFallbackResolver.resolveAudioOption(prefs.defaultAudioFormat, cachedInfo.audioOptions)
          ?: cachedInfo.audioOptions.firstOrNull()
      _uiState.update {
        it.copy(
          urlInput = cleanUrl,
          activeInspectUrl = singleVideoUrl,
          detectedPlatform = detected,
          playlistUrlKind = playlistKind,
          wholePlaylistMode = false,
          isInspecting = false,
          formatsLoaded = true,
          preview = null,
          mediaInfo = cachedInfo,
          videoOptions = cachedInfo.videoOptions,
          audioOptions = cachedInfo.audioOptions,
          showOptionsSheet = true,
          inspectError = null,
          playlistInfo = null,
          playlistError = null,
          isLoadingPlaylistFlat = false,
          selectedTabIsAudio = prefs.defaultAudioMode,
          selectedVideoHeight = resolvedVideo?.height ?: defaultH,
          selectedAudioFormat = resolvedAudio?.format ?: prefs.defaultAudioFormat,
          selectedVideoOption = resolvedVideo,
          selectedAudioOption = resolvedAudio,
          segment =
            TimeSegment(
              enabled = false,
              startSeconds = 0.0,
              endSeconds = cachedInfo.durationSeconds,
              accurateCuts = prefs.accurateCutsDefault,
            ),
        )
      }
      return
    }

    val stdVideo = StandardQualityDefaults.standardVideoOptions()
    val stdAudio = StandardQualityDefaults.standardAudioOptions()
    _uiState.update {
      it.copy(
        urlInput = cleanUrl,
        activeInspectUrl = singleVideoUrl,
        detectedPlatform = detected,
        playlistUrlKind = playlistKind,
        wholePlaylistMode = false,
        isInspecting = true,
        formatsLoaded = false,
        inspectError = null,
        preview = null,
        mediaInfo = null,
        videoOptions = stdVideo,
        audioOptions = stdAudio,
        selectedTabIsAudio = prefs.defaultAudioMode,
        selectedVideoHeight = defaultH,
        selectedAudioFormat = prefs.defaultAudioFormat,
        selectedVideoOption = stdVideo.firstOrNull { opt -> opt.height == defaultH } ?: stdVideo.firstOrNull(),
        selectedAudioOption = stdAudio.firstOrNull { opt -> opt.format == prefs.defaultAudioFormat } ?: stdAudio.firstOrNull(),
        showOptionsSheet = true,
        playlistInfo = null,
        playlistError = null,
        isLoadingPlaylistFlat = false,
        playlistDetailLoadedCount = 0,
        playlistDetailTotalCount = 0,
        segment = TimeSegment(enabled = false, startSeconds = 0.0, endSeconds = 0.0, accurateCuts = prefs.accurateCutsDefault),
      )
    }

    startSingleVideoInspection(singleVideoUrl)
  }

  private fun startSingleVideoInspection(singleVideoUrl: String) {
    inspectJob?.cancel()
    inspectJob =
      viewModelScope.launch {
        val prefs = preferences.value
        val result =
          engine.inspectUrlProgressive(singleVideoUrl) { preview ->
            _uiState.update { current ->
              if (current.activeInspectUrl == singleVideoUrl && current.mediaInfo == null) {
                current.copy(preview = preview)
              } else {
                current
              }
            }
          }

        when (result) {
          is EngineResult.Success -> {
            val info = result.data
            _uiState.update { current ->
              if (current.activeInspectUrl != singleVideoUrl) return@update current
              val resolvedVideo =
                QualityFallbackResolver.resolveVideoOption(current.selectedVideoHeight, info.videoOptions)
                  ?: info.videoOptions.firstOrNull()
              val resolvedAudio =
                QualityFallbackResolver.resolveAudioOption(current.selectedAudioFormat, info.audioOptions)
                  ?: info.audioOptions.firstOrNull()
              current.copy(
                isInspecting = false,
                formatsLoaded = true,
                preview = null,
                mediaInfo = info,
                videoOptions = info.videoOptions,
                audioOptions = info.audioOptions,
                selectedVideoOption = resolvedVideo,
                selectedAudioOption = resolvedAudio,
                segment =
                  TimeSegment(
                    enabled = current.segment.enabled,
                    startSeconds = current.segment.startSeconds,
                    endSeconds =
                      if (current.segment.endSeconds > 0.0) current.segment.endSeconds
                      else info.durationSeconds,
                    accurateCuts = prefs.accurateCutsDefault,
                  ),
              )
            }
          }
          is EngineResult.Failure -> {
            _uiState.update { current ->
              if (current.activeInspectUrl != singleVideoUrl) return@update current
              if (!current.wholePlaylistMode) {
                current.copy(
                  isInspecting = false,
                  preview = null,
                  showOptionsSheet = false,
                  inspectError = result.error,
                )
              } else {
                current.copy(isInspecting = false)
              }
            }
          }
        }
      }
  }

  fun togglePlaylistMode(wholePlaylist: Boolean) {
    val state = _uiState.value
    if (state.wholePlaylistMode == wholePlaylist) return
    _uiState.update { it.copy(wholePlaylistMode = wholePlaylist, playlistError = null) }
    if (wholePlaylist) {
      if (state.playlistInfo == null && !state.isLoadingPlaylistFlat) {
        val playlistUrl = PlatformRegistry.extractPlaylistUrl(state.urlInput)
        loadPlaylistFlat(playlistUrl)
      }
    } else {
      if (state.mediaInfo == null && !state.isInspecting) {
        val singleUrl = PlatformRegistry.stripPlaylistParam(state.urlInput)
        _uiState.update { it.copy(activeInspectUrl = singleUrl, isInspecting = true) }
        startSingleVideoInspection(singleUrl)
      }
    }
  }

  private fun loadPlaylistFlat(playlistUrl: String) {
    playlistFlatJob?.cancel()
    playlistDetailJob?.cancel()
    _uiState.update {
      it.copy(
        isLoadingPlaylistFlat = true,
        playlistError = null,
        playlistInfo = null,
        playlistDetailLoadedCount = 0,
        playlistDetailTotalCount = 0,
      )
    }
    playlistFlatJob =
      viewModelScope.launch {
        when (val result = engine.fetchPlaylistFlat(playlistUrl)) {
          is EngineResult.Success -> {
            val playlist = result.data
            val totalAvail = playlist.entries.count { it.isAvailable }
            _uiState.update { current ->
              current.copy(
                isLoadingPlaylistFlat = false,
                playlistInfo = playlist.copy(isFetchingDetails = totalAvail > 0),
                playlistDetailLoadedCount = 0,
                playlistDetailTotalCount = totalAvail,
              )
            }
            if (totalAvail > 0) {
              startPlaylistStageTwoLoader(playlist.id)
            }
          }
          is EngineResult.Failure -> {
            _uiState.update { current ->
              current.copy(
                isLoadingPlaylistFlat = false,
                playlistError = result.error,
              )
            }
          }
        }
      }
  }

  /**
   * Stage 2 background loader for playlists:
   * Bounded concurrency (2) with a short pause (220ms) between items so the UI stays
   * responsive and servers don't rate-limit. Always prioritizes visible/near-screen items.
   */
  private fun startPlaylistStageTwoLoader(playlistId: String) {
    playlistDetailJob?.cancel()
    playlistDetailJob =
      viewModelScope.launch {
        val semaphore = Semaphore(2)
        val attemptedIds = HashSet<String>()

        while (true) {
          val currentPlaylist = _uiState.value.playlistInfo
          if (currentPlaylist == null || currentPlaylist.id != playlistId) break

          val remaining =
            currentPlaylist.entries.filter {
              it.isAvailable && !it.detailsLoaded && it.id !in attemptedIds
            }
          if (remaining.isEmpty()) {
            _uiState.update { state ->
              val p = state.playlistInfo
              if (p?.id == playlistId) {
                state.copy(playlistInfo = p.copy(isFetchingDetails = false))
              } else state
            }
            break
          }

          val visibleSet = prioritizedPlaylistIndices.get().toSet()
          val orderedBatch =
            remaining
              .sortedWith(
                compareBy<PlaylistEntryItem>(
                  { if (it.index in visibleSet) 0 else if (visibleSet.any { v -> kotlin.math.abs(v - it.index) <= 3 }) 1 else 2 },
                  { it.index },
                )
              )
              .take(2)

          orderedBatch.forEach { entry -> attemptedIds.add(entry.id) }
          updatePlaylistEntries(playlistId) { entry ->
            if (orderedBatch.any { it.id == entry.id }) entry.copy(isLoadingDetails = true)
            else entry
          }

          coroutineScope {
            orderedBatch.map { entry ->
              async {
                semaphore.withPermit {
                  val res = engine.inspectUrlProgressive(entry.url) {}
                  when (res) {
                    is EngineResult.Success -> {
                      val info = res.data
                      val maxH = info.videoOptions.filterNot { it.isOptimistic }.maxOfOrNull { it.height }
                      val hasVideo = info.videoOptions.any { !it.isOptimistic && it.formatSelector.isNotBlank() }
                      val hasAudio = info.audioOptions.any { !it.isOptimistic && !it.sourceFormatId.isNullOrBlank() }
                      updatePlaylistEntries(playlistId) { e ->
                        if (e.id == entry.id) {
                          e.copy(
                            isLoadingDetails = false,
                            detailsLoaded = true,
                            mediaInfo = info,
                            maxVideoHeight = maxH,
                            hasVideoStream = hasVideo,
                            hasAudioStream = hasAudio,
                            durationSeconds = if (e.durationSeconds > 0.0) e.durationSeconds else info.durationSeconds,
                            thumbnailUrl = e.thumbnailUrl ?: info.thumbnailUrl,
                          )
                        } else e
                      }
                    }
                    is EngineResult.Failure -> {
                      val classified =
                        engine.classifyPlaylistAvailability(
                          title = entry.title,
                          availability = null,
                          errorText = res.error.rawDetails,
                        )
                      val nextAvail =
                        if (classified != PlaylistItemAvailability.AVAILABLE) classified
                        else PlaylistItemAvailability.UNAVAILABLE
                      updatePlaylistEntries(playlistId) { e ->
                        if (e.id == entry.id) {
                          e.copy(
                            isLoadingDetails = false,
                            detailsLoaded = true,
                            availability = nextAvail,
                            selected = false,
                          )
                        } else e
                      }
                    }
                  }
                }
              }
            }.awaitAll()
          }

          _uiState.update { state ->
            val p = state.playlistInfo
            if (p?.id == playlistId) {
              val loaded = p.entries.count { it.detailsLoaded }
              val total = p.entries.count { it.isAvailable || it.detailsLoaded }
              state.copy(
                playlistDetailLoadedCount = loaded,
                playlistDetailTotalCount = total,
              )
            } else state
          }

          delay(220L)
        }
      }
  }

  private fun updatePlaylistEntries(
    playlistId: String,
    transform: (PlaylistEntryItem) -> PlaylistEntryItem,
  ) {
    _uiState.update { state ->
      val p = state.playlistInfo
      if (p == null || p.id != playlistId) return@update state
      state.copy(playlistInfo = p.copy(entries = p.entries.map(transform)))
    }
  }

  fun prioritizePlaylistEntries(visibleIndices: List<Int>) {
    prioritizedPlaylistIndices.set(visibleIndices)
  }

  fun togglePlaylistEntrySelection(entryId: String) {
    _uiState.update { state ->
      val p = state.playlistInfo ?: return@update state
      val updated =
        p.entries.map { entry ->
          if (entry.id == entryId && entry.isAvailable) entry.copy(selected = !entry.selected)
          else entry
        }
      state.copy(playlistInfo = p.copy(entries = updated))
    }
  }

  fun selectAllPlaylistEntries() {
    _uiState.update { state ->
      val p = state.playlistInfo ?: return@update state
      val updated = p.entries.map { it.copy(selected = it.isAvailable) }
      state.copy(playlistInfo = p.copy(entries = updated))
    }
  }

  fun deselectAllPlaylistEntries() {
    _uiState.update { state ->
      val p = state.playlistInfo ?: return@update state
      val updated = p.entries.map { it.copy(selected = false) }
      state.copy(playlistInfo = p.copy(entries = updated))
    }
  }

  fun selectTab(isAudio: Boolean) {
    _uiState.update { it.copy(selectedTabIsAudio = isAudio) }
  }

  fun selectVideoOption(option: VideoQualityOption) {
    _uiState.update {
      it.copy(
        selectedVideoHeight = option.height,
        selectedVideoOption = option,
      )
    }
  }

  fun selectAudioOption(option: AudioFormatOption) {
    _uiState.update {
      it.copy(
        selectedAudioFormat = option.format,
        selectedAudioOption = option,
      )
    }
  }

  fun updateSegment(segment: TimeSegment) {
    _uiState.update { it.copy(segment = segment) }
  }

  fun enqueueCurrentDownload(): DownloadTaskStatus? {
    val state = _uiState.value
    if (state.segment.enabled && state.segment.endSeconds <= state.segment.startSeconds) {
      return null
    }
    val context = getApplication<Application>()
    val info = state.mediaInfo
    val rawUrl = info?.url ?: state.activeInspectUrl.ifBlank { state.urlInput }
    val platform = info?.platform ?: state.detectedPlatform ?: PlatformRegistry.detect(rawUrl)
    val platformLabel = platform.localizedName(context)

    val spec =
      DownloadRequestBuilder.fromSingleVideo(
        rawUrl = rawUrl,
        platformHint = platform,
        platformLabel = platformLabel,
        preview = state.preview,
        mediaInfo = info,
        isAudio = state.selectedTabIsAudio,
        selectedVideoHeight = state.selectedVideoHeight,
        selectedAudioFormat = state.selectedAudioFormat,
        segment = state.segment,
        useSavedInfoJson = false,
      ) ?: return null

    val assignedStatus = coordinator.enqueue(spec)

    // Close options sheet immediately and return cleanly to the main screen.
    // Do NOT cancel yt-dlp's shared in-flight inspection so DownloadCoordinator reuses it!
    _uiState.update {
      it.copy(
        urlInput = "",
        activeInspectUrl = "",
        detectedPlatform = null,
        isInspecting = false,
        formatsLoaded = false,
        preview = null,
        mediaInfo = null,
        showOptionsSheet = false,
        inspectError = null,
        playlistInfo = null,
        playlistError = null,
        wholePlaylistMode = false,
        playlistUrlKind = PlaylistUrlKind.SINGLE_VIDEO,
      )
    }
    return assignedStatus
  }

  fun enqueueSelectedPlaylistDownloads(): Int {
    val state = _uiState.value
    val playlist = state.playlistInfo ?: return 0
    val selectedEntries = playlist.entries.filter { it.selected && it.isAvailable }
    if (selectedEntries.isEmpty()) return 0

    val context = getApplication<Application>()
    val groupId = UUID.randomUUID().toString()
    val groupTitle = playlist.title
    var count = 0

    selectedEntries.forEach { entry ->
      val entryPlatform = entry.mediaInfo?.platform ?: PlatformRegistry.detect(entry.url)
      val entryPlatformLabel = entryPlatform.localizedName(context)
      val spec =
        DownloadRequestBuilder.fromPlaylistEntry(
          entry = entry,
          platformLabel = entryPlatformLabel,
          isAudio = state.selectedTabIsAudio,
          selectedVideoHeight = state.selectedVideoHeight,
          selectedAudioFormat = state.selectedAudioFormat,
          groupId = groupId,
          groupTitle = groupTitle,
        ) ?: return@forEach
      coordinator.enqueue(spec)
      count++
    }

    playlistDetailJob?.cancel()
    _uiState.update {
      it.copy(
        urlInput = "",
        activeInspectUrl = "",
        detectedPlatform = null,
        isInspecting = false,
        formatsLoaded = false,
        preview = null,
        mediaInfo = null,
        showOptionsSheet = false,
        inspectError = null,
        playlistInfo = null,
        playlistError = null,
        isLoadingPlaylistFlat = false,
        wholePlaylistMode = false,
        playlistUrlKind = PlaylistUrlKind.SINGLE_VIDEO,
      )
    }
    return count
  }

  fun pauseDownload(id: String) = coordinator.pause(id)

  fun resumeDownload(id: String) = coordinator.resume(id)

  fun retryDownload(id: String) = coordinator.retry(id)

  fun cancelDownload(id: String) = coordinator.cancel(id)

  fun moveDownloadToTop(id: String) = coordinator.moveToTop(id)

  fun pauseAllDownloads() = coordinator.pauseAll()

  fun resumeAllDownloads() = coordinator.resumeAll()

  fun cancelAllDownloads() = coordinator.cancelAll()

  fun pauseGroup(groupId: String) = coordinator.pauseGroup(groupId)

  fun resumeGroup(groupId: String) = coordinator.resumeGroup(groupId)

  fun cancelGroup(groupId: String) = coordinator.cancelGroup(groupId)

  fun deleteActiveTaskToTrash(id: String, deletePhoneFile: Boolean) =
    coordinator.deleteTaskToTrash(id, deletePhoneFile)

  fun moveHistoryToTrash(item: DownloadHistoryEntity, deletePhoneFile: Boolean) {
    viewModelScope.launch { historyRepo.moveHistoryItemToTrash(item, deletePhoneFile) }
  }

  fun restoreFromTrash(item: TrashEntity) {
    viewModelScope.launch { historyRepo.restoreFromTrash(item) }
  }

  fun deleteTrashForever(id: Long) {
    viewModelScope.launch { historyRepo.deleteTrashPermanently(id) }
  }

  fun emptyTrash() {
    viewModelScope.launch { historyRepo.emptyTrash() }
  }

  fun redownloadFromTrash(item: TrashEntity, openOptionsSheet: Boolean): DownloadTaskStatus? {
    if (openOptionsSheet) {
      inspectUrl(item.sourceUrl)
      return null
    }
    return coordinator.enqueue(DownloadRequestBuilder.fromTrash(item))
  }

  fun clearAllHistory() {
    viewModelScope.launch { historyRepo.clearHistory() }
  }

  fun setDarkMode(enabled: Boolean) {
    viewModelScope.launch { prefsRepo.setDarkMode(enabled) }
  }

  fun setReduce3DEffects(enabled: Boolean) {
    viewModelScope.launch { prefsRepo.setReduce3DEffects(enabled, autoTriggered = false) }
  }

  fun enableAutoReduce3DEffects() {
    viewModelScope.launch {
      if (!preferences.value.reduce3DEffects) {
        prefsRepo.setReduce3DEffects(true, autoTriggered = true)
      }
    }
  }

  fun setLanguage(code: String) {
    viewModelScope.launch {
      prefsRepo.setLanguageCode(code)
      AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(code))
    }
  }

  fun setDefaultAudioMode(audio: Boolean) {
    viewModelScope.launch { prefsRepo.setDefaultAudioMode(audio) }
  }

  fun setDefaultVideoHeight(height: Int) {
    viewModelScope.launch { prefsRepo.setDefaultVideoHeight(height) }
  }

  fun setDefaultAudioFormat(format: AudioFormatType) {
    viewModelScope.launch { prefsRepo.setDefaultAudioFormat(format) }
  }

  fun setMaxConcurrentDownloads(limit: Int) {
    val coerced = limit.coerceIn(1, 5)
    coordinator.setMaxConcurrentDownloads(coerced)
    viewModelScope.launch { prefsRepo.setMaxConcurrentDownloads(coerced) }
  }

  fun setAutoUpdate(enabled: Boolean, wifiOnly: Boolean) {
    viewModelScope.launch {
      prefsRepo.setAutoUpdateEngine(enabled)
      prefsRepo.setAutoUpdateWifiOnly(wifiOnly)
      EngineUpdateWorker.schedule(getApplication(), enabled, wifiOnly)
    }
  }

  fun updateEngineNow() {
    if (_uiState.value.isUpdatingEngine) return
    _uiState.update {
      it.copy(isUpdatingEngine = true, engineUpdateResult = null, engineUpdateError = null)
    }
    viewModelScope.launch {
      val (res, err) = engine.updateEngine()
      if (res != EngineUpdateResult.FAILED) {
        prefsRepo.setLastEngineUpdateMillis(System.currentTimeMillis())
      }
      _uiState.update {
        it.copy(
          isUpdatingEngine = false,
          engineUpdateResult = res,
          engineUpdateError = err,
        )
      }
    }
  }

  suspend fun captureWebViewCookies(platformKey: String, domains: List<String>): Int {
    return cookieStore.captureFromWebView(platformKey, domains)
  }

  suspend fun saveManualCookies(platformKey: String, netscapeText: String): Int {
    return cookieStore.saveNetscapeCookies(platformKey, netscapeText)
  }

  fun deletePlatformCookies(platformKey: String) {
    viewModelScope.launch { cookieStore.deleteCookies(platformKey) }
  }

  fun deleteAllCookies() {
    viewModelScope.launch { cookieStore.deleteAllCookies() }
  }

  fun openMediaUri(context: Context, uriString: String, mimeType: String?) {
    try {
      val intent =
        Intent(Intent.ACTION_VIEW).apply {
          setDataAndType(Uri.parse(uriString), mimeType ?: "*/*")
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      context.startActivity(intent)
    } catch (_: Exception) {}
  }

  fun shareMediaUri(context: Context, uriString: String, mimeType: String?, title: String) {
    try {
      val intent =
        Intent(Intent.ACTION_SEND).apply {
          type = mimeType ?: "*/*"
          putExtra(Intent.EXTRA_STREAM, Uri.parse(uriString))
          putExtra(Intent.EXTRA_TEXT, title)
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
      context.startActivity(Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {}
  }
}
