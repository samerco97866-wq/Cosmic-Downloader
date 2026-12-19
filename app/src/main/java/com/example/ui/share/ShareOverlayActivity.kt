package com.example.ui.share

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.MiqassApp
import com.example.R
import com.example.data.engine.EngineResult
import com.example.data.local.UserPreferences
import com.example.domain.model.AudioFormatOption
import com.example.domain.model.AudioFormatType
import com.example.domain.model.DownloadError
import com.example.domain.model.DownloadTaskStatus
import com.example.domain.model.MediaFormatUtils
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
import androidx.compose.runtime.CompositionLocalProvider
import com.example.service.DownloadRequestBuilder
import com.example.ui.components.DownloadErrorCard
import com.example.ui.components.Floating3DCard
import com.example.ui.components.LocalReduce3DEffects
import com.example.ui.components.OptimizedThumbnail
import com.example.ui.components.PlatformBadge
import com.example.ui.components.PlaylistOptionsContent
import com.example.ui.components.SegmentTrimmerCard
import com.example.ui.components.Tactile3DButton
import com.example.ui.components.Tactile3DChip
import com.example.ui.components.Tactile3DSegmentedBar
import com.example.ui.components.localizedName
import com.example.ui.theme.MiqassTheme
import com.example.ui.theme.MiqassThemeExtras
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

class ShareOverlayActivity : AppCompatActivity() {

  private val rawSharedText = MutableStateFlow<String?>(null)
  private var inspectionJob: Job? = null
  private var playlistFlatJob: Job? = null
  private var playlistDetailJob: Job? = null
  private val prioritizedIndices = AtomicReference<List<Int>>(emptyList())

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    rawSharedText.value = extractSharedText(intent)

    val container = (application as MiqassApp).container

