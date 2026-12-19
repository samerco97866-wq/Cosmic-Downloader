package com.example.domain.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.roundToInt

@Immutable
enum class AudioFormatType(
  val label: String,
  val extension: String,
  val ytDlpAudioFormat: String,
  val ytDlpQualityArg: String?,
  val bitrateKbps: Int,
  val mimeType: String,
) {
  MP3_320("MP3 320 kbps", "mp3", "mp3", "320K", 320, "audio/mpeg"),
  MP3_192("MP3 192 kbps", "mp3", "mp3", "192K", 192, "audio/mpeg"),
  MP3_128("MP3 128 kbps", "mp3", "mp3", "128K", 128, "audio/mpeg"),
  M4A("M4A (AAC)", "m4a", "m4a", "0", 192, "audio/mp4"),
  OPUS("OPUS", "opus", "opus", "0", 160, "audio/opus"),
  OGG("OGG (Vorbis)", "ogg", "vorbis", "192K", 192, "audio/ogg"),
  WAV("WAV (PCM)", "wav", "wav", null, 1411, "audio/wav"),
  FLAC("FLAC (Lossless)", "flac", "flac", null, 900, "audio/flac"),
}

@Immutable
data class VideoQualityOption(
  val id: String,
  val label: String,
  val height: Int,
  val exactWidth: Int = 0,
  val exactHeight: Int = 0,
  val formatSelector: String,
  val preferredContainer: String = "mp4",
  val isDirectHttp: Boolean = false,
  val estimatedTotalBytes: Long?,
  val isExactSize: Boolean,
  val isOptimistic: Boolean = false,
)

@Immutable
data class AudioFormatOption(
  val format: AudioFormatType,
  val sourceFormatId: String? = null,
  val sourceBitrateKbps: Int? = null,
  val sourceCodec: String? = null,
  val isDirectHttp: Boolean = false,
  val estimatedTotalBytes: Long?,
  val isExactSize: Boolean,
  val isOptimistic: Boolean = false,
)

enum class PlaylistUrlKind {
  SINGLE_VIDEO,
  VIDEO_IN_PLAYLIST,
  PLAYLIST_OR_COLLECTION,
}

enum class PlaylistItemAvailability {
  AVAILABLE,
  DELETED,
  PRIVATE,
  AGE_RESTRICTED,
  UNAVAILABLE,
}

@Immutable
data class PlaylistEntryItem(
  val index: Int,
  val id: String,
  val url: String,
  val title: String,
  val thumbnailUrl: String? = null,
  val durationSeconds: Double = 0.0,
  val availability: PlaylistItemAvailability = PlaylistItemAvailability.AVAILABLE,
  val selected: Boolean = availability == PlaylistItemAvailability.AVAILABLE,
  val detailsLoaded: Boolean = false,
  val isLoadingDetails: Boolean = false,
  val mediaInfo: MediaInfo? = null,
  val maxVideoHeight: Int? = null,
  val hasAudioStream: Boolean = true,
  val hasVideoStream: Boolean = true,
) {
  val isAvailable: Boolean
    get() = availability == PlaylistItemAvailability.AVAILABLE
}

@Immutable
data class PlaylistInfo(
  val url: String,
  val id: String,
  val title: String,
  val uploader: String? = null,
  val platform: DetectedPlatform,
  val entries: List<PlaylistEntryItem>,
  val isCapped: Boolean = false,
  val cappedLimit: Int = 0,
  val isFetchingDetails: Boolean = false,
)

object StandardQualityDefaults {
  val STANDARD_VIDEO_HEIGHTS: List<Int> = listOf(1080, 720, 480, 360)

  fun standardVideoOptions(): List<VideoQualityOption> =
    STANDARD_VIDEO_HEIGHTS.map { h ->
      VideoQualityOption(
        id = "std_$h",
        label = "${h}p",
        height = h,
        formatSelector = "",
        preferredContainer = "mp4",
        isDirectHttp = false,
        estimatedTotalBytes = null,
        isExactSize = false,
        isOptimistic = true,
      )
    }

  fun standardAudioOptions(): List<AudioFormatOption> =
    AudioFormatType.entries.map { fmt ->
      AudioFormatOption(
        format = fmt,
        sourceFormatId = null,
        isDirectHttp = false,
        estimatedTotalBytes = null,
        isExactSize = false,
        isOptimistic = true,
      )
    }
}

