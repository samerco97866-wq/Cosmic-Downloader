package com.example.service

import com.example.data.local.TrashEntity
import com.example.domain.model.AudioFormatOption
import com.example.domain.model.AudioFormatType
import com.example.domain.model.DetectedPlatform
import com.example.domain.model.MediaInfo
import com.example.domain.model.MediaPreview
import com.example.domain.model.PlatformRegistry
import com.example.domain.model.PlaylistEntryItem
import com.example.domain.model.QualityFallbackResolver
import com.example.domain.model.TimeSegment
import com.example.domain.model.VideoQualityOption

/**
 * Single source of truth for constructing [DownloadRequestSpec] across every entry point:
 * - Normal single-video download (analyzed)
 * - Immediate optimistic single-video download (tapped before analysis finishes)
 * - Share sheet single-video and playlist downloads
 * - Main screen playlist downloads (analyzed or optimistic)
 * - Trash re-download
 *
 * All paths share the same quality-fallback rules and default to live full-URL execution
 * (`infoJsonPath = null`) so stale `--load-info-json` payloads never break downloads.
 */
object DownloadRequestBuilder {

  /**
   * Builds a resilient yt-dlp video format selector that strictly prefers the exact requested
   * height first, then falls back silently to the closest lower height, and finally best available.
   */
  fun buildSafeVideoSelector(height: Int): String =
    if (height > 0) {
      "bestvideo[height=$height]+bestaudio/best[height=$height]/" +
        "bestvideo[height<=$height]+bestaudio/best[height<=$height]/" +
        "bestvideo+bestaudio/best"
    } else {
      "bestvideo+bestaudio/best"
    }

  fun buildSafeAudioSelector(): String = "bestaudio/best"

  fun fromSingleVideo(
    rawUrl: String,
    platformHint: DetectedPlatform?,
    platformLabel: String,
    preview: MediaPreview?,
    mediaInfo: MediaInfo?,
    isAudio: Boolean,
    selectedVideoHeight: Int,
    selectedAudioFormat: AudioFormatType,
    segment: TimeSegment = TimeSegment(),
    groupId: String? = null,
    groupTitle: String? = null,
    useSavedInfoJson: Boolean = false,
  ): DownloadRequestSpec? {
    val cleanUrl =
      mediaInfo?.url?.takeIf { it.isNotBlank() }
        ?: PlatformRegistry.extractFirstUrl(rawUrl)
        ?: return null
    val normalizedUrl = PlatformRegistry.stripPlaylistParam(cleanUrl)
    val platform = mediaInfo?.platform ?: preview?.platform ?: platformHint ?: PlatformRegistry.detect(normalizedUrl)
    val title =
      mediaInfo?.title?.takeIf { it.isNotBlank() }
        ?: preview?.title?.takeIf { it.isNotBlank() }
        ?: platformLabel
    val thumb = mediaInfo?.thumbnailUrl ?: preview?.thumbnailUrl
    val requestedLabel =
      if (isAudio) selectedAudioFormat.label
      else if (selectedVideoHeight > 0) "${selectedVideoHeight}p" else "Best"

    val safeSegment =
      if (segment.enabled && segment.endSeconds > segment.startSeconds) segment
      else TimeSegment(enabled = false, startSeconds = 0.0, endSeconds = segment.endSeconds, accurateCuts = segment.accurateCuts)

    if (mediaInfo != null) {
      if (isAudio) {
        val resolved = QualityFallbackResolver.resolveAudioOption(selectedAudioFormat, mediaInfo.audioOptions)
        val audioOpt =
          resolved ?: AudioFormatOption(
            format = selectedAudioFormat,
            sourceFormatId = buildSafeAudioSelector(),
            isDirectHttp = false,
            estimatedTotalBytes = null,
            isExactSize = false,
            isOptimistic = false,
          )
        return DownloadRequestSpec(
          url = normalizedUrl,
          title = title,
          platform = platform,
          platformLabel = platformLabel,
          thumbnailUrl = thumb,
          isAudio = true,
          videoOption = null,
          audioOption = audioOpt,
          infoJsonPath = if (useSavedInfoJson) mediaInfo.infoJsonPath else null,
          segment = safeSegment,
          requestedQualityLabel = requestedLabel,
          actualQualityLabel = audioOpt.format.label,
          groupId = groupId,
          groupTitle = groupTitle,
        )
      } else {
        val resolved = QualityFallbackResolver.resolveVideoOption(selectedVideoHeight, mediaInfo.videoOptions)
        val videoOpt =
          resolved ?: VideoQualityOption(
            id = "safe_${selectedVideoHeight}",
            label = requestedLabel,
            height = selectedVideoHeight,
            formatSelector = buildSafeVideoSelector(selectedVideoHeight),
            preferredContainer = "mp4",
            isDirectHttp = false,
            estimatedTotalBytes = null,
            isExactSize = false,
            isOptimistic = false,
          )
        return DownloadRequestSpec(
          url = normalizedUrl,
          title = title,
          platform = platform,
          platformLabel = platformLabel,
          thumbnailUrl = thumb,
          isAudio = false,
          videoOption = videoOpt,
          audioOption = null,
          infoJsonPath = if (useSavedInfoJson) mediaInfo.infoJsonPath else null,
          segment = safeSegment,
          requestedQualityLabel = requestedLabel,
          actualQualityLabel = videoOpt.label,
          groupId = groupId,
          groupTitle = groupTitle,
        )
      }
    }

    // Immediate tap before analysis completes: queue optimistically so DownloadCoordinator
    // resolves exact or closest lower quality quietly in the background without ever failing.
    return if (isAudio) {
      DownloadRequestSpec(
        url = normalizedUrl,
        title = title,
        platform = platform,
        platformLabel = platformLabel,
        thumbnailUrl = thumb,
        isAudio = true,
        videoOption = null,
        audioOption =
          AudioFormatOption(
            format = selectedAudioFormat,
            sourceFormatId = null,
            isDirectHttp = false,
            estimatedTotalBytes = null,
            isExactSize = false,
            isOptimistic = true,
          ),
        infoJsonPath = null,
        segment = safeSegment,
        requestedQualityLabel = requestedLabel,
        actualQualityLabel = null,
        groupId = groupId,
        groupTitle = groupTitle,
      )
    } else {
      DownloadRequestSpec(
        url = normalizedUrl,
        title = title,
        platform = platform,
        platformLabel = platformLabel,
        thumbnailUrl = thumb,
        isAudio = false,
        videoOption =
          VideoQualityOption(
            id = "std_${selectedVideoHeight}",
            label = requestedLabel,
            height = selectedVideoHeight,
            formatSelector = "",
            preferredContainer = "mp4",
            isDirectHttp = false,
            estimatedTotalBytes = null,
            isExactSize = false,
            isOptimistic = true,
          ),
        audioOption = null,
        infoJsonPath = null,
        segment = safeSegment,
        requestedQualityLabel = requestedLabel,
        actualQualityLabel = null,
        groupId = groupId,
        groupTitle = groupTitle,
      )
    }
  }

