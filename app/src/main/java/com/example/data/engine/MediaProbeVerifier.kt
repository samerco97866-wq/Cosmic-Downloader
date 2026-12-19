package com.example.data.engine

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import com.example.domain.model.AudioFormatType
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class VerifiedMediaMetadata(
  val width: Int = 0,
  val height: Int = 0,
  val videoCodec: String? = null,
  val audioCodec: String? = null,
  val audioBitrateKbps: Int? = null,
  val summaryBadge: String = "",
)

/**
 * Verifies the actual produced media file post-download using bundled libffprobe.so
 * (with Android MediaMetadataRetriever + MediaExtractor fallback if ffprobe cannot execute).
 */
object MediaProbeVerifier {

  fun verify(
    context: Context,
    file: File,
    isAudio: Boolean,
    audioFormat: AudioFormatType? = null,
  ): VerifiedMediaMetadata {
    if (!file.exists() || file.length() <= 0L) return VerifiedMediaMetadata()

    val probed =
      probeWithFfprobe(context, file)
        ?: probeWithAndroidApis(file, isAudio)

    val badge =
      if (isAudio) {
        buildAudioBadge(probed, file, audioFormat)
      } else {
        buildVideoBadge(probed)
      }
    return probed.copy(summaryBadge = badge)
  }

  private fun probeWithFfprobe(context: Context, file: File): VerifiedMediaMetadata? {
    return try {
      val nativeDir = context.applicationInfo?.nativeLibraryDir ?: return null
      val ffprobeBin = File(nativeDir, "libffprobe.so")
      if (!ffprobeBin.exists() || !ffprobeBin.canExecute()) return null

      val process =
        ProcessBuilder(
            ffprobeBin.absolutePath,
            "-v",
            "quiet",
            "-print_format",
            "json",
            "-show_streams",
            "-show_format",
            file.absolutePath,
          )
          .redirectErrorStream(true)
          .start()

      val finished = process.waitFor(5, TimeUnit.SECONDS)
      if (!finished) {
        process.destroyForcibly()
        return null
      }
      if (process.exitValue() != 0) return null
      val jsonText = process.inputStream.bufferedReader().use { it.readText() }
      parseFfprobeJson(jsonText)
    } catch (_: Exception) {
      null
    }
  }

  internal fun parseFfprobeJson(jsonText: String): VerifiedMediaMetadata? {
    if (jsonText.isBlank()) return null
    return try {
      val root = JSONObject(jsonText)
      val streams = root.optJSONArray("streams")
      var width = 0
      var height = 0
      var vCodec: String? = null
      var aCodec: String? = null
      var aBitrateBps = 0L

      if (streams != null) {
        for (i in 0 until streams.length()) {
          val s = streams.optJSONObject(i) ?: continue
          when (s.optString("codec_type")) {
            "video" -> {
              if (width == 0) {
                width = s.optInt("width", 0)
                height = s.optInt("height", 0)
                vCodec = s.optString("codec_name").takeIf { it.isNotBlank() }
              }
            }
            "audio" -> {
              if (aCodec == null) {
                aCodec = s.optString("codec_name").takeIf { it.isNotBlank() }
                aBitrateBps = s.optString("bit_rate").toLongOrNull() ?: 0L
              }
            }
          }
        }
      }

      if (aBitrateBps <= 0L) {
        val formatObj = root.optJSONObject("format")
        val fmtBitrate = formatObj?.optString("bit_rate")?.toLongOrNull() ?: 0L
        if (width == 0 && fmtBitrate > 0L) {
          aBitrateBps = fmtBitrate
        }
      }

      val audioKbps = if (aBitrateBps > 0L) (aBitrateBps / 1000L).toInt() else null
      VerifiedMediaMetadata(
        width = width,
        height = height,
        videoCodec = vCodec,
        audioCodec = aCodec,
        audioBitrateKbps = audioKbps,
      )
    } catch (_: Exception) {
      null
    }
  }

  private fun probeWithAndroidApis(file: File, isAudio: Boolean): VerifiedMediaMetadata {
    var width = 0
    var height = 0
    var bitrateKbps: Int? = null
    var vCodec: String? = null
    var aCodec: String? = null

    val retriever = MediaMetadataRetriever()
    try {
      retriever.setDataSource(file.absolutePath)
      width =
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
          ?: 0
      height =
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
          ?: 0
      val bps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
      if (isAudio && bps != null && bps > 0L) {
        bitrateKbps = (bps / 1000L).toInt()
      }
    } catch (_: Exception) {
    } finally {
      runCatching { retriever.release() }
    }

    val extractor = MediaExtractor()
    try {
      extractor.setDataSource(file.absolutePath)
      for (i in 0 until extractor.trackCount) {
        val fmt = extractor.getTrackFormat(i)
        val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
        if (mime.startsWith("video/")) {
          if (width == 0 && fmt.containsKey(MediaFormat.KEY_WIDTH)) {
            width = fmt.getInteger(MediaFormat.KEY_WIDTH)
          }
          if (height == 0 && fmt.containsKey(MediaFormat.KEY_HEIGHT)) {
            height = fmt.getInteger(MediaFormat.KEY_HEIGHT)
          }
          vCodec = vCodec ?: mime.removePrefix("video/")
        } else if (mime.startsWith("audio/")) {
          aCodec = aCodec ?: mime.removePrefix("audio/")
          if (bitrateKbps == null && fmt.containsKey(MediaFormat.KEY_BIT_RATE)) {
            val ab = fmt.getInteger(MediaFormat.KEY_BIT_RATE)
            if (ab > 0) bitrateKbps = ab / 1000
          }
        }
      }
    } catch (_: Exception) {
    } finally {
      runCatching { extractor.release() }
    }

    return VerifiedMediaMetadata(
      width = width,
      height = height,
      videoCodec = vCodec,
      audioCodec = aCodec,
      audioBitrateKbps = bitrateKbps,
    )
  }

  private fun buildVideoBadge(meta: VerifiedMediaMetadata): String {
    if (meta.width <= 0 || meta.height <= 0) return ""
    val res = "${meta.width}×${meta.height}"
    val codec = meta.videoCodec?.uppercase()?.let { " • $it" } ?: ""
    return "$res$codec"
  }

  private fun buildAudioBadge(
    meta: VerifiedMediaMetadata,
    file: File,
    audioFormat: AudioFormatType?,
  ): String {
    val extLabel = file.extension.uppercase().ifBlank { audioFormat?.extension?.uppercase() ?: "AUDIO" }
    val kbps = meta.audioBitrateKbps?.takeIf { it > 0 }
    return when {
      audioFormat == AudioFormatType.FLAC -> "FLAC • Lossless"
      kbps != null -> "$extLabel • $kbps kbps"
      else -> extLabel
    }
  }
}