    setContent {
      val prefs by container.preferencesRepository.preferences.collectAsStateWithLifecycle(
        initialValue = UserPreferences()
      )
      val incomingText by rawSharedText.collectAsStateWithLifecycle()

      MiqassTheme(darkTheme = prefs.isDarkMode) {
        CompositionLocalProvider(LocalReduce3DEffects provides prefs.reduce3DEffects) {
          ShareBottomSheetHost(
          rawInput = incomingText,
          prefs = prefs,
          onStartInspect = { url, onPreview, onResult ->
            inspectionJob?.cancel()
            val cached = container.ytDlpEngine.getCachedInfo(url)
            if (cached != null) {
              onResult(EngineResult.Success(cached))
            } else {
              inspectionJob =
                lifecycleScope.launch {
                  val res = container.ytDlpEngine.inspectUrlProgressive(url, onPreview)
                  onResult(res)
                }
            }
          },
          onStartPlaylistFlat = { playlistUrl, onResult ->
            playlistFlatJob?.cancel()
            playlistDetailJob?.cancel()
            playlistFlatJob =
              lifecycleScope.launch {
                val res = container.ytDlpEngine.fetchPlaylistFlat(playlistUrl)
                onResult(res)
              }
          },
          onStartPlaylistStageTwo = { playlist, getCurrent, updateCurrent ->
            playlistDetailJob?.cancel()
            playlistDetailJob =
              lifecycleScope.launch {
                val semaphore = Semaphore(2)
                val attemptedIds = HashSet<String>()
                while (true) {
                  val cur = getCurrent()
                  if (cur == null || cur.id != playlist.id) break
                  val remaining =
                    cur.entries.filter { it.isAvailable && !it.detailsLoaded && it.id !in attemptedIds }
                  if (remaining.isEmpty()) {
                    updateCurrent(cur.copy(isFetchingDetails = false))
                    break
                  }
                  val visible = prioritizedIndices.get().toSet()
                  val batch =
                    remaining
                      .sortedWith(
                        compareBy<PlaylistEntryItem>(
                          { if (it.index in visible) 0 else if (visible.any { v -> kotlin.math.abs(v - it.index) <= 3 }) 1 else 2 },
                          { it.index },
                        )
                      )
                      .take(2)
                  batch.forEach { attemptedIds.add(it.id) }
                  val loadingEntries =
                    cur.entries.map { e -> if (batch.any { it.id == e.id }) e.copy(isLoadingDetails = true) else e }
                  updateCurrent(cur.copy(entries = loadingEntries))

                  val results =
                    coroutineScope {
                      batch.map { entry ->
                        async {
                          semaphore.withPermit {
                            entry to container.ytDlpEngine.inspectUrlProgressive(entry.url) {}
                          }
                        }
                      }.awaitAll()
                    }
                  val latest = getCurrent() ?: break
                  if (latest.id != playlist.id) break
                  val resultMap = results.associate { it.first.id to it.second }
                  val nextEntries =
                    latest.entries.map { entry ->
                      val res = resultMap[entry.id] ?: return@map entry
                      when (res) {
                        is EngineResult.Success -> {
                          val info = res.data
                          val maxH = info.videoOptions.filterNot { it.isOptimistic }.maxOfOrNull { it.height }
                          val hasVideo = info.videoOptions.any { !it.isOptimistic && it.formatSelector.isNotBlank() }
                          val hasAudio = info.audioOptions.any { !it.isOptimistic && !it.sourceFormatId.isNullOrBlank() }
                          entry.copy(
                            isLoadingDetails = false,
                            detailsLoaded = true,
                            mediaInfo = info,
                            maxVideoHeight = maxH,
                            hasVideoStream = hasVideo,
                            hasAudioStream = hasAudio,
                            durationSeconds = if (entry.durationSeconds > 0.0) entry.durationSeconds else info.durationSeconds,
                            thumbnailUrl = entry.thumbnailUrl ?: info.thumbnailUrl,
                          )
                        }
                        is EngineResult.Failure -> {
                          val classified =
                            container.ytDlpEngine.classifyPlaylistAvailability(
                              title = entry.title,
                              availability = null,
                              errorText = res.error.rawDetails,
                            )
                          val nextAvail =
                            if (classified != PlaylistItemAvailability.AVAILABLE) classified
                            else PlaylistItemAvailability.UNAVAILABLE
                          entry.copy(
                            isLoadingDetails = false,
                            detailsLoaded = true,
                            availability = nextAvail,
                            selected = false,
                          )
                        }
                      }
                    }
                  updateCurrent(latest.copy(entries = nextEntries))
                  delay(220L)
                }
              }
          },
          onVisibleIndicesChanged = { prioritizedIndices.set(it) },
          onEnqueueSingle = { targetUrl, preview, info, isAudio, requestedHeight, requestedAudioFmt, segment ->
            val platform = info?.platform ?: preview?.platform ?: PlatformRegistry.detect(targetUrl)
            val platformLabel = platform.localizedName(this)
            val spec =
              DownloadRequestBuilder.fromSingleVideo(
                rawUrl = targetUrl,
                platformHint = platform,
                platformLabel = platformLabel,
                preview = preview,
                mediaInfo = info,
                isAudio = isAudio,
                selectedVideoHeight = requestedHeight,
                selectedAudioFormat = requestedAudioFmt,
                segment = segment,
                useSavedInfoJson = false,
              )
            if (spec != null) {
              val status = container.downloadCoordinator.enqueue(spec)
              val toastRes = if (status == DownloadTaskStatus.QUEUED) R.string.download_queued else R.string.download_started
              Toast.makeText(this, getString(toastRes), Toast.LENGTH_SHORT).show()
            }
            closeOverlay()
          },
          onEnqueuePlaylist = { playlist, isAudio, requestedHeight, requestedAudioFmt ->
            val selected = playlist.entries.filter { it.selected && it.isAvailable }
            if (selected.isEmpty()) return@ShareBottomSheetHost
            val groupId = UUID.randomUUID().toString()
            var count = 0
            selected.forEach { entry ->
              val ePlat = entry.mediaInfo?.platform ?: PlatformRegistry.detect(entry.url)
              val ePlatLabel = ePlat.localizedName(this)
              val spec =
                DownloadRequestBuilder.fromPlaylistEntry(
                  entry = entry,
                  platformLabel = ePlatLabel,
                  isAudio = isAudio,
                  selectedVideoHeight = requestedHeight,
                  selectedAudioFormat = requestedAudioFmt,
                  groupId = groupId,
                  groupTitle = playlist.title,
                ) ?: return@forEach
              container.downloadCoordinator.enqueue(spec)
              count++
            }
            if (count > 0) {
              Toast.makeText(this, getString(R.string.playlist_queued_toast, count), Toast.LENGTH_SHORT).show()
            }
            playlistDetailJob?.cancel()
            closeOverlay()
          },
          onCancelAndClose = {
            inspectionJob?.cancel()
            playlistFlatJob?.cancel()
            playlistDetailJob?.cancel()
            closeOverlay()
          },
        )
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    rawSharedText.value = extractSharedText(intent)
  }

  private fun extractSharedText(intent: Intent?): String? {
    if (intent == null) return null
    return when (intent.action) {
      Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
      Intent.ACTION_VIEW -> intent.dataString
      else -> intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.dataString
    }
  }

  private fun closeOverlay() {
    finish()
    @Suppress("DEPRECATION")
    overridePendingTransition(0, 0)
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ShareBottomSheetHost(
  rawInput: String?,
  prefs: UserPreferences,
  onStartInspect: (String, (MediaPreview) -> Unit, (EngineResult<MediaInfo>) -> Unit) -> Unit,
  onStartPlaylistFlat: (String, (EngineResult<PlaylistInfo>) -> Unit) -> Unit,
  onStartPlaylistStageTwo: (PlaylistInfo, () -> PlaylistInfo?, (PlaylistInfo) -> Unit) -> Unit,
  onVisibleIndicesChanged: (List<Int>) -> Unit,
  onEnqueueSingle: (String, MediaPreview?, MediaInfo?, Boolean, Int, AudioFormatType, TimeSegment) -> Unit,
  onEnqueuePlaylist: (PlaylistInfo, Boolean, Int, AudioFormatType) -> Unit,
  onCancelAndClose: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val ext = MiqassThemeExtras.colors
  val latestPrefs by rememberUpdatedState(prefs)

  var targetUrl by remember { mutableStateOf<String?>(null) }
  var playlistKind by remember { mutableStateOf(PlaylistUrlKind.SINGLE_VIDEO) }
  var wholePlaylistMode by remember { mutableStateOf(false) }

  var isLoadingSingle by remember { mutableStateOf(false) }
  var formatsLoaded by remember { mutableStateOf(false) }
  var preview by remember { mutableStateOf<MediaPreview?>(null) }
  var mediaInfo by remember { mutableStateOf<MediaInfo?>(null) }
  var error by remember { mutableStateOf<DownloadError?>(null) }

  var isLoadingPlaylistFlat by remember { mutableStateOf(false) }
  var playlistInfo by remember { mutableStateOf<PlaylistInfo?>(null) }
  var playlistError by remember { mutableStateOf<DownloadError?>(null) }
  val latestPlaylist by rememberUpdatedState(playlistInfo)

  var selectedTabAudio by remember { mutableStateOf(prefs.defaultAudioMode) }
  var selectedVideoHeight by remember {
    mutableIntStateOf(
      if (prefs.defaultVideoHeight in StandardQualityDefaults.STANDARD_VIDEO_HEIGHTS) prefs.defaultVideoHeight
      else 1080
    )
  }
  var selectedAudioFormat by remember { mutableStateOf(prefs.defaultAudioFormat) }
  var segment by remember { mutableStateOf(TimeSegment(accurateCuts = prefs.accurateCutsDefault)) }

  fun launchPlaylist(url: String) {
    isLoadingPlaylistFlat = true
    playlistError = null
    playlistInfo = null
    onStartPlaylistFlat(url) { res ->
      isLoadingPlaylistFlat = false
      when (res) {
        is EngineResult.Success -> {
          val p = res.data.copy(isFetchingDetails = res.data.entries.any { it.isAvailable })
          playlistInfo = p
          if (p.isFetchingDetails) {
            onStartPlaylistStageTwo(p, { latestPlaylist }, { updated -> playlistInfo = updated })
          }
        }
        is EngineResult.Failure -> playlistError = res.error
      }
    }
  }

  fun launchSingle(url: String) {
    isLoadingSingle = true
    formatsLoaded = false
    preview = null
    mediaInfo = null
    error = null
    onStartInspect(
      url,
      { fastPreview -> if (mediaInfo == null) preview = fastPreview },
      { res ->
        isLoadingSingle = false
        when (res) {
          is EngineResult.Success -> {
            preview = null
            mediaInfo = res.data
            formatsLoaded = true
            segment =
              TimeSegment(
                enabled = segment.enabled,
                startSeconds = segment.startSeconds,
                endSeconds = if (segment.endSeconds > 0.0) segment.endSeconds else res.data.durationSeconds,
                accurateCuts = latestPrefs.accurateCutsDefault,
              )
          }
          is EngineResult.Failure -> error = res.error
        }
      },
    )
  }

  LaunchedEffect(rawInput) {
    val url = PlatformRegistry.extractFirstUrl(rawInput)
    if (url == null) {
      targetUrl = null
      isLoadingSingle = false
      isLoadingPlaylistFlat = false
      error = DownloadError.NoUrl()
    } else {
      targetUrl = url
      val kind = PlatformRegistry.detectPlaylistKind(url)
      playlistKind = kind
      selectedTabAudio = latestPrefs.defaultAudioMode
      selectedAudioFormat = latestPrefs.defaultAudioFormat
      selectedVideoHeight =
        if (latestPrefs.defaultVideoHeight in StandardQualityDefaults.STANDARD_VIDEO_HEIGHTS) latestPrefs.defaultVideoHeight
        else 1080
      if (kind == PlaylistUrlKind.PLAYLIST_OR_COLLECTION) {
        wholePlaylistMode = true
        launchPlaylist(url)
      } else {
        wholePlaylistMode = false
        val singleUrl = if (kind == PlaylistUrlKind.VIDEO_IN_PLAYLIST) PlatformRegistry.stripPlaylistParam(url) else url
        launchSingle(singleUrl)
      }
    }
  }

  ModalBottomSheet(
    onDismissRequest = onCancelAndClose,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surface,
    contentColor = MaterialTheme.colorScheme.onSurface,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .navigationBarsPadding()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp)
          .padding(bottom = 18.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text(
        text = stringResource(R.string.share_sheet_title),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
      )

      if (playlistKind == PlaylistUrlKind.VIDEO_IN_PLAYLIST && targetUrl != null) {
        Tactile3DSegmentedBar(
          options =
            listOf(
              stringResource(R.string.mode_single_video) to Icons.Rounded.Videocam,
                stringResource(R.string.mode_whole_playlist) to Icons.AutoMirrored.Rounded.PlaylistPlay,
            ),
          selectedIndex = if (wholePlaylistMode) 1 else 0,
          onSelect = { idx ->
            val nextWhole = idx == 1
            if (wholePlaylistMode != nextWhole) {
              wholePlaylistMode = nextWhole
              val raw = targetUrl ?: return@Tactile3DSegmentedBar
              if (nextWhole && playlistInfo == null && !isLoadingPlaylistFlat) {
                launchPlaylist(PlatformRegistry.extractPlaylistUrl(raw))
              } else if (!nextWhole && mediaInfo == null && !isLoadingSingle) {
                launchSingle(PlatformRegistry.stripPlaylistParam(raw))
              }
            }
          },
        )
      }

      if (wholePlaylistMode) {
        val loadedCount = playlistInfo?.entries?.count { it.detailsLoaded } ?: 0
        val totalCount = playlistInfo?.entries?.count { it.isAvailable || it.detailsLoaded } ?: 0
        PlaylistOptionsContent(
          playlistInfo = playlistInfo,
          isLoadingFlat = isLoadingPlaylistFlat,
          playlistError = playlistError,
          isAudioMode = selectedTabAudio,
          selectedVideoHeight = selectedVideoHeight,
          selectedAudioFormat = selectedAudioFormat,
          loadedCount = loadedCount,
          totalCount = totalCount,
          onSelectTab = { selectedTabAudio = it },
          onSelectVideoHeight = { selectedVideoHeight = it },
          onSelectAudioFormat = { selectedAudioFormat = it },
          onToggleEntry = { id ->
            playlistInfo =
              playlistInfo?.let { p ->
                p.copy(entries = p.entries.map { e -> if (e.id == id && e.isAvailable) e.copy(selected = !e.selected) else e })
              }
          },
          onSelectAll = {
            playlistInfo = playlistInfo?.let { p -> p.copy(entries = p.entries.map { it.copy(selected = it.isAvailable) }) }
          },
          onDeselectAll = {
            playlistInfo = playlistInfo?.let { p -> p.copy(entries = p.entries.map { it.copy(selected = false) }) }
          },
          onVisibleIndicesChanged = onVisibleIndicesChanged,
          onDownloadSelected = {
            playlistInfo?.let { p -> onEnqueuePlaylist(p, selectedTabAudio, selectedVideoHeight, selectedAudioFormat) }
          },
        )
      } else {
        // Error State (only if URL invalid or fetch failed before user tapped)
        error?.let { err ->
          DownloadErrorCard(error = err)
        }

        val currentUrl = targetUrl
        if (currentUrl != null && error == null) {
          val displayTitle = mediaInfo?.title ?: preview?.title
          val displayThumb = mediaInfo?.thumbnailUrl ?: preview?.thumbnailUrl
          val displayPlatform = mediaInfo?.platform ?: preview?.platform ?: PlatformRegistry.detect(currentUrl)

          if (displayTitle != null) {
            Floating3DCard(depth = 5.dp, enableTilt = false) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                if (!displayThumb.isNullOrBlank()) {
                  Box(
                    modifier =
                      Modifier
                        .size(width = 112.dp, height = 74.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(2.dp, ext.surfaceEdge, RoundedCornerShape(12.dp)),
                  ) {
                    OptimizedThumbnail(
                      url = displayThumb,
                      contentDescription = displayTitle,
                      widthDp = 112.dp,
                      heightDp = 74.dp,
                      modifier = Modifier.fillMaxSize(),
                    )
                  }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  PlatformBadge(platform = displayPlatform)
                  Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                  )
                  mediaInfo?.let { info ->
                    val durPart = if (info.durationSeconds > 0.0) "${MediaFormatUtils.formatDurationHms(info.durationSeconds)} • " else ""
                    val timingPart = if (info.fromCache) stringResource(R.string.inspect_cached_badge, info.inspectElapsedMs) else "${info.inspectElapsedMs}ms"
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                      Icon(Icons.Rounded.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                      Text(text = "$durPart$timingPart", style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily), color = MaterialTheme.colorScheme.primary)
                    }
                  }
                }
              }
            }
          }

          // Immediate optimistic standard options
          Tactile3DSegmentedBar(
            options =
              listOf(
                stringResource(R.string.tab_video) to Icons.Rounded.Videocam,
                stringResource(R.string.tab_audio) to Icons.Rounded.Audiotrack,
              ),
            selectedIndex = if (selectedTabAudio) 1 else 0,
            onSelect = { selectedTabAudio = it == 1 },
          )

          val info = mediaInfo
          Floating3DCard(depth = 4.dp, enableTilt = false) {
            Text(
              text = if (selectedTabAudio) stringResource(R.string.select_audio_format) else stringResource(R.string.select_quality),
              style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              if (!selectedTabAudio) {
                val standardHeights = StandardQualityDefaults.STANDARD_VIDEO_HEIGHTS
                val realMap = if (formatsLoaded && info != null) info.videoOptions.associateBy { it.height } else emptyMap()
                standardHeights.forEach { h ->
                  val realOpt = realMap[h]
                  AnimatedVisibility(
                    visible = !formatsLoaded || realOpt != null,
                    enter = fadeIn(),
                    exit = fadeOut() + shrinkVertically(),
                  ) {
                    val sub =
                      if (formatsLoaded && info != null && realOpt != null) {
                        val est = segment.estimateBytes(realOpt.estimatedTotalBytes, info.durationSeconds)
                        val sizeStr = if (est != null) MediaFormatUtils.formatBytes(est, approx = !realOpt.isExactSize || segment.enabled) else stringResource(R.string.unknown_size)
                        if (realOpt.exactWidth > 0 && realOpt.exactHeight > 0) "${realOpt.exactWidth}×${realOpt.exactHeight} • $sizeStr" else sizeStr
                      } else null
                    Tactile3DChip(
                      selected = selectedVideoHeight == h,
                      onClick = { selectedVideoHeight = h },
                      label = "${h}p",
                      subLabel = sub,
                    )
                  }
                }
                if (formatsLoaded && info != null) {
                  info.videoOptions.filter { it.height !in standardHeights }.forEach { opt ->
                    val est = segment.estimateBytes(opt.estimatedTotalBytes, info.durationSeconds)
                    val sizeStr = if (est != null) MediaFormatUtils.formatBytes(est, approx = !opt.isExactSize || segment.enabled) else stringResource(R.string.unknown_size)
                    val sub = if (opt.exactWidth > 0 && opt.exactHeight > 0) "${opt.exactWidth}×${opt.exactHeight} • $sizeStr" else sizeStr
                    Tactile3DChip(
                      selected = selectedVideoHeight == opt.height,
                      onClick = { selectedVideoHeight = opt.height },
                      label = opt.label,
                      subLabel = sub,
                    )
                  }
                }
              } else {
                val realMap = if (formatsLoaded && info != null) info.audioOptions.associateBy { it.format } else emptyMap()
                AudioFormatType.entries.forEach { fmt ->
                  val realOpt = realMap[fmt]
                  val visible = !formatsLoaded || (realOpt != null && !realOpt.sourceFormatId.isNullOrBlank())
                  AnimatedVisibility(
                    visible = visible,
                    enter = fadeIn(),
                    exit = fadeOut() + shrinkVertically(),
                  ) {
                    val sub =
                      if (formatsLoaded && info != null && realOpt != null) {
                        val est = segment.estimateBytes(realOpt.estimatedTotalBytes, info.durationSeconds)
                        if (est != null) MediaFormatUtils.formatBytes(est, approx = !realOpt.isExactSize || segment.enabled) else stringResource(R.string.unknown_size)
                      } else null
                    Tactile3DChip(
                      selected = selectedAudioFormat == fmt,
                      onClick = { selectedAudioFormat = fmt },
                      label = fmt.label,
                      subLabel = sub,
                    )
                  }
                }
              }
            }
          }

          if (info != null && info.durationSeconds > 0.0) {
            val refBytes =
              if (selectedTabAudio) info.audioOptions.firstOrNull { it.format == selectedAudioFormat }?.estimatedTotalBytes
              else info.videoOptions.firstOrNull { it.height == selectedVideoHeight }?.estimatedTotalBytes
            SegmentTrimmerCard(
              totalDurationSeconds = info.durationSeconds,
              segment = segment,
              estimatedFullBytes = refBytes,
              isEstimatedSizeApprox = true,
              previewThumbnails = emptyList(),
              compact = true,
              onSegmentChange = { segment = it },
            )
            if (segment.enabled) {
              Row(
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f))
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
              ) {
                Icon(Icons.Rounded.Info, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.segment_resume_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
              }
            }
          }

          val segmentValid = !segment.enabled || segment.endSeconds > segment.startSeconds
          val singleUrl = if (playlistKind == PlaylistUrlKind.VIDEO_IN_PLAYLIST) PlatformRegistry.stripPlaylistParam(currentUrl) else currentUrl
          Tactile3DButton(
            onClick = {
              if (segmentValid) {
                onEnqueueSingle(singleUrl, preview, mediaInfo, selectedTabAudio, selectedVideoHeight, selectedAudioFormat, segment)
              }
            },
            enabled = segmentValid,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
              text = if (segment.enabled) stringResource(R.string.btn_download_segment) else stringResource(R.string.btn_start_download),
              style = MaterialTheme.typography.titleMedium,
            )
          }

          AnimatedVisibility(
            visible = !formatsLoaded && isLoadingSingle,
            enter = fadeIn(),
            exit = fadeOut(),
          ) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
              Text(
                text = stringResource(R.string.processing_quiet),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
              )
            }
          }
        }
      }

      Tactile3DButton(
        onClick = onCancelAndClose,
        faceColor = MaterialTheme.colorScheme.surfaceVariant,
        edgeColor = ext.surfaceEdge,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Icon(Icons.Rounded.Close, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.btn_cancel), style = MaterialTheme.typography.labelLarge)
      }
    }
  }
}