  fun fromPlaylistEntry(
    entry: PlaylistEntryItem,
    platformLabel: String,
    isAudio: Boolean,
    selectedVideoHeight: Int,
    selectedAudioFormat: AudioFormatType,
    groupId: String,
    groupTitle: String,
  ): DownloadRequestSpec? {
    if (entry.detailsLoaded && entry.mediaInfo != null) {
      if (isAudio && !entry.hasAudioStream) return null
      if (!isAudio && !entry.hasVideoStream) return null
    }
    return fromSingleVideo(
      rawUrl = entry.url,
      platformHint = entry.mediaInfo?.platform,
      platformLabel = platformLabel,
      preview =
        MediaPreview(
          url = entry.url,
          title = entry.title,
          uploader = null,
          thumbnailUrl = entry.thumbnailUrl,
          platform = entry.mediaInfo?.platform ?: PlatformRegistry.detect(entry.url),
          previewElapsedMs = 0L,
        ),
      mediaInfo = if (entry.detailsLoaded) entry.mediaInfo else null,
      isAudio = isAudio,
      selectedVideoHeight = selectedVideoHeight,
      selectedAudioFormat = selectedAudioFormat,
      segment = TimeSegment(),
      groupId = groupId,
      groupTitle = groupTitle,
      useSavedInfoJson = false,
    )
  }

  fun fromTrash(item: TrashEntity): DownloadRequestSpec {
    val cleanUrl = PlatformRegistry.stripPlaylistParam(PlatformRegistry.extractFirstUrl(item.sourceUrl) ?: item.sourceUrl)
    val platform = PlatformRegistry.detect(cleanUrl)
    val requestedLabel =
      item.formatLabel.takeIf { it.isNotBlank() }
        ?: if (item.isAudio) AudioFormatType.MP3_320.label
        else if (item.videoHeight > 0) "${item.videoHeight}p" else "Best"

    val segment =
      if (item.segmentEnabled && item.segmentEndSec > item.segmentStartSec) {
        TimeSegment(
          enabled = true,
          startSeconds = item.segmentStartSec,
          endSeconds = item.segmentEndSec,
          accurateCuts = item.segmentAccurateCuts,
        )
      } else {
        TimeSegment()
      }

    return if (item.isAudio) {
      val audioFmt =
        item.audioFormatName?.let { name -> AudioFormatType.entries.firstOrNull { it.name == name } }
          ?: AudioFormatType.MP3_320
      DownloadRequestSpec(
        url = cleanUrl,
        title = item.title,
        platform = platform,
        platformLabel = item.platformName,
        thumbnailUrl = item.thumbnailUrl,
        isAudio = true,
        videoOption = null,
        audioOption =
          AudioFormatOption(
            format = audioFmt,
            sourceFormatId = item.formatSelector?.takeIf { it.isNotBlank() } ?: buildSafeAudioSelector(),
            isDirectHttp = item.isDirectHttp,
            estimatedTotalBytes = null,
            isExactSize = false,
            isOptimistic = false,
          ),
        infoJsonPath = null,
        segment = segment,
        requestedQualityLabel = requestedLabel,
        actualQualityLabel = audioFmt.label,
      )
    } else {
      val selector = item.formatSelector?.takeIf { it.isNotBlank() } ?: buildSafeVideoSelector(item.videoHeight)
      DownloadRequestSpec(
        url = cleanUrl,
        title = item.title,
        platform = platform,
        platformLabel = item.platformName,
        thumbnailUrl = item.thumbnailUrl,
        isAudio = false,
        videoOption =
          VideoQualityOption(
            id = "trash_${item.videoHeight}",
            label = requestedLabel,
            height = item.videoHeight,
            formatSelector = selector,
            preferredContainer = item.preferredContainer.ifBlank { "mp4" },
            isDirectHttp = item.isDirectHttp,
            estimatedTotalBytes = null,
            isExactSize = false,
            isOptimistic = false,
          ),
        audioOption = null,
        infoJsonPath = null,
        segment = segment,
        requestedQualityLabel = requestedLabel,
        actualQualityLabel = requestedLabel,
      )
    }
  }
}