object QualityFallbackResolver {
  /**
   * Resolves requested video height against actually available options:
   * 1. Exact height match (never lower).
   * 2. Closest lower height.
   * 3. Closest higher height (only when nothing lower exists).
   */
  fun resolveVideoOption(
    requestedHeight: Int,
    available: List<VideoQualityOption>,
  ): VideoQualityOption? {
    val realOptions = available.filterNot { it.isOptimistic }
    if (realOptions.isEmpty()) return null
    if (requestedHeight <= 0) {
      return realOptions.maxByOrNull { it.height } ?: realOptions.first()
    }
    realOptions.firstOrNull { it.height == requestedHeight }?.let { return it }
    val closestLower =
      realOptions
        .filter { it.height in 1 until requestedHeight }
        .maxByOrNull { it.height }
    if (closestLower != null) return closestLower
    val closestHigher =
      realOptions
        .filter { it.height > requestedHeight }
        .minByOrNull { it.height }
    return closestHigher ?: realOptions.first()
  }

  /**
   * Resolves requested audio format & bitrate against actually available options:
   * 1. Exact match with a usable stream.
   * 2. Same container/extension with closest lower bitrate, then closest higher.
   * 3. Any available audio option with closest lower bitrate, then closest higher.
   */
  fun resolveAudioOption(
    requestedFormat: AudioFormatType,
    available: List<AudioFormatOption>,
  ): AudioFormatOption? {
    val realOptions = available.filterNot { it.isOptimistic }
    if (realOptions.isEmpty()) return null
    val usable = realOptions.filter { !it.sourceFormatId.isNullOrBlank() }.ifEmpty { realOptions }

    usable.firstOrNull { it.format == requestedFormat }?.let { return it }

    val sameExt = usable.filter { it.format.extension.equals(requestedFormat.extension, ignoreCase = true) }
    val pool = sameExt.ifEmpty { usable }
    val targetKbps = requestedFormat.bitrateKbps

    val lower =
      pool
        .filter { it.format.bitrateKbps <= targetKbps }
        .maxByOrNull { it.format.bitrateKbps }
    if (lower != null) return lower
    return pool.minByOrNull { it.format.bitrateKbps } ?: usable.first()
  }

  /**
   * Merges real inspected options with standard optimistic order so buttons never jump under
   * the user's finger: standard heights stay in their slot order if present, and any extra
   * resolutions (2160p, 1440p, 240p, 144p) appear cleanly in descending order outside them.
   */
  fun hasExactVideoHeight(height: Int, available: List<VideoQualityOption>): Boolean =
    available.any { !it.isOptimistic && it.height == height }

  fun hasExactAudioFormat(format: AudioFormatType, available: List<AudioFormatOption>): Boolean =
    available.any { !it.isOptimistic && it.format == format }

  /**
   * Counts how many loaded & available playlist entries have the exact requested video height.
   * Returns Pair(matchingCount, loadedAvailableCount).
   */
  fun countPlaylistVideoAvailability(
    entries: List<PlaylistEntryItem>,
    targetHeight: Int,
  ): Pair<Int, Int> {
    val loaded = entries.filter { it.isAvailable && it.detailsLoaded && it.mediaInfo != null }
    val matching = loaded.count { entry ->
      entry.mediaInfo!!.videoOptions.any { it.height == targetHeight }
    }
    return matching to loaded.size
  }

  fun countPlaylistAudioAvailability(
    entries: List<PlaylistEntryItem>,
    targetFormat: AudioFormatType,
  ): Pair<Int, Int> {
    val loaded = entries.filter { it.isAvailable && it.detailsLoaded && it.mediaInfo != null }
    val matching = loaded.count { entry ->
      entry.hasAudioStream &&
        entry.mediaInfo!!.audioOptions.any {
          it.format == targetFormat && !it.sourceFormatId.isNullOrBlank()
        }
    }
    return matching to loaded.size
  }

