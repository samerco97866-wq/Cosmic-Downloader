package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.ActiveDownloadItem
import com.example.domain.model.AudioFormatType
import com.example.domain.model.DownloadTaskStatus
import com.example.domain.model.MediaFormatUtils
import com.example.domain.model.PlatformRegistry
import com.example.domain.model.PlaylistUrlKind
import com.example.domain.model.ProcessingStage
import com.example.domain.model.QualityFallbackResolver
import com.example.domain.model.StandardQualityDefaults
import com.example.ui.components.DeleteToTrashDialog
import com.example.ui.components.DownloadErrorCard
import com.example.ui.components.Floating3DCard
import com.example.ui.components.OptimizedThumbnail
import com.example.ui.components.PlatformBadge
import com.example.ui.components.PlaylistOptionsContent
import com.example.ui.components.SegmentTrimmerCard
import com.example.ui.components.Tactile3DButton
import com.example.ui.components.Tactile3DChip
import com.example.ui.components.Tactile3DIconButton
import com.example.ui.components.Tactile3DSegmentedBar
import com.example.ui.theme.MiqassThemeExtras
import com.example.ui.theme.MonoFontFamily
import com.example.ui.viewmodel.MainViewModel

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
  viewModel: MainViewModel,
  onNavigateToCookies: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current
  val ext = MiqassThemeExtras.colors
  var showSitesDialog by remember { mutableStateOf(false) }
  var taskPendingDelete by remember { mutableStateOf<ActiveDownloadItem?>(null) }

  val startedMsg = stringResource(R.string.download_started)
  val queuedMsg = stringResource(R.string.download_queued)
  val movedToTrashMsg = stringResource(R.string.moved_to_trash_toast)
  val copiedErrMsg = stringResource(R.string.error_details_copied)
  val playlistQueuedFmt = stringResource(R.string.playlist_queued_toast)

  var hasNotifPermission by remember {
    mutableStateOf(
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
      } else {
        true
      }
    )
  }
  val notifLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasNotifPermission = granted
    }

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
      modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      // Hero Header
      item(key = "hero_header", contentType = "header") {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(R.string.app_name),
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text = stringResource(R.string.home_headline),
              style = MaterialTheme.typography.headlineMedium,
              color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
              text = stringResource(R.string.home_subtitle),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Tactile3DChip(
            selected = false,
            onClick = { showSitesDialog = true },
            label = "1000+",
            leadingIcon = Icons.Rounded.Language,
          )
        }
      }

      // Notification Permission Card on Android 13+ if denied/unasked
      if (!hasNotifPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        item(key = "notif_perm", contentType = "banner") {
          Floating3DCard(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            edgeColor = ext.secondaryEdge,
            depth = 4.dp,
            enableTilt = false,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.NotificationsActive,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(28.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = stringResource(R.string.permission_notif_title),
                  style = MaterialTheme.typography.titleMedium,
                )
                Text(
                  text = stringResource(R.string.permission_notif_desc),
                  style = MaterialTheme.typography.bodySmall,
                )
              }
              Tactile3DChip(
                selected = true,
                onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                label = stringResource(R.string.permission_notif_btn),
              )
            }
          }
        }
      }

      // Link Input 3D Card
      item(key = "link_input_card", contentType = "input_card") {
        Floating3DCard(depth = 6.dp, enableTilt = false) {
          OutlinedTextField(
            value = uiState.urlInput,
            onValueChange = viewModel::updateUrlInput,
            placeholder = { Text(stringResource(R.string.url_input_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("url_input_field"),
            shape = RoundedCornerShape(14.dp),
            colors =
              OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
              ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { viewModel.inspectUrl() }),
            trailingIcon = {
              if (uiState.urlInput.isNotEmpty()) {
                Tactile3DIconButton(
                  onClick = viewModel::clearInput,
                  icon = Icons.Rounded.Clear,
                  contentDescription = stringResource(R.string.btn_clear),
                  depth = 2.dp,
                )
              }
            },
          )

          uiState.detectedPlatform?.let { platform ->
            Spacer(Modifier.height(10.dp))
            PlatformBadge(platform = platform)
          }

          Spacer(Modifier.height(12.dp))

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Tactile3DButton(
              onClick = {
                val clip = clipboard.getText()?.text
                if (!clip.isNullOrBlank()) {
                  viewModel.inspectUrl(clip)
                }
              },
              faceColor = MaterialTheme.colorScheme.secondary,
              edgeColor = ext.secondaryEdge,
              contentColor = MaterialTheme.colorScheme.onSecondary,
              modifier = Modifier.weight(1f).testTag("paste_button"),
            ) {
              Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.btn_paste), style = MaterialTheme.typography.labelLarge)
            }

            Tactile3DButton(
              onClick = { viewModel.inspectUrl() },
              enabled = !uiState.isInspecting && uiState.urlInput.isNotBlank(),
              modifier = Modifier.weight(1.3f).testTag("inspect_button"),
            ) {
              if (uiState.isInspecting) {
                CircularProgressIndicator(
                  modifier = Modifier.size(18.dp),
                  strokeWidth = 2.5.dp,
                  color = MaterialTheme.colorScheme.onPrimary,
                )
              } else {
                Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
              }
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.btn_fetch), style = MaterialTheme.typography.labelLarge)
            }
          }

          // Reopen banner if user dismissed inspected options without starting download
          val dismissedTitle = uiState.mediaInfo?.title ?: uiState.playlistInfo?.title ?: uiState.preview?.title
          if (!uiState.showOptionsSheet && dismissedTitle != null) {
            Spacer(Modifier.height(10.dp))
            Tactile3DChip(
              selected = true,
              onClick = viewModel::reopenOptionsSheet,
              label = dismissedTitle,
              leadingIcon = Icons.Rounded.Tune,
            )
          }
        }
      }

      // Error banner
      uiState.inspectError?.let { error ->
        item(key = "inspect_error", contentType = "error_banner") {
          DownloadErrorCard(
            error = error,
            onOpenCookies = onNavigateToCookies,
            onDismiss = viewModel::clearInput,
          )
        }
      }

      // Active Download Queue (isolated recomposition scope so live progress ticks never recompose the input card or options sheet)
      item(key = "active_queue_section", contentType = "active_queue") {
        ActiveQueueSection(
          viewModel = viewModel,
          onCopyError = { raw ->
            clipboard.setText(AnnotatedString(raw))
            Toast.makeText(context, copiedErrMsg, Toast.LENGTH_SHORT).show()
          },
          onRequestDelete = { taskPendingDelete = it },
        )
      }
    }
  }

  // Immediate Optimistic Single-Video & 2-Stage Playlist Options Sheet
  if (uiState.showOptionsSheet) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = viewModel::dismissOptionsSheet,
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
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        // Switch when link is a video that belongs to a playlist
        if (uiState.playlistUrlKind == PlaylistUrlKind.VIDEO_IN_PLAYLIST) {
          Tactile3DSegmentedBar(
            options =
              listOf(
                stringResource(R.string.mode_single_video) to Icons.Rounded.Videocam,
                stringResource(R.string.mode_whole_playlist) to Icons.AutoMirrored.Rounded.PlaylistPlay,
              ),
            selectedIndex = if (uiState.wholePlaylistMode) 1 else 0,
            onSelect = { viewModel.togglePlaylistMode(it == 1) },
          )
        }

        if (uiState.wholePlaylistMode) {
          PlaylistOptionsContent(
            playlistInfo = uiState.playlistInfo,
            isLoadingFlat = uiState.isLoadingPlaylistFlat,
            playlistError = uiState.playlistError,
            isAudioMode = uiState.selectedTabIsAudio,
            selectedVideoHeight = uiState.selectedVideoHeight,
            selectedAudioFormat = uiState.selectedAudioFormat,
            loadedCount = uiState.playlistDetailLoadedCount,
            totalCount = uiState.playlistDetailTotalCount,
            onSelectTab = viewModel::selectTab,
            onSelectVideoHeight = { h ->
              val match = StandardQualityDefaults.standardVideoOptions().firstOrNull { it.height == h }
              if (match != null) viewModel.selectVideoOption(match)
            },
            onSelectAudioFormat = { fmt ->
              val match = StandardQualityDefaults.standardAudioOptions().firstOrNull { it.format == fmt }
              if (match != null) viewModel.selectAudioOption(match)
            },
            onToggleEntry = viewModel::togglePlaylistEntrySelection,
            onSelectAll = viewModel::selectAllPlaylistEntries,
            onDeselectAll = viewModel::deselectAllPlaylistEntries,
            onVisibleIndicesChanged = viewModel::prioritizePlaylistEntries,
            onDownloadSelected = {
              val enqueuedCount = viewModel.enqueueSelectedPlaylistDownloads()
              if (enqueuedCount > 0) {
                Toast.makeText(
                  context,
                  String.format(playlistQueuedFmt, enqueuedCount),
                  Toast.LENGTH_SHORT,
                ).show()
              }
            },
          )
        } else {
          val info = uiState.mediaInfo
          val preview = uiState.preview
          val displayTitle = info?.title ?: preview?.title
          val displayThumb = info?.thumbnailUrl ?: preview?.thumbnailUrl
          val displayPlatform = info?.platform ?: preview?.platform ?: uiState.detectedPlatform
          val displayUploader = info?.uploader ?: preview?.uploader

          // Title + Thumbnail Preview Card
          if (displayTitle != null || displayThumb != null || displayPlatform != null) {
            Floating3DCard(depth = 5.dp, enableTilt = false) {
              if (!displayThumb.isNullOrBlank()) {
                Box(
                  modifier =
                    Modifier
                      .fillMaxWidth()
                      .aspectRatio(16f / 9f)
                      .clip(RoundedCornerShape(14.dp))
                      .border(2.dp, ext.surfaceEdge, RoundedCornerShape(14.dp)),
                ) {
                  OptimizedThumbnail(
                    url = displayThumb,
                    contentDescription = displayTitle ?: "",
                    widthDp = 360.dp,
                    heightDp = 202.dp,
                    modifier = Modifier.fillMaxSize(),
                  )
                  if (info != null && info.durationSeconds > 0.0) {
                    Box(
                      modifier =
                        Modifier
                          .align(Alignment.BottomEnd)
                          .padding(8.dp)
                          .clip(RoundedCornerShape(8.dp))
                          .background(MaterialTheme.colorScheme.background.copy(alpha = 0.88f))
                          .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                      Text(
                        text = MediaFormatUtils.formatDurationHms(info.durationSeconds),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                      )
                    }
                  }
                }
                Spacer(Modifier.height(10.dp))
              }

              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                displayPlatform?.let { PlatformBadge(platform = it) }
                if (info != null) {
                  val badgeText =
                    if (info.fromCache) {
                      stringResource(R.string.inspect_cached_badge, info.inspectElapsedMs)
                    } else {
                      val prevTxt =
                        if (info.previewElapsedMs > 0) "${info.previewElapsedMs}ms" else "—"
                      val fmtTxt = "${info.inspectElapsedMs}ms"
                      stringResource(R.string.inspect_timing_badge, prevTxt, fmtTxt)
                    }
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier =
                      Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.Bolt,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.size(14.dp),
                    )
                    Text(
                      text = badgeText,
                      style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                      color = MaterialTheme.colorScheme.primary,
                    )
                  }
                }
              }

              if (displayTitle != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                  text = displayTitle,
                  style = MaterialTheme.typography.titleLarge,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 3,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              if (!displayUploader.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                  text = displayUploader,
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }

          // Immediate optimistic options card (all standard options shown right away;
          // unavailable ones gently animate away after analysis finishes without shifting slots).
          Floating3DCard(depth = 5.dp, enableTilt = false) {
            Tactile3DSegmentedBar(
              options =
                listOf(
                  stringResource(R.string.tab_video) to Icons.Rounded.Videocam,
                  stringResource(R.string.tab_audio) to Icons.Rounded.Audiotrack,
                ),
              selectedIndex = if (uiState.selectedTabIsAudio) 1 else 0,
              onSelect = { viewModel.selectTab(it == 1) },
            )

            Spacer(Modifier.height(14.dp))

            if (!uiState.selectedTabIsAudio) {
              Text(
                text = stringResource(R.string.select_quality),
                style = MaterialTheme.typography.titleMedium,
              )
              Spacer(Modifier.height(8.dp))
              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                val standardHeights = StandardQualityDefaults.STANDARD_VIDEO_HEIGHTS
                val realVideoMap =
                  if (uiState.formatsLoaded && info != null) info.videoOptions.associateBy { it.height }
                  else emptyMap()

                standardHeights.forEach { height ->
                  val realOpt = realVideoMap[height]
                  val visible = !uiState.formatsLoaded || realOpt != null
                  AnimatedVisibility(
                    visible = visible,
                    enter = fadeIn(),
                    exit = fadeOut() + shrinkVertically(),
                  ) {
                    val opt =
                      realOpt ?: StandardQualityDefaults.standardVideoOptions().first { it.height == height }
                    val subText =
                      if (uiState.formatsLoaded && info != null && realOpt != null) {
                        val scaledBytes =
                          uiState.segment.estimateBytes(realOpt.estimatedTotalBytes, info.durationSeconds)
                        val isApprox = !realOpt.isExactSize || uiState.segment.enabled
                        val sizeText =
                          if (scaledBytes != null) MediaFormatUtils.formatBytes(scaledBytes, approx = isApprox)
                          else stringResource(R.string.unknown_size)
                        if (realOpt.exactWidth > 0 && realOpt.exactHeight > 0) "${realOpt.exactWidth}×${realOpt.exactHeight} • $sizeText"
                        else sizeText
                      } else null
                    Tactile3DChip(
                      selected = uiState.selectedVideoHeight == height,
                      onClick = { viewModel.selectVideoOption(opt) },
                      label = opt.label,
                      subLabel = subText,
                    )
                  }
                }

                // Append any extra non-standard resolutions (e.g. 2160p, 1440p, 240p, 144p) after analysis
                if (uiState.formatsLoaded && info != null) {
                  info.videoOptions
                    .filter { it.height !in standardHeights }
                    .forEach { option ->
                      val scaledBytes =
                        uiState.segment.estimateBytes(option.estimatedTotalBytes, info.durationSeconds)
                      val isApprox = !option.isExactSize || uiState.segment.enabled
                      val sizeText =
                        if (scaledBytes != null) MediaFormatUtils.formatBytes(scaledBytes, approx = isApprox)
                        else stringResource(R.string.unknown_size)
                      val subText =
                        if (option.exactWidth > 0 && option.exactHeight > 0) "${option.exactWidth}×${option.exactHeight} • $sizeText"
                        else sizeText
                      Tactile3DChip(
                        selected = uiState.selectedVideoHeight == option.height,
                        onClick = { viewModel.selectVideoOption(option) },
                        label = option.label,
                        subLabel = subText,
                      )
                    }
                }
              }
            } else {
              Text(
                text = stringResource(R.string.select_audio_format),
                style = MaterialTheme.typography.titleMedium,
              )
              if (uiState.formatsLoaded && info != null) {
                val srcKbps = info.sourceAudioBitrateKbps
                val srcCodec = info.sourceAudioCodec
                val chosenFmt = uiState.selectedAudioFormat
                if (srcKbps != null && srcCodec != null) {
                  Spacer(Modifier.height(6.dp))
                  val note =
                    if (chosenFmt.bitrateKbps > srcKbps &&
                      chosenFmt != AudioFormatType.FLAC &&
                      chosenFmt != AudioFormatType.WAV
                    ) {
                      stringResource(R.string.audio_bitrate_honest_note, srcKbps, srcCodec)
                    } else {
                      stringResource(R.string.audio_source_badge, srcKbps, srcCodec)
                    }
                  Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                  )
                }
              }
              Spacer(Modifier.height(8.dp))
              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                val realAudioMap =
                  if (uiState.formatsLoaded && info != null) info.audioOptions.associateBy { it.format }
                  else emptyMap()
                AudioFormatType.entries.forEach { fmt ->
                  val realOpt = realAudioMap[fmt]
                  val available =
                    !uiState.formatsLoaded || (realOpt != null && !realOpt.sourceFormatId.isNullOrBlank())
                  AnimatedVisibility(
                    visible = available,
                    enter = fadeIn(),
                    exit = fadeOut() + shrinkVertically(),
                  ) {
                    val opt =
                      realOpt ?: StandardQualityDefaults.standardAudioOptions().first { it.format == fmt }
                    val sizeText =
                      if (uiState.formatsLoaded && info != null && realOpt != null) {
                        val scaledBytes =
                          uiState.segment.estimateBytes(realOpt.estimatedTotalBytes, info.durationSeconds)
                        val isApprox = !realOpt.isExactSize || uiState.segment.enabled
                        if (scaledBytes != null) MediaFormatUtils.formatBytes(scaledBytes, approx = isApprox)
                        else stringResource(R.string.unknown_size)
                      } else null
                    Tactile3DChip(
                      selected = uiState.selectedAudioFormat == fmt,
                      onClick = { viewModel.selectAudioOption(opt) },
                      label = fmt.label,
                      subLabel = sizeText,
                    )
                  }
                }
              }
            }
          }

          // Segment trimmer ONLY for single videos (never playlists!)
          if (info != null && info.durationSeconds > 0.0) {
            val activeBytes =
              if (uiState.selectedTabIsAudio) uiState.selectedAudioOption?.estimatedTotalBytes
              else uiState.selectedVideoOption?.estimatedTotalBytes
            val activeApprox =
              if (uiState.selectedTabIsAudio) !(uiState.selectedAudioOption?.isExactSize ?: false)
              else !(uiState.selectedVideoOption?.isExactSize ?: false)

            SegmentTrimmerCard(
              totalDurationSeconds = info.durationSeconds,
              segment = uiState.segment,
              estimatedFullBytes = activeBytes,
              isEstimatedSizeApprox = activeApprox,
              previewThumbnails = info.previewThumbnails,
              compact = false,
              onSegmentChange = viewModel::updateSegment,
            )

            if (uiState.segment.enabled) {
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
                Icon(
                  imageVector = Icons.Rounded.Info,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.secondary,
                  modifier = Modifier.size(18.dp),
                )
                Text(
                  text = stringResource(R.string.segment_resume_note),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
              }
            }
          }

          // Primary Start Download CTA — enabled immediately even while analysis is running
          val validSegment =
            !uiState.segment.enabled || uiState.segment.endSeconds > uiState.segment.startSeconds
          Tactile3DButton(
            onClick = {
              val status = viewModel.enqueueCurrentDownload()
              if (status != null) {
                val msg = if (status == DownloadTaskStatus.QUEUED) queuedMsg else startedMsg
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
              }
            },
            enabled = validSegment,
            modifier = Modifier.fillMaxWidth().testTag("download_button"),
          ) {
            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text(
              text =
                if (uiState.segment.enabled) stringResource(R.string.btn_download_segment)
                else stringResource(R.string.btn_start_download),
              style = MaterialTheme.typography.titleMedium,
            )
          }

          // Small quiet "Processing…" line at the bottom until analysis completes
          AnimatedVisibility(
            visible = !uiState.formatsLoaded && uiState.isInspecting,
            enter = fadeIn(),
            exit = fadeOut(),
          ) {
            Box(
              modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = stringResource(R.string.processing_quiet),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
              )
            }
          }
        }
      }
    }
  }

  taskPendingDelete?.let { task ->
    DeleteToTrashDialog(
      itemTitle = task.title,
      hasPhoneFile = !task.savedUri.isNullOrBlank(),
      onConfirm = { deletePhoneFile ->
        viewModel.deleteActiveTaskToTrash(task.id, deletePhoneFile)
        Toast.makeText(context, movedToTrashMsg, Toast.LENGTH_SHORT).show()
        taskPendingDelete = null
      },
      onDismiss = { taskPendingDelete = null },
    )
  }

  if (showSitesDialog) {
    AlertDialog(
      onDismissRequest = { showSitesDialog = false },
      title = { Text(stringResource(R.string.supported_sites_label)) },
      text = {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          PlatformRegistry.entries.forEach { spec ->
            Box(
              modifier =
                Modifier
                  .clip(RoundedCornerShape(10.dp))
                  .background(spec.accentColor.copy(alpha = 0.16f))
                  .border(1.dp, spec.accentColor.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                  .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
              Text(
                text = stringResource(spec.nameRes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showSitesDialog = false }) {
          Text(stringResource(R.string.btn_close))
        }
      },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveQueueSection(
  viewModel: MainViewModel,
  onCopyError: (String) -> Unit,
  onRequestDelete: (ActiveDownloadItem) -> Unit,
) {
  val activeDownloads by viewModel.activeDownloads.collectAsStateWithLifecycle()
  if (activeDownloads.isEmpty()) return

  val prefs by viewModel.preferences.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val ext = MiqassThemeExtras.colors

  val activeRunningCount =
    activeDownloads.count {
      it.status == DownloadTaskStatus.STARTING ||
        it.status == DownloadTaskStatus.DOWNLOADING ||
        it.status == DownloadTaskStatus.PROCESSING
    }
  val canPauseAll =
    activeDownloads.any {
      it.status == DownloadTaskStatus.STARTING ||
        it.status == DownloadTaskStatus.DOWNLOADING ||
        it.status == DownloadTaskStatus.QUEUED ||
        it.status == DownloadTaskStatus.WAITING_FOR_NETWORK
    }
  val canResumeAll =
    activeDownloads.any {
      it.status == DownloadTaskStatus.PAUSED ||
        it.status == DownloadTaskStatus.WAITING_FOR_NETWORK
    }
  val canCancelAll = canPauseAll || canResumeAll

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.active_downloads),
          style = MaterialTheme.typography.titleLarge,
          color = MaterialTheme.colorScheme.onBackground,
        )
        Box(
          modifier =
            Modifier
              .clip(RoundedCornerShape(8.dp))
              .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
              .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
          Text(
            text =
              stringResource(
                R.string.queue_slots_badge,
                activeRunningCount,
                prefs.maxConcurrentDownloads,
              ),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }

      if (canCancelAll) {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          if (canPauseAll) {
            Tactile3DChip(
              selected = false,
              onClick = viewModel::pauseAllDownloads,
              label = stringResource(R.string.btn_pause_all),
              leadingIcon = Icons.Rounded.Pause,
              modifier = Modifier.testTag("pause_all_button"),
            )
          }
          if (canResumeAll) {
            Tactile3DChip(
              selected = true,
              onClick = viewModel::resumeAllDownloads,
              label = stringResource(R.string.btn_resume_all),
              leadingIcon = Icons.Rounded.PlayArrow,
              selectedColor = MaterialTheme.colorScheme.primary,
              selectedEdge = ext.primaryEdge,
              selectedInk = MaterialTheme.colorScheme.onPrimary,
              modifier = Modifier.testTag("resume_all_button"),
            )
          }
          Tactile3DChip(
            selected = false,
            onClick = viewModel::cancelAllDownloads,
            label = stringResource(R.string.btn_cancel_all),
            leadingIcon = Icons.Rounded.Cancel,
            modifier = Modifier.testTag("cancel_all_button"),
          )
        }
      }
    }

    // Render grouped playlist tasks under a single group header card, and single tasks directly
    val renderedGroups = HashSet<String>()
    activeDownloads.forEach { task ->
      val gId = task.groupId
      if (gId != null) {
        if (renderedGroups.add(gId)) {
          val groupTasks = activeDownloads.filter { it.groupId == gId }
          key("group_$gId") {
            PlaylistGroupHeaderCard(
              groupTitle = task.groupTitle ?: task.platformLabel,
              tasks = groupTasks,
              onPauseAll = { viewModel.pauseGroup(gId) },
              onResumeAll = { viewModel.resumeGroup(gId) },
              onCancelAll = { viewModel.cancelGroup(gId) },
            )
          }
        }
      }
      key(task.id) {
        ActiveDownloadCard(
          task = task,
          onPause = { viewModel.pauseDownload(task.id) },
          onResume = { viewModel.resumeDownload(task.id) },
          onRetry = { viewModel.retryDownload(task.id) },
          onCancel = { viewModel.cancelDownload(task.id) },
          onMoveToTop = { viewModel.moveDownloadToTop(task.id) },
          onCopyError = onCopyError,
          onOpen = {
            task.savedUri?.let { viewModel.openMediaUri(context, it, task.mimeType) }
          },
          onShare = {
            task.savedUri?.let { viewModel.shareMediaUri(context, it, task.mimeType, task.title) }
          },
          onDeleteToTrash = { onRequestDelete(task) },
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaylistGroupHeaderCard(
  groupTitle: String,
  tasks: List<ActiveDownloadItem>,
  onPauseAll: () -> Unit,
  onResumeAll: () -> Unit,
  onCancelAll: () -> Unit,
) {
  val ext = MiqassThemeExtras.colors
  val total = tasks.size
  val done = tasks.count { it.status == DownloadTaskStatus.COMPLETED }
  val avgProgress =
    if (total > 0) (tasks.sumOf { it.progressPercent.toDouble() } / (total * 100.0)).toFloat().coerceIn(0f, 1f)
    else 0f
  val canPause =
    tasks.any {
      it.status == DownloadTaskStatus.STARTING ||
        it.status == DownloadTaskStatus.DOWNLOADING ||
        it.status == DownloadTaskStatus.QUEUED ||
        it.status == DownloadTaskStatus.WAITING_FOR_NETWORK
    }
  val canResume =
    tasks.any {
      it.status == DownloadTaskStatus.PAUSED ||
        it.status == DownloadTaskStatus.WAITING_FOR_NETWORK
    }
  val canCancel = canPause || canResume

  Floating3DCard(
    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
    edgeColor = ext.secondaryEdge,
    depth = 4.dp,
    enableTilt = false,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(26.dp),
      )
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = groupTitle,
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = stringResource(R.string.playlist_group_progress, done, total),
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    Spacer(Modifier.height(8.dp))
    LinearProgressIndicator(
      progress = { avgProgress },
      modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)),
      color = MaterialTheme.colorScheme.primary,
      trackColor = MaterialTheme.colorScheme.surface,
    )
    if (canCancel) {
      Spacer(Modifier.height(8.dp))
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (canPause) {
          Tactile3DChip(
            selected = false,
            onClick = onPauseAll,
            label = stringResource(R.string.btn_pause_all),
            leadingIcon = Icons.Rounded.Pause,
          )
        }
        if (canResume) {
          Tactile3DChip(
            selected = true,
            onClick = onResumeAll,
            label = stringResource(R.string.btn_resume_all),
            leadingIcon = Icons.Rounded.PlayArrow,
            selectedColor = MaterialTheme.colorScheme.primary,
            selectedEdge = ext.primaryEdge,
            selectedInk = MaterialTheme.colorScheme.onPrimary,
          )
        }
        Tactile3DChip(
          selected = false,
          onClick = onCancelAll,
          label = stringResource(R.string.btn_cancel_all),
          leadingIcon = Icons.Rounded.Cancel,
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveDownloadCard(
  task: ActiveDownloadItem,
  onPause: () -> Unit,
  onResume: () -> Unit,
  onRetry: () -> Unit,
  onCancel: () -> Unit,
  onMoveToTop: () -> Unit,
  onCopyError: (String) -> Unit,
  onOpen: () -> Unit,
  onShare: () -> Unit,
  onDeleteToTrash: () -> Unit,
) {
  val ext = MiqassThemeExtras.colors

  val (stateLabel, stateBg, stateInk) =
    when (task.status) {
      DownloadTaskStatus.STARTING ->
        Triple(
          stringResource(R.string.state_starting),
          MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
          MaterialTheme.colorScheme.primary,
        )
      DownloadTaskStatus.QUEUED ->
        Triple(
          stringResource(R.string.state_queued),
          MaterialTheme.colorScheme.secondaryContainer,
          MaterialTheme.colorScheme.onSecondaryContainer,
        )
      DownloadTaskStatus.DOWNLOADING ->
        Triple(
          stringResource(R.string.state_downloading),
          MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
          MaterialTheme.colorScheme.primary,
        )
      DownloadTaskStatus.PAUSED ->
        Triple(
          stringResource(R.string.state_paused),
          MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f),
          MaterialTheme.colorScheme.tertiary,
        )
      DownloadTaskStatus.WAITING_FOR_NETWORK ->
        Triple(
          stringResource(R.string.state_waiting_network),
          MaterialTheme.colorScheme.tertiaryContainer,
          MaterialTheme.colorScheme.onTertiaryContainer,
        )
      DownloadTaskStatus.PROCESSING -> {
        val stageRes =
          when (task.processingStage) {
            ProcessingStage.MERGING -> R.string.stage_merging
            ProcessingStage.CONVERTING -> R.string.stage_converting
            ProcessingStage.TRIMMING -> R.string.stage_trimming
            ProcessingStage.SAVING -> R.string.stage_saving
            ProcessingStage.NONE -> R.string.state_processing
          }
        Triple(
          stringResource(stageRes),
          MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f),
          MaterialTheme.colorScheme.secondary,
        )
      }
      DownloadTaskStatus.COMPLETED ->
        Triple(
          stringResource(R.string.state_completed),
          ext.chartreuse,
          ext.chartreuseInk,
        )
      DownloadTaskStatus.FAILED ->
        Triple(
          stringResource(R.string.state_failed),
          MaterialTheme.colorScheme.error.copy(alpha = 0.18f),
          MaterialTheme.colorScheme.error,
        )
      DownloadTaskStatus.CANCELLED ->
        Triple(
          stringResource(R.string.state_cancelled),
          MaterialTheme.colorScheme.surfaceVariant,
          MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

  Floating3DCard(depth = 4.dp, enableTilt = false) {
    // Top row: thumbnail + title + platform/format + state badge
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier =
          Modifier
            .size(width = 72.dp, height = 52.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
      ) {
        OptimizedThumbnail(
          url = task.thumbnailUrl,
          contentDescription = task.title,
          widthDp = 72.dp,
          heightDp = 52.dp,
          fallbackIcon = if (task.isAudio) Icons.Rounded.Audiotrack else Icons.Rounded.Videocam,
          fallbackTint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.fillMaxSize(),
        )
      }

      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = task.title,
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        val quietQuality = task.actualQualityLabel ?: task.formatLabel
        Text(
          text = listOfNotNull(task.platformLabel, quietQuality, task.segmentLabel).joinToString(" • "),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Box(
        modifier =
          Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(stateBg)
            .padding(horizontal = 8.dp, vertical = 4.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          if (task.status == DownloadTaskStatus.WAITING_FOR_NETWORK) {
            Icon(
              imageVector = Icons.Rounded.WifiOff,
              contentDescription = null,
              tint = stateInk,
              modifier = Modifier.size(13.dp),
            )
          }
          Text(
            text = stateLabel,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = stateInk,
          )
        }
      }
    }

    Spacer(Modifier.height(10.dp))

    // Progress bar + 1-decimal % / Speed / ETA telemetry (synchronized SSOT)
    val progress = (task.progressPercent / 100f).coerceIn(0f, 1f)
    when (task.status) {
      DownloadTaskStatus.STARTING,
      DownloadTaskStatus.QUEUED -> {
        LinearProgressIndicator(
          modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
          color = MaterialTheme.colorScheme.primary,
          trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
      }
      DownloadTaskStatus.PROCESSING -> {
        if (progress > 0f) {
          LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            color = MaterialTheme.colorScheme.secondary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
          )
        } else {
          LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            color = MaterialTheme.colorScheme.secondary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
          )
        }
      }
      DownloadTaskStatus.DOWNLOADING,
      DownloadTaskStatus.PAUSED,
      DownloadTaskStatus.WAITING_FOR_NETWORK -> {
        if (progress > 0f || task.status != DownloadTaskStatus.DOWNLOADING) {
          LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            color =
              if (task.status == DownloadTaskStatus.DOWNLOADING) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.tertiary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
          )
        } else {
          LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
          )
        }
      }
      DownloadTaskStatus.COMPLETED -> {
        LinearProgressIndicator(
          progress = { 1f },
          modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
          color = MaterialTheme.colorScheme.secondary,
          trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
      }
      else -> Unit
    }

    if (task.status != DownloadTaskStatus.FAILED && task.status != DownloadTaskStatus.CANCELLED) {
      Spacer(Modifier.height(6.dp))
      val pctText =
        if (task.status == DownloadTaskStatus.STARTING && task.progressPercent <= 0f) {
          stringResource(R.string.state_starting)
        } else {
          task.formattedPercent()
        }
      val speedPart = if (task.speedText.isNotBlank()) " • ${task.speedText}" else ""
      val etaPart =
        if (task.etaSeconds > 0 && task.status == DownloadTaskStatus.DOWNLOADING) {
          " • ${stringResource(R.string.eta_remaining, task.formattedEta())}"
        } else ""
      val latencyPart =
        if (task.tapToFirstProgressMs != null && task.status != DownloadTaskStatus.COMPLETED) {
          " • ${stringResource(R.string.start_latency_badge, task.tapToFirstProgressMs)}"
        } else ""
      val extra =
        if (task.status == DownloadTaskStatus.COMPLETED && !task.displayPath.isNullOrBlank()) {
          " • ${stringResource(R.string.download_completed, task.displayPath)}"
        } else {
          "$speedPart$etaPart$latencyPart"
        }
      Text(
        text = "$pctText$extra",
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      if (!task.verifiedMediaInfo.isNullOrBlank()) {
        Spacer(Modifier.height(4.dp))
        val verifiedText =
          if (task.isAudio) stringResource(R.string.verified_audio_badge, task.verifiedMediaInfo)
          else stringResource(R.string.verified_video_badge, task.verifiedMediaInfo)
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          modifier =
            Modifier
              .clip(RoundedCornerShape(8.dp))
              .background(ext.chartreuse.copy(alpha = 0.25f))
              .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(14.dp),
          )
          Text(
            text = verifiedText,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }
    }

    if (task.status == DownloadTaskStatus.FAILED) {
      val reason = task.error?.let { err ->
        when (err) {
          is com.example.domain.model.DownloadError.NoInternet -> stringResource(R.string.err_no_internet)
          is com.example.domain.model.DownloadError.DrmProtected -> stringResource(R.string.err_drm)
          is com.example.domain.model.DownloadError.LoginRequired -> stringResource(R.string.err_login_required)
          is com.example.domain.model.DownloadError.PrivateOrDeleted -> stringResource(R.string.err_private)
          is com.example.domain.model.DownloadError.GeoBlocked -> stringResource(R.string.err_geo_blocked)
          is com.example.domain.model.DownloadError.RateLimited -> stringResource(R.string.err_rate_limited)
          is com.example.domain.model.DownloadError.UnsupportedSite -> stringResource(R.string.err_unsupported)
          is com.example.domain.model.DownloadError.QualityUnavailable ->
            stringResource(R.string.err_quality_unavailable, err.requestedQuality)
          is com.example.domain.model.DownloadError.Generic -> err.detail
          is com.example.domain.model.DownloadError.NoUrl -> stringResource(R.string.err_no_url)
        }
      } ?: stringResource(R.string.download_failed)
      Spacer(Modifier.height(6.dp))
      Text(
        text = reason,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Spacer(Modifier.height(10.dp))

    // State-aware controls
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      when (task.status) {
        DownloadTaskStatus.STARTING,
        DownloadTaskStatus.QUEUED,
        DownloadTaskStatus.DOWNLOADING -> {
          if (task.status == DownloadTaskStatus.QUEUED) {
            Tactile3DChip(
              selected = false,
              onClick = onMoveToTop,
              label = stringResource(R.string.btn_move_to_top),
              leadingIcon = Icons.Rounded.VerticalAlignTop,
            )
          }
          Tactile3DChip(
            selected = false,
            onClick = onPause,
            label = stringResource(R.string.btn_pause),
            leadingIcon = Icons.Rounded.Pause,
          )
          Tactile3DChip(
            selected = false,
            onClick = onCancel,
            label = stringResource(R.string.btn_cancel),
            leadingIcon = Icons.Rounded.Cancel,
          )
        }
        DownloadTaskStatus.PAUSED,
        DownloadTaskStatus.WAITING_FOR_NETWORK -> {
          Tactile3DChip(
            selected = true,
            onClick = onResume,
            label = stringResource(R.string.btn_resume),
            leadingIcon = Icons.Rounded.PlayArrow,
            selectedColor = MaterialTheme.colorScheme.primary,
            selectedEdge = ext.primaryEdge,
            selectedInk = MaterialTheme.colorScheme.onPrimary,
          )
          Tactile3DChip(
            selected = false,
            onClick = onMoveToTop,
            label = stringResource(R.string.btn_move_to_top),
            leadingIcon = Icons.Rounded.VerticalAlignTop,
          )
          Tactile3DChip(
            selected = false,
            onClick = onCancel,
            label = stringResource(R.string.btn_cancel),
            leadingIcon = Icons.Rounded.Cancel,
          )
        }
        DownloadTaskStatus.PROCESSING -> {
          Tactile3DChip(
            selected = false,
            onClick = onCancel,
            label = stringResource(R.string.btn_cancel),
            leadingIcon = Icons.Rounded.Cancel,
          )
        }
        DownloadTaskStatus.COMPLETED -> {
          Tactile3DChip(
            selected = true,
            onClick = onOpen,
            label = stringResource(R.string.btn_open_file),
            leadingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
            selectedColor = ext.chartreuse,
            selectedEdge = ext.chartreuseEdge,
            selectedInk = ext.chartreuseInk,
          )
          Tactile3DChip(
            selected = false,
            onClick = onShare,
            label = stringResource(R.string.btn_share_file),
            leadingIcon = Icons.Rounded.Share,
          )
          Tactile3DIconButton(
            onClick = onDeleteToTrash,
            icon = Icons.Rounded.Delete,
            contentDescription = stringResource(R.string.history_delete),
            iconTint = MaterialTheme.colorScheme.error,
            depth = 2.dp,
          )
        }
        DownloadTaskStatus.FAILED,
        DownloadTaskStatus.CANCELLED -> {
          Tactile3DChip(
            selected = true,
            onClick = onRetry,
            label = stringResource(R.string.btn_retry),
            leadingIcon = Icons.Rounded.Refresh,
            selectedColor = MaterialTheme.colorScheme.primary,
            selectedEdge = ext.primaryEdge,
            selectedInk = MaterialTheme.colorScheme.onPrimary,
          )
          val raw = task.rawErrorDetails
          if (!raw.isNullOrBlank()) {
            Tactile3DChip(
              selected = false,
              onClick = { onCopyError(raw) },
              label = stringResource(R.string.btn_copy_error),
              leadingIcon = Icons.Rounded.ContentCopy,
            )
          }
          Tactile3DIconButton(
            onClick = onDeleteToTrash,
            icon = Icons.Rounded.Delete,
            contentDescription = stringResource(R.string.history_delete),
            iconTint = MaterialTheme.colorScheme.error,
            depth = 2.dp,
          )
        }
      }
    }
  }
}
