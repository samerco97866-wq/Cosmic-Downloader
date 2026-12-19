package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.AudioFormatType
import com.example.domain.model.DownloadError
import com.example.domain.model.MediaFormatUtils
import com.example.domain.model.PlaylistEntryItem
import com.example.domain.model.PlaylistInfo
import com.example.domain.model.PlaylistItemAvailability
import com.example.domain.model.QualityFallbackResolver
import com.example.domain.model.StandardQualityDefaults
import com.example.ui.theme.MiqassThemeExtras
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaylistOptionsContent(
  playlistInfo: PlaylistInfo?,
  isLoadingFlat: Boolean,
  playlistError: DownloadError?,
  isAudioMode: Boolean,
  selectedVideoHeight: Int,
  selectedAudioFormat: AudioFormatType,
  loadedCount: Int,
  totalCount: Int,
  onSelectTab: (Boolean) -> Unit,
  onSelectVideoHeight: (Int) -> Unit,
  onSelectAudioFormat: (AudioFormatType) -> Unit,
  onToggleEntry: (String) -> Unit,
  onSelectAll: () -> Unit,
  onDeselectAll: () -> Unit,
  onVisibleIndicesChanged: (List<Int>) -> Unit,
  onDownloadSelected: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val ext = MiqassThemeExtras.colors

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (isLoadingFlat && playlistInfo == null) {
      Floating3DCard(depth = 4.dp, enableTilt = false) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        ) {
          CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
            strokeWidth = 2.5.dp,
          )
          Text(
            text = stringResource(R.string.playlist_loading_list),
            style = MaterialTheme.typography.titleMedium,
          )
        }
      }
      return@Column
    }

    if (playlistError != null && playlistInfo == null) {
      DownloadErrorCard(error = playlistError)
      return@Column
    }

    val playlist = playlistInfo ?: return@Column

    val selectedCount by remember(playlist.entries) {
      derivedStateOf { playlist.entries.count { it.selected && it.isAvailable } }
    }
    val (estTotalBytes, isAnyApprox) =
      remember(playlist.entries, isAudioMode, selectedVideoHeight, selectedAudioFormat) {
        QualityFallbackResolver.estimatePlaylistTotalBytes(
          entries = playlist.entries,
          isAudio = isAudioMode,
          requestedVideoHeight = selectedVideoHeight,
          requestedAudioFormat = selectedAudioFormat,
        )
      }

    // Playlist header card
    Floating3DCard(depth = 5.dp, enableTilt = false) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier =
            Modifier
              .size(48.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(28.dp),
          )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = playlist.title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            PlatformBadge(platform = playlist.platform)
            Text(
              text = stringResource(R.string.playlist_items_badge, playlist.entries.size),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (!playlist.uploader.isNullOrBlank()) {
            Text(
              text = playlist.uploader,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
      if (playlist.isCapped) {
        Spacer(Modifier.height(6.dp))
        Text(
          text = stringResource(R.string.playlist_capped_note, playlist.cappedLimit),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.secondary,
        )
      }
    }

    // Quality / Format selector with per-option availability counts (e.g. "18 of 20")
    Floating3DCard(depth = 4.dp, enableTilt = false) {
      Tactile3DSegmentedBar(
        options =
          listOf(
            stringResource(R.string.tab_video) to Icons.Rounded.Videocam,
            stringResource(R.string.tab_audio) to Icons.Rounded.Audiotrack,
          ),
        selectedIndex = if (isAudioMode) 1 else 0,
        onSelect = { onSelectTab(it == 1) },
      )
      Spacer(Modifier.height(10.dp))
      Text(
        text =
          if (isAudioMode) stringResource(R.string.select_audio_format)
          else stringResource(R.string.select_quality),
        style = MaterialTheme.typography.titleMedium,
      )
      Spacer(Modifier.height(8.dp))
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (!isAudioMode) {
          StandardQualityDefaults.STANDARD_VIDEO_HEIGHTS.forEach { height ->
            val (matchCount, loadedAvailCount) =
              QualityFallbackResolver.countPlaylistVideoAvailability(playlist.entries, height)
            val sub =
              if (loadedAvailCount > 0) stringResource(R.string.playlist_available_count, matchCount, loadedAvailCount)
              else null
            Tactile3DChip(
              selected = selectedVideoHeight == height,
              onClick = { onSelectVideoHeight(height) },
              label = "${height}p",
              subLabel = sub,
            )
          }
        } else {
          AudioFormatType.entries.forEach { fmt ->
            val (matchCount, loadedAvailCount) =
              QualityFallbackResolver.countPlaylistAudioAvailability(playlist.entries, fmt)
            val sub =
              if (loadedAvailCount > 0) stringResource(R.string.playlist_available_count, matchCount, loadedAvailCount)
              else null
            Tactile3DChip(
              selected = selectedAudioFormat == fmt,
              onClick = { onSelectAudioFormat(fmt) },
              label = fmt.label,
              subLabel = sub,
            )
          }
        }
      }
    }

    // Select all / Deselect all + live selected count & estimated total size
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Tactile3DChip(
          selected = false,
          onClick = onSelectAll,
          label = stringResource(R.string.playlist_select_all),
          leadingIcon = Icons.Rounded.CheckBox,
          modifier = Modifier.testTag("playlist_select_all_button"),
        )
        Tactile3DChip(
          selected = false,
          onClick = onDeselectAll,
          label = stringResource(R.string.playlist_deselect_all),
          leadingIcon = Icons.Rounded.CheckBoxOutlineBlank,
          modifier = Modifier.testTag("playlist_deselect_all_button"),
        )
      }
      val summaryText =
        if (estTotalBytes > 0L) {
          stringResource(
            R.string.playlist_selected_summary,
            selectedCount,
            MediaFormatUtils.formatBytes(estTotalBytes, approx = isAnyApprox),
          )
        } else {
          stringResource(R.string.playlist_selected_count_only, selectedCount)
        }
      Text(
        text = summaryText,
        style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    // Entries list with visible-item prioritization for Stage 2 detail fetching
    val listState = rememberLazyListState()
    LaunchedEffect(listState, playlist.id) {
      snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.index } }
        .distinctUntilChanged()
        .map { it }
        .collect { visibleIndices ->
          val entryIndices =
            visibleIndices.mapNotNull { idx -> playlist.entries.getOrNull(idx)?.index }
          if (entryIndices.isNotEmpty()) {
            onVisibleIndicesChanged(entryIndices)
          }
        }
    }

    LazyColumn(
      state = listState,
      modifier =
        Modifier
          .fillMaxWidth()
          .heightIn(max = 320.dp)
          .clip(RoundedCornerShape(16.dp))
          .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
          .border(1.dp, ext.surfaceEdge.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
          .padding(horizontal = 6.dp, vertical = 6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      items(items = playlist.entries, key = { it.id }, contentType = { "playlist_entry" }) { entry ->
        PlaylistEntryRow(
          entry = entry,
          isAudioMode = isAudioMode,
          selectedVideoHeight = selectedVideoHeight,
          onToggle = { onToggleEntry(entry.id) },
        )
      }
    }

    // Quiet "Processing…" line while Stage 2 runs in background
    AnimatedVisibility(
      visible = playlist.isFetchingDetails,
      enter = fadeIn(),
      exit = fadeOut(),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        val statusText =
          if (totalCount > 0) "${stringResource(R.string.processing_quiet)} ($loadedCount/$totalCount)"
          else stringResource(R.string.processing_quiet)
        Text(
          text = statusText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
        )
      }
    }

    // Primary download button
    Tactile3DButton(
      onClick = onDownloadSelected,
      enabled = selectedCount > 0,
      modifier = Modifier.fillMaxWidth().testTag("playlist_download_button"),
    ) {
      Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(22.dp))
      Spacer(Modifier.width(8.dp))
      Text(
        text = stringResource(R.string.playlist_download_n, selectedCount),
        style = MaterialTheme.typography.titleMedium,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaylistEntryRow(
  entry: PlaylistEntryItem,
  isAudioMode: Boolean,
  selectedVideoHeight: Int,
  onToggle: () -> Unit,
) {
  val ext = MiqassThemeExtras.colors
  val isAvailable = entry.isAvailable
  val rowAlpha = if (isAvailable) 1f else 0.56f

  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surface)
        .clickable(enabled = isAvailable, onClick = onToggle)
        .padding(horizontal = 6.dp, vertical = 6.dp)
        .alpha(rowAlpha),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Checkbox(
      checked = entry.selected && isAvailable,
      onCheckedChange = if (isAvailable) { _ -> onToggle() } else null,
      enabled = isAvailable,
      colors =
        CheckboxDefaults.colors(
          checkedColor = MaterialTheme.colorScheme.primary,
          uncheckedColor = MaterialTheme.colorScheme.outline,
        ),
    )

    Box(
      modifier =
        Modifier
          .size(width = 64.dp, height = 44.dp)
          .clip(RoundedCornerShape(8.dp))
          .background(MaterialTheme.colorScheme.surfaceVariant),
      contentAlignment = Alignment.Center,
    ) {
      OptimizedThumbnail(
        url = entry.thumbnailUrl,
        contentDescription = entry.title,
        widthDp = 64.dp,
        heightDp = 44.dp,
        fallbackIcon = if (isAudioMode) Icons.Rounded.Audiotrack else Icons.Rounded.Videocam,
        fallbackTint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxSize(),
      )
      if (entry.durationSeconds > 0.0) {
        Box(
          modifier =
            Modifier
              .align(Alignment.BottomEnd)
              .padding(2.dp)
              .clip(RoundedCornerShape(4.dp))
              .background(MaterialTheme.colorScheme.background.copy(alpha = 0.85f))
              .padding(horizontal = 4.dp, vertical = 1.dp),
        ) {
          Text(
            text = MediaFormatUtils.formatDurationHms(entry.durationSeconds),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onBackground,
          )
        }
      }
    }

    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
      Text(
        text = entry.title,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        color = MaterialTheme.colorScheme.onSurface,
      )

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        if (!isAvailable) {
          val badgeLabel =
            when (entry.availability) {
              PlaylistItemAvailability.DELETED -> stringResource(R.string.playlist_status_deleted)
              PlaylistItemAvailability.PRIVATE -> stringResource(R.string.playlist_status_private)
              PlaylistItemAvailability.AGE_RESTRICTED -> stringResource(R.string.playlist_status_age)
              PlaylistItemAvailability.UNAVAILABLE -> stringResource(R.string.playlist_status_unavailable)
              PlaylistItemAvailability.AVAILABLE -> ""
            }
          if (badgeLabel.isNotBlank()) {
            Box(
              modifier =
                Modifier
                  .clip(RoundedCornerShape(6.dp))
                  .background(MaterialTheme.colorScheme.error.copy(alpha = 0.16f))
                  .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
              Text(
                text = badgeLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Bold,
              )
            }
          }
        } else if (entry.detailsLoaded) {
          val maxH = entry.maxVideoHeight
          if (maxH != null && maxH > 0) {
            Text(
              text = stringResource(R.string.playlist_max_quality, "${maxH}p"),
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!isAudioMode && maxH < selectedVideoHeight) {
              Box(
                modifier =
                  Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
              ) {
                Text(
                  text = stringResource(R.string.playlist_lower_than_selected),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.tertiary,
                )
              }
            }
          }
          if (!entry.hasVideoStream) {
            Text(
              text = stringResource(R.string.playlist_missing_video),
              style = MaterialTheme.typography.labelSmall,
              color = ext.secondaryEdge,
            )
          }
          if (!entry.hasAudioStream) {
            Text(
              text = stringResource(R.string.playlist_missing_audio),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.error,
            )
          }
        } else if (entry.isLoadingDetails) {
          Text(
            text = stringResource(R.string.processing_quiet),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
          )
        }
      }
    }
  }
}