  fun estimatePlaylistTotalBytes(
    entries: List<PlaylistEntryItem>,
    isAudio: Boolean,
    requestedVideoHeight: Int,
    requestedAudioFormat: AudioFormatType,
  ): Pair<Long, Boolean> {
    var total = 0L
    var anyApprox = false
    entries.forEach { entry ->
      if (!entry.selected || !entry.isAvailable || !entry.detailsLoaded) return@forEach
      val info = entry.mediaInfo ?: return@forEach
      if (isAudio) {
        val resolved = resolveAudioOption(requestedAudioFormat, info.audioOptions)
        val bytes = resolved?.estimatedTotalBytes ?: 0L
        if (bytes > 0L) {
          total += bytes
          if (resolved?.isExactSize != true) anyApprox = true
        } else {
          anyApprox = true
        }
      } else {
        val resolved = resolveVideoOption(requestedVideoHeight, info.videoOptions)
        val bytes = resolved?.estimatedTotalBytes ?: 0L
        if (bytes > 0L) {
          total += bytes
          if (resolved?.isExactSize != true) anyApprox = true
        } else {
          anyApprox = true
        }
      }
    }
    return total to anyApprox
  }
}

@Immutable
data class StoryboardThumb(
  val url: String,
  val width: Int = 0,
  val height: Int = 0,
)

@Immutable
data class MediaPreview(
  val url: String,
  val title: String,
  val uploader: String?,
  val thumbnailUrl: String?,
  val platform: DetectedPlatform,
  val previewElapsedMs: Long,
)

@Immutable
data class MediaInfo(
  val url: String,
  val title: String,
  val uploader: String?,
  val thumbnailUrl: String?,
  val previewThumbnails: List<StoryboardThumb>,
  val durationSeconds: Double,
  val platform: DetectedPlatform,
  val videoOptions: List<VideoQualityOption>,
  val audioOptions: List<AudioFormatOption>,
  val extractorKey: String?,
  val infoJsonPath: String? = null,
  val sourceAudioBitrateKbps: Int? = null,
  val sourceAudioCodec: String? = null,
  val inspectElapsedMs: Long = 0L,
  val previewElapsedMs: Long = 0L,
  val fromCache: Boolean = false,
)

@Immutable
@Serializable
data class TimeSegment(
  val enabled: Boolean = false,
  val startSeconds: Double = 0.0,
  val endSeconds: Double = 0.0,
  val accurateCuts: Boolean = false,
) {
  val selectedDuration: Double
    get() = (endSeconds - startSeconds).coerceAtLeast(0.0)

  fun estimateBytes(totalBytes: Long?, totalDurationSeconds: Double): Long? {
    if (totalBytes == null || totalBytes <= 0L) return null
    if (!enabled || totalDurationSeconds <= 0.0) return totalBytes
    val ratio = (selectedDuration / totalDurationSeconds).coerceIn(0.0, 1.0)
    return (totalBytes * ratio).toLong().coerceAtLeast(1024L)
  }
}

@Immutable
sealed interface DownloadError {
  val rawDetails: String

  data class NoUrl(override val rawDetails: String = "") : DownloadError
  data class NoInternet(override val rawDetails: String = "") : DownloadError
  data class DrmProtected(override val rawDetails: String = "") : DownloadError
  data class LoginRequired(override val rawDetails: String = "") : DownloadError
  data class PrivateOrDeleted(override val rawDetails: String = "") : DownloadError
  data class GeoBlocked(override val rawDetails: String = "") : DownloadError
  data class RateLimited(override val rawDetails: String = "") : DownloadError
  data class UnsupportedSite(override val rawDetails: String = "") : DownloadError
  data class QualityUnavailable(val requestedQuality: String, override val rawDetails: String = "") : DownloadError
  data class Generic(val detail: String, override val rawDetails: String = detail) : DownloadError
}

enum class DownloadTaskStatus {
  STARTING,
  QUEUED,
  DOWNLOADING,
  PAUSED,
  WAITING_FOR_NETWORK,
  PROCESSING,
  COMPLETED,
  FAILED,
  CANCELLED,
}

enum class ProcessingStage {
  NONE,
  MERGING,
  CONVERTING,
  TRIMMING,
  SAVING,
}

@Immutable
data class ActiveDownloadItem(
  val id: String,
  val sourceUrl: String,
  val title: String,
  val platformKey: String,
  val platformLabel: String,
  val thumbnailUrl: String?,
  val isAudio: Boolean,
  val formatLabel: String,
  val videoHeight: Int = 720,
  val formatSelector: String? = null,
  val audioFormatName: String? = null,
  val preferredContainer: String = "mp4",
  val isDirectHttp: Boolean = false,
  val infoJsonPath: String? = null,
  val segmentEnabled: Boolean = false,
  val segmentStartSec: Double = 0.0,
  val segmentEndSec: Double = 0.0,
  val segmentAccurateCuts: Boolean = false,
  val segmentLabel: String? = null,
  val progressPercent: Float = 0f,
  val speedText: String = "",
  val etaSeconds: Long = 0L,
  val status: DownloadTaskStatus = DownloadTaskStatus.STARTING,
  val processingStage: ProcessingStage = ProcessingStage.NONE,
  val queueOrder: Long = 0L,
  val enqueuedAtMillis: Long = System.currentTimeMillis(),
  val tapToFirstProgressMs: Long? = null,
  val savedUri: String? = null,
  val displayPath: String? = null,
  val mimeType: String? = null,
  val verifiedMediaInfo: String? = null,
  val error: DownloadError? = null,
  val rawErrorDetails: String? = null,
  val requestedQualityLabel: String? = null,
  val actualQualityLabel: String? = null,
  val groupId: String? = null,
  val groupTitle: String? = null,
) {
  fun formattedPercent(): String {
    val clamped = progressPercent.coerceIn(0f, 100f)
    return if (clamped >= 99.95f) "100%"
    else String.format(Locale.US, "%.1f%%", clamped)
  }

  fun formattedEta(): String = MediaFormatUtils.formatDurationHms(etaSeconds.toDouble())
}

object MediaFormatUtils {
  fun formatDurationHms(totalSecDouble: Double, showTenths: Boolean = false): String {
    val clamped = totalSecDouble.coerceAtLeast(0.0)
    val wholeSecs = clamped.toLong()
    val hrs = wholeSecs / 3600
    val mins = (wholeSecs % 3600) / 60
    val secs = wholeSecs % 60
    val base =
      if (hrs > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
      } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
      }
    return if (showTenths) {
      val tenths = ((clamped - wholeSecs) * 10).roundToInt().coerceIn(0, 9)
      if (tenths > 0) "$base.$tenths" else base
    } else {
      base
    }
  }

  fun formatFullHmsAlways(totalSecDouble: Double): String {
    val wholeSecs = totalSecDouble.coerceAtLeast(0.0).toLong()
    val hrs = wholeSecs / 3600
    val mins = (wholeSecs % 3600) / 60
    val secs = wholeSecs % 60
    return String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
  }

  fun parseTimeInput(raw: String): Double? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val parts = trimmed.split(":")
    return try {
      when (parts.size) {
        1 -> parts[0].toDoubleOrNull()?.takeIf { it >= 0.0 }
        2 -> {
          val m = parts[0].toIntOrNull() ?: return null
          val s = parts[1].toDoubleOrNull() ?: return null
          if (m < 0 || s < 0 || s >= 60.0) null else m * 60.0 + s
        }
        3 -> {
          val h = parts[0].toIntOrNull() ?: return null
          val m = parts[1].toIntOrNull() ?: return null
          val s = parts[2].toDoubleOrNull() ?: return null
          if (h < 0 || m < 0 || m >= 60 || s < 0 || s >= 60.0) null else h * 3600.0 + m * 60.0 + s
        }
        else -> null
      }
    } catch (_: Exception) {
      null
    }
  }

  fun formatYtDlpTimestamp(seconds: Double): String {
    val clamped = seconds.coerceAtLeast(0.0)
    val whole = clamped.toLong()
    val millis = ((clamped - whole) * 1000).roundToInt().coerceIn(0, 999)
    val h = whole / 3600
    val m = (whole % 3600) / 60
    val s = whole % 60
    return if (millis > 0) {
      String.format(Locale.US, "%02d:%02d:%02d.%03d", h, m, s, millis)
    } else {
      String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }
  }

  fun formatBytes(bytes: Long?, approx: Boolean = false): String {
    if (bytes == null || bytes <= 0L) return "—"
    val prefix = if (approx) "≈ " else ""
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
      bytes >= gb -> String.format(Locale.US, "%s%.2f GB", prefix, bytes / gb)
      bytes >= mb -> String.format(Locale.US, "%s%.1f MB", prefix, bytes / mb)
      bytes >= kb -> String.format(Locale.US, "%s%.0f KB", prefix, bytes / kb)
      else -> "$prefix$bytes B"
    }
  }
}
