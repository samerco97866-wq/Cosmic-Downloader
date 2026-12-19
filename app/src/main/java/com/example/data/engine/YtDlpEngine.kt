package com.example.data.engine

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.example.data.security.EncryptedCookieStore
import com.example.domain.model.AudioFormatOption
import com.example.domain.model.AudioFormatType
import com.example.domain.model.DetectedPlatform
import com.example.domain.model.DownloadError
import com.example.domain.model.MediaFormatUtils
import com.example.domain.model.MediaInfo
import com.example.domain.model.MediaPreview
import com.example.domain.model.PlatformRegistry
import com.example.domain.model.PlaylistEntryItem
import com.example.domain.model.PlaylistInfo
import com.example.domain.model.PlaylistItemAvailability
import com.example.domain.model.ProcessingStage
import com.example.domain.model.QualityFallbackResolver
import com.example.domain.model.StoryboardThumb
import com.example.domain.model.TimeSegment
import com.example.domain.model.VideoQualityOption
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

sealed class EngineResult<out T> {
  data class Success<T>(val data: T) : EngineResult<T>()
  data class Failure(val error: DownloadError) : EngineResult<Nothing>()
}

enum class EngineUpdateResult {
  UPDATED,
  ALREADY_UP_TO_DATE,
  FAILED,
}

data class SavedMediaResult(
  val uri: Uri,
  val displayPath: String,
  val mimeType: String,
  val sizeBytes: Long,
  val verifiedMediaInfo: String = "",
)

private data class CachedInspection(
  val info: MediaInfo,
  val cachedAtMillis: Long,
)

internal data class ParsedFormat(
  val formatId: String,
  val ext: String,
  val vcodec: String,
  val acodec: String,
  val width: Int,
  val height: Int,
  val tbr: Double,
  val abr: Double,
  val fps: Int,
  val protocol: String,
  val fileSize: Long,
  val fileSizeApproximate: Long,
  val formatNote: String,
) {
  val hasVideo: Boolean
    get() = vcodec.isNotBlank() && vcodec != "none"

  val hasAudio: Boolean
    get() = acodec.isNotBlank() && acodec != "none"

  val isAudioOnly: Boolean
    get() = !hasVideo && hasAudio

  val isVideoOnly: Boolean
    get() = hasVideo && !hasAudio

  val isDirectHttp: Boolean
    get() {
      val p = protocol.lowercase(Locale.US)
      return (p == "https" || p == "http") &&
        !p.contains("m3u8") &&
        !p.contains("dash")
    }

  val isMp4OrAvc: Boolean
    get() = ext.equals("mp4", ignoreCase = true) ||
      vcodec.startsWith("avc", ignoreCase = true) ||
      vcodec.startsWith("h264", ignoreCase = true)
}

class YtDlpEngine(
  private val context: Context,
  private val cookieStore: EncryptedCookieStore,
) {
  private val ytDlpInitMutex = Mutex()
  private val mediaToolsInitMutex = Mutex()
  @Volatile private var ytDlpInitialized = false
  @Volatile private var mediaToolsInitialized = false
  @Volatile private var aria2Available = false
  @Volatile var lastWarmStartMs: Long = 0L
    private set

  private val inspectScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val inspectionCache = ConcurrentHashMap<String, CachedInspection>()
  private val inFlightInspections = ConcurrentHashMap<String, Deferred<EngineResult<MediaInfo>>>()
  private val previewListeners = ConcurrentHashMap<String, CopyOnWriteArrayList<(MediaPreview) -> Unit>>()
  private val cacheTtlMillis = 15 * 60 * 1000L
  private val ytDlpCacheDir: File by lazy {
    File(context.filesDir, "ytdlp_cache").apply { mkdirs() }
  }
  private val infoCacheDir: File by lazy {
    File(context.filesDir, "info_cache").apply { mkdirs() }
  }

  fun getCachedInfo(rawInput: String): MediaInfo? {
    val cleanUrl = PlatformRegistry.extractFirstUrl(rawInput) ?: return null
    val now = System.currentTimeMillis()
    val cached = inspectionCache[cleanUrl]
    if (cached != null) {
      val jsonOk = cached.info.infoJsonPath?.let { File(it).exists() } ?: false
      if (now - cached.cachedAtMillis <= cacheTtlMillis && jsonOk) {
        return cached.info.copy(fromCache = true, inspectElapsedMs = 1L)
      }
      inspectionCache.remove(cleanUrl)
    }

    // Check persisted info_cache JSON so repeated links open in <30ms even after app restarts
    val diskFile = File(infoCacheDir, "${sha256Hex(cleanUrl)}.json")
    if (diskFile.exists() && diskFile.length() > 0L && (now - diskFile.lastModified() <= cacheTtlMillis)) {
      return runCatching {
        val jsonText = diskFile.readText(Charsets.UTF_8)
        val platform = PlatformRegistry.detect(cleanUrl)
        val parsed =
          parseInfoJson(
            cleanUrl = cleanUrl,
            jsonText = jsonText,
            platform = platform,
            infoJsonPath = diskFile.absolutePath,
            inspectElapsedMs = 5L,
            previewElapsedMs = 0L,
            fromCache = true,
          )
        if (parsed.videoOptions.isEmpty() && parsed.audioOptions.isEmpty()) {
          diskFile.delete()
          return null
        }
        inspectionCache[cleanUrl] = CachedInspection(parsed, diskFile.lastModified())
        Log.d("CosmicInspect", "cache_hit=disk url=${cleanUrl.take(80)} elapsed_ms=5")
        parsed
      }.onFailure {
        runCatching { diskFile.delete() }
      }.getOrNull()
    }
    return null
  }

  /**
   * Initializes ONLY yt-dlp so URL inspection never blocks waiting for FFmpeg/aria2c extraction.
   */
  suspend fun ensureYtDlpInitialized(): Boolean =
    ytDlpInitMutex.withLock {
      if (ytDlpInitialized) return true
      return withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        try {
          YoutubeDL.getInstance().init(context.applicationContext)
          ytDlpInitialized = true
          lastWarmStartMs = (System.currentTimeMillis() - start).coerceAtLeast(1L)
          true
        } catch (_: Exception) {
          false
        }
      }
    }

  /**
   * Initializes FFmpeg and aria2c in parallel off the main thread for downloading/merging/trimming.
   */
  suspend fun ensureMediaToolsInitialized(): Boolean =
    mediaToolsInitMutex.withLock {
      if (mediaToolsInitialized) return true
      return withContext(Dispatchers.IO) {
        coroutineScope {
          val ffmpegJob =
            async {
              try {
                FFmpeg.getInstance().init(context.applicationContext)
                true
              } catch (_: Exception) {
                false
              }
            }
          val ariaJob =
            async {
              try {
                Aria2c.getInstance().init(context.applicationContext)
                true
              } catch (_: Exception) {
                false
              }
            }
          val ffmpegOk = ffmpegJob.await()
          aria2Available = ariaJob.await()
          mediaToolsInitialized = ffmpegOk
          ffmpegOk
        }
      }
    }

  suspend fun ensureInitialized(): Boolean {
    if (!ensureYtDlpInitialized()) return false
    return ensureMediaToolsInitialized()
  }

  suspend fun updateEngine(): Pair<EngineUpdateResult, String?> =
    withContext(Dispatchers.IO) {
      if (!ensureInitialized()) {
        return@withContext EngineUpdateResult.FAILED to "Engine init failed"
      }
      try {
        val status =
          YoutubeDL.getInstance().updateYoutubeDL(
            context.applicationContext,
            YoutubeDL.UpdateChannel.STABLE,
          )
        when (status) {
          YoutubeDL.UpdateStatus.DONE -> EngineUpdateResult.UPDATED to null
          YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> EngineUpdateResult.ALREADY_UP_TO_DATE to null
          else -> EngineUpdateResult.ALREADY_UP_TO_DATE to null
        }
      } catch (e: Exception) {
        EngineUpdateResult.FAILED to (e.message ?: "Update error")
      }
    }

  /**
   * Ultra-fast progressive URL inspection:
   * 1. Returns immediately (<30ms) from memory or persisted disk info_cache when fresh.
   * 2. Deduplicates concurrent requests for the same URL (e.g. typing prewarm + Paste/Fetch tap)
   *    so yt-dlp is never killed and restarted from zero.
   * 3. Only waits for YoutubeDL init (never blocks on FFmpeg/aria2c).
   * 4. Uses fast no-JS YouTube `android_vr` client first (when no cookies are attached), with
   *    automatic fallback to standard client if formats are missing or restricted.
   */
  suspend fun inspectUrlProgressive(
    rawInput: String,
    onPreview: (MediaPreview) -> Unit,
  ): EngineResult<MediaInfo> =
    withContext(Dispatchers.IO) {
      val overallStart = System.currentTimeMillis()
      val cleanUrl = PlatformRegistry.extractFirstUrl(rawInput)
        ?: return@withContext EngineResult.Failure(DownloadError.NoUrl())

      getCachedInfo(cleanUrl)?.let { cached ->
        val elapsed = (System.currentTimeMillis() - overallStart).coerceAtLeast(1L)
        return@withContext EngineResult.Success(cached.copy(inspectElapsedMs = elapsed))
      }

      val listeners = previewListeners.computeIfAbsent(cleanUrl) { CopyOnWriteArrayList() }
      listeners.add(onPreview)

      val deferred =
        inFlightInspections.computeIfAbsent(cleanUrl) {
          inspectScope.async {
            try {
              performFreshInspection(cleanUrl, overallStart)
            } finally {
              inFlightInspections.remove(cleanUrl)
              previewListeners.remove(cleanUrl)
            }
          }
        }

      try {
        deferred.await()
      } finally {
        listeners.remove(onPreview)
      }
    }

  private suspend fun performFreshInspection(
    cleanUrl: String,
    overallStart: Long,
  ): EngineResult<MediaInfo> {
    if (!ensureYtDlpInitialized()) {
      return EngineResult.Failure(
        DownloadError.Generic("yt-dlp failed to initialize", "yt-dlp init failed")
      )
    }

    val platform = PlatformRegistry.detect(cleanUrl)
    val tempCookie = cookieStore.createTempCookieFile(platform.key)

    return try {
      coroutineScope {
        val previewMs = AtomicLong(0L)
        val previewJob =
          launch {
            FastMetadataPeek.fetchPreview(cleanUrl, platform)?.let { preview ->
              previewMs.set(preview.previewElapsedMs)
              previewListeners[cleanUrl]?.forEach { listener ->
                runCatching { listener(preview) }
              }
            }
          }

        val rawJsonDeferred =
          async {
            fun runInspect(
              youtubeExtractorArgs: String?,
              socketTimeoutSec: String,
            ): String {
              val request = YoutubeDLRequest(cleanUrl).apply {
                addOption("--ignore-config")
                addOption("--dump-single-json")
                addOption("--skip-download")
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("--quiet")
                addOption("--no-progress")
                addOption("--no-write-subs")
                addOption("--no-write-auto-subs")
                addOption("--no-write-comments")
                addOption("--no-write-thumbnail")
                addOption("--no-write-description")
                addOption("--no-write-info-json")
                addOption("--no-check-formats")
                addOption("--socket-timeout", socketTimeoutSec)
                addOption("--retries", "0")
                addOption("--extractor-retries", "0")
                addOption("--cache-dir", ytDlpCacheDir.absolutePath)
                if (platform.key == "youtube" && youtubeExtractorArgs != null) {
                  addOption("--extractor-args", youtubeExtractorArgs)
                }
                applyPlatformHeaders(this, platform)
                if (tempCookie != null) {
                  addOption("--cookies", tempCookie.absolutePath)
                }
              }
              val response = YoutubeDL.getInstance().execute(request, null, null)
              return extractJsonPayload(response.out)
            }

            if (platform.key == "youtube" && tempCookie == null) {
              // Fast path: skip webpage HTML & slow JS/nsig deciphering via android_vr client
              val fastStart = System.currentTimeMillis()
              val fastJson =
                runCatching {
                  runInspect(
                    youtubeExtractorArgs =
                      "youtube:player_client=android_vr;skip=hls,dash,translated_subs;player_skip=webpage,js,initial_data",
                    socketTimeoutSec = "4",
                  )
                }.getOrNull()
              val fastMs = (System.currentTimeMillis() - fastStart).coerceAtLeast(1L)

              if (fastJson != null && isRichYouTubeFormatsPayload(fastJson)) {
                Log.d("CosmicInspect", "ytdlp_fast_ok ms=$fastMs url=${cleanUrl.take(80)}")
                fastJson
              } else {
                Log.d("CosmicInspect", "ytdlp_fast_fallback ms=$fastMs url=${cleanUrl.take(80)}")
                val fbStart = System.currentTimeMillis()
                val fbJson =
                  runInspect(
                    youtubeExtractorArgs =
                      "youtube:skip=hls,dash,translated_subs;player_skip=initial_data;webpage_skip=initial_data",
                    socketTimeoutSec = "6",
                  )
                Log.d("CosmicInspect", "ytdlp_fallback_ok ms=${System.currentTimeMillis() - fbStart}")
                fbJson
              }
            } else {
              val defaultYtArgs =
                if (platform.key == "youtube") {
                  "youtube:skip=hls,dash,translated_subs;player_skip=initial_data;webpage_skip=initial_data"
                } else null
              val stdStart = System.currentTimeMillis()
              val stdJson =
                runInspect(
                  youtubeExtractorArgs = defaultYtArgs,
                  socketTimeoutSec = "5",
                )
              Log.d("CosmicInspect", "ytdlp_std_ok ms=${System.currentTimeMillis() - stdStart} platform=${platform.key}")
              stdJson
            }
          }

        val jsonText = rawJsonDeferred.await()
        previewJob.cancel()

        val infoFile = saveInfoJsonToCache(cleanUrl, jsonText)
        val totalElapsed = (System.currentTimeMillis() - overallStart).coerceAtLeast(1L)
        val mediaInfo =
          parseInfoJson(
            cleanUrl = cleanUrl,
            jsonText = jsonText,
            platform = platform,
            infoJsonPath = infoFile.absolutePath,
            inspectElapsedMs = totalElapsed,
            previewElapsedMs = previewMs.get(),
            fromCache = false,
          )
        Log.d(
          "CosmicInspect",
          "done total_ms=$totalElapsed preview_ms=${previewMs.get()} video_opts=${mediaInfo.videoOptions.size} audio_opts=${mediaInfo.audioOptions.size} url=${cleanUrl.take(80)}",
        )

        if (inspectionCache.size > 30) {
          inspectionCache.entries
            .sortedBy { it.value.cachedAtMillis }
            .take(10)
            .forEach { inspectionCache.remove(it.key) }
        }
        inspectionCache[cleanUrl] = CachedInspection(mediaInfo, System.currentTimeMillis())
        EngineResult.Success(mediaInfo)
      }
    } catch (e: Exception) {
      Log.w("CosmicInspect", "inspect_failed url=${cleanUrl.take(80)} err=${e.message}")
      EngineResult.Failure(classifyError(e, e.message ?: e.toString(), requestedQuality = null))
    } finally {
      tempCookie?.delete()
    }
  }

  private fun isRichYouTubeFormatsPayload(jsonText: String): Boolean {
    return runCatching {
      val arr = JSONObject(jsonText).optJSONArray("formats") ?: return false
      if (arr.length() == 0) return false
      var hasHdOrAudio = false
      var streamCount = 0
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        streamCount++
        val h = obj.optInt("height", 0)
        val vcodec = obj.optString("vcodec", "none")
        val acodec = obj.optString("acodec", "none")
        if (h >= 720 || (vcodec == "none" && acodec != "none")) {
          hasHdOrAudio = true
        }
      }
      hasHdOrAudio || streamCount >= 2
    }.getOrDefault(false)
  }

  suspend fun inspectUrl(rawInput: String): EngineResult<MediaInfo> =
    inspectUrlProgressive(rawInput) {}

  /**
   * Stage 1 fast flat playlist/channel/album extraction.
   * Returns cover thumbnails, titles, durations, and deleted/private markers quickly
   * without fetching per-video formats. Auto-generated mixes are capped safely.
   */
  suspend fun fetchPlaylistFlat(
    rawInput: String,
    maxItems: Int = 100,
  ): EngineResult<PlaylistInfo> =
    withContext(Dispatchers.IO) {
      val cleanUrl = PlatformRegistry.extractFirstUrl(rawInput)
        ?: return@withContext EngineResult.Failure(DownloadError.NoUrl())

      if (!ensureYtDlpInitialized()) {
        return@withContext EngineResult.Failure(
          DownloadError.Generic("yt-dlp failed to initialize", "yt-dlp init failed")
        )
      }

      val platform = PlatformRegistry.detect(cleanUrl)
      val isMix = PlatformRegistry.isAutoGeneratedMix(cleanUrl)
      val effectiveCap = if (isMix) minOf(maxItems, 50) else maxItems.coerceIn(1, 200)
      val tempCookie = cookieStore.createTempCookieFile(platform.key)

      try {
        val request = YoutubeDLRequest(cleanUrl).apply {
          addOption("--ignore-config")
          addOption("--flat-playlist")
          addOption("--dump-single-json")
          addOption("--skip-download")
          addOption("--no-warnings")
          addOption("--quiet")
          addOption("--no-progress")
          addOption("--playlist-end", effectiveCap.toString())
          addOption("--socket-timeout", "6")
          addOption("--retries", "1")
          addOption("--extractor-retries", "1")
          addOption("--cache-dir", ytDlpCacheDir.absolutePath)
          applyPlatformHeaders(this, platform)
          if (tempCookie != null) {
            addOption("--cookies", tempCookie.absolutePath)
          }
        }
        val response = YoutubeDL.getInstance().execute(request, null, null)
        val jsonText = extractJsonPayload(response.out)
        val parsed = parseFlatPlaylistJson(cleanUrl, jsonText, platform, effectiveCap, isMix)
        EngineResult.Success(parsed)
      } catch (e: Exception) {
        EngineResult.Failure(classifyError(e, e.message ?: e.toString(), requestedQuality = null))
      } finally {
        tempCookie?.delete()
      }
    }

  internal fun parseFlatPlaylistJson(
    cleanUrl: String,
    jsonText: String,
    platform: DetectedPlatform,
    maxItems: Int = 100,
    isAutoMix: Boolean = false,
  ): PlaylistInfo {
    val root = JSONObject(jsonText)
    val playlistId = root.optString("id").takeIf { it.isNotBlank() } ?: sha256Hex(cleanUrl).take(12)
    val playlistTitle =
      root.optString("title").takeIf { it.isNotBlank() }
        ?: root.optString("channel").takeIf { it.isNotBlank() }
        ?: platform.shortTag
    val uploader =
      root.optString("uploader").takeIf { it.isNotBlank() }
        ?: root.optString("channel").takeIf { it.isNotBlank() }

    val entriesArr = root.optJSONArray("entries")
    val entries = ArrayList<PlaylistEntryItem>(entriesArr?.length() ?: 1)

    if (entriesArr != null && entriesArr.length() > 0) {
      for (i in 0 until entriesArr.length()) {
        val obj = entriesArr.optJSONObject(i) ?: continue
        val rawId = obj.optString("id").ifBlank { "item_$i" }
        val rawTitle = obj.optString("title").ifBlank { rawId }
        val availStr = obj.optString("availability").takeIf { it.isNotBlank() }
        val ageLimit = obj.optInt("age_limit", 0)
        val availability =
          classifyPlaylistAvailability(
            title = rawTitle,
            availability = availStr,
            ageLimit = ageLimit,
          )
        val entryUrl = resolveEntryUrl(obj, rawId, platform)
        val thumbUrl = extractBestFlatThumbnail(obj, rawId, platform)
        val duration = obj.optDouble("duration", 0.0).let { if (it.isNaN()) 0.0 else it.coerceAtLeast(0.0) }
        entries.add(
          PlaylistEntryItem(
            index = i,
            id = rawId,
            url = entryUrl,
            title = rawTitle,
            thumbnailUrl = thumbUrl,
            durationSeconds = duration,
            availability = availability,
            selected = availability == PlaylistItemAvailability.AVAILABLE,
          )
        )
      }
    } else if (root.optString("_type") != "playlist") {
      // Single video fallback returned from a collection URL
      val rawId = root.optString("id").ifBlank { "item_0" }
      val rawTitle = root.optString("title").ifBlank { playlistTitle }
      val avail = classifyPlaylistAvailability(rawTitle, root.optString("availability").takeIf { it.isNotBlank() }, root.optInt("age_limit", 0))
      val thumbUrl = extractBestFlatThumbnail(root, rawId, platform)
      val duration = root.optDouble("duration", 0.0).let { if (it.isNaN()) 0.0 else it.coerceAtLeast(0.0) }
      entries.add(
        PlaylistEntryItem(
          index = 0,
          id = rawId,
          url = root.optString("webpage_url").ifBlank { cleanUrl },
          title = rawTitle,
          thumbnailUrl = thumbUrl,
          durationSeconds = duration,
          availability = avail,
          selected = avail == PlaylistItemAvailability.AVAILABLE,
        )
      )
    }

    val totalCount = root.optInt("playlist_count", entries.size)
    val capped = isAutoMix || totalCount > maxItems || entries.size >= maxItems

    return PlaylistInfo(
      url = cleanUrl,
      id = playlistId,
      title = playlistTitle,
      uploader = uploader,
      platform = platform,
      entries = entries,
      isCapped = capped,
      cappedLimit = maxItems,
      isFetchingDetails = false,
    )
  }

  private fun resolveEntryUrl(obj: JSONObject, rawId: String, platform: DetectedPlatform): String {
    val explicit =
      obj.optString("webpage_url").takeIf { it.startsWith("http") }
        ?: obj.optString("url").takeIf { it.startsWith("http") }
    if (explicit != null) return explicit
    return when (platform.key) {
      "youtube" -> "https://www.youtube.com/watch?v=$rawId"
      else -> obj.optString("url").ifBlank { rawId }
    }
  }

  private fun extractBestFlatThumbnail(obj: JSONObject, rawId: String, platform: DetectedPlatform): String? {
    obj.optString("thumbnail").takeIf { it.startsWith("http") }?.let { return it }
    val thumbs = obj.optJSONArray("thumbnails")
    if (thumbs != null && thumbs.length() > 0) {
      for (i in thumbs.length() - 1 downTo 0) {
        val u = thumbs.optJSONObject(i)?.optString("url")
        if (!u.isNullOrBlank() && u.startsWith("http")) return u
      }
    }
    return if (platform.key == "youtube" && rawId.isNotBlank() && !rawId.startsWith("item_")) {
      "https://i.ytimg.com/vi/$rawId/hqdefault.jpg"
    } else null
  }

  internal fun classifyPlaylistAvailability(
    title: String,
    availability: String?,
    ageLimit: Int = 0,
    errorText: String? = null,
  ): PlaylistItemAvailability {
    val t = title.lowercase(Locale.US)
    val a = availability.orEmpty().lowercase(Locale.US)
    val e = errorText.orEmpty().lowercase(Locale.US)
    return when {
      t.contains("[deleted video]") || t == "deleted video" || a.contains("deleted") || e.contains("deleted") || e.contains("has been removed") ->
        PlaylistItemAvailability.DELETED
      t.contains("[private video]") || t == "private video" || a == "private" || e.contains("private video") ->
        PlaylistItemAvailability.PRIVATE
      ageLimit >= 18 || a.contains("age") || e.contains("confirm your age") || e.contains("age-restricted") ->
        PlaylistItemAvailability.AGE_RESTRICTED
      a.contains("needs_auth") || a.contains("subscriber") || a.contains("premium") || a.contains("unavailable") ||
        e.contains("video unavailable") || e.contains("members-only") ->
        PlaylistItemAvailability.UNAVAILABLE
      else -> PlaylistItemAvailability.AVAILABLE
    }
  }

  internal fun parseInfoJson(
    cleanUrl: String,
    jsonText: String,
    platform: DetectedPlatform,
    infoJsonPath: String?,
    inspectElapsedMs: Long = 0L,
    previewElapsedMs: Long = 0L,
    fromCache: Boolean = false,
  ): MediaInfo {
    val root = JSONObject(jsonText)
    val targetObj =
      if (root.optString("_type") == "playlist") {
        root.optJSONArray("entries")?.optJSONObject(0) ?: root
      } else {
        root
      }

    val title = targetObj.optString("title").takeIf { it.isNotBlank() } ?: platform.shortTag
    val uploader = targetObj.optString("uploader").takeIf { it.isNotBlank() }
    val thumb = targetObj.optString("thumbnail").takeIf { it.isNotBlank() }
    val durationSec = targetObj.optDouble("duration", 0.0).let { if (it.isNaN()) 0.0 else it.coerceAtLeast(0.0) }
    val extractorKey = targetObj.optString("extractor_key").takeIf { it.isNotBlank() }
    val topFileSize = targetObj.optLong("filesize", 0L).coerceAtLeast(0L)
    val topFileSizeApprox = targetObj.optLong("filesize_approx", 0L).coerceAtLeast(0L)

    val parsedFormats = parseFormatsArray(targetObj.optJSONArray("formats"))
    val audioStreams = parsedFormats.filter { it.isAudioOnly }
    val bestAudio = selectBestAudio(audioStreams)
    val sourceBitrate =
      bestAudio?.let {
        when {
          it.abr > 0 -> it.abr.toInt()
          it.tbr > 0 -> it.tbr.toInt()
          else -> null
        }
      }
    val sourceCodecLabel = bestAudio?.acodec?.let(::friendlyCodecName)

    val videoOptions =
      buildVideoQualityOptions(
        formats = parsedFormats,
        topFileSize = topFileSize,
        topFileSizeApprox = topFileSizeApprox,
        durationSec = durationSec,
      )
    val audioOptions = buildAudioFormatOptions(parsedFormats, durationSec)
    val previews = extractPreviewThumbnails(targetObj.optJSONArray("thumbnails"), thumb)

    return MediaInfo(
      url = cleanUrl,
      title = title,
      uploader = uploader,
      thumbnailUrl = thumb,
      previewThumbnails = previews,
      durationSeconds = durationSec,
      platform = platform,
      videoOptions = videoOptions,
      audioOptions = audioOptions,
      extractorKey = extractorKey,
      infoJsonPath = infoJsonPath,
      sourceAudioBitrateKbps = sourceBitrate,
      sourceAudioCodec = sourceCodecLabel,
      inspectElapsedMs = inspectElapsedMs,
      previewElapsedMs = previewElapsedMs,
      fromCache = fromCache,
    )
  }

  private fun parseFormatsArray(array: JSONArray?): List<ParsedFormat> {
    if (array == null) return emptyList()
    val result = ArrayList<ParsedFormat>(array.length())
    for (i in 0 until array.length()) {
      val obj = array.optJSONObject(i) ?: continue
      val id = obj.optString("format_id")
      if (id.isBlank()) continue
      result.add(
        ParsedFormat(
          formatId = id,
          ext = obj.optString("ext", ""),
          vcodec = obj.optString("vcodec", "none"),
          acodec = obj.optString("acodec", "none"),
          width = obj.optInt("width", 0),
          height = obj.optInt("height", 0),
          tbr = obj.optDouble("tbr", 0.0).let { if (it.isNaN()) 0.0 else it },
          abr = obj.optDouble("abr", 0.0).let { if (it.isNaN()) 0.0 else it },
          fps = obj.optDouble("fps", 0.0).let { if (it.isNaN()) 0 else it.toInt() },
          protocol = obj.optString("protocol", ""),
          fileSize = obj.optLong("filesize", 0L).coerceAtLeast(0L),
          fileSizeApproximate = obj.optLong("filesize_approx", 0L).coerceAtLeast(0L),
          formatNote = obj.optString("format_note", ""),
        )
      )
    }
    return result
  }

  private fun extractJsonPayload(rawOut: String): String {
    val trimmed = rawOut.trim()
    if (trimmed.startsWith("{") && trimmed.endsWith("}")) return trimmed
    return trimmed
      .lineSequence()
      .map { it.trim() }
      .lastOrNull { it.startsWith("{") && it.endsWith("}") }
      ?: throw IllegalStateException("Empty yt-dlp info JSON output")
  }

  private fun saveInfoJsonToCache(url: String, jsonText: String): File {
    val files = infoCacheDir.listFiles()
    if (files != null && files.size > 30) {
      files.sortedBy { it.lastModified() }.take(files.size - 25).forEach { it.delete() }
    }
    val hash = sha256Hex(url)
    val file = File(infoCacheDir, "$hash.json")
    file.writeText(jsonText, Charsets.UTF_8)
    return file
  }

  private fun sha256Hex(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }.take(32)
  }

  fun getPersistentWorkDir(taskId: String): File =
    File(context.filesDir, "active_downloads/$taskId").apply { mkdirs() }

  fun deletePersistentWorkDir(taskId: String) {
    File(context.filesDir, "active_downloads/$taskId").deleteRecursively()
  }

  /**
   * Reliable, fast, resumable download execution:
   * - ALWAYS invokes yt-dlp with the live URL (proven reliable path; avoids stale --load-info-json
   *   failures from fast inspection caches).
   * - Passes exact format selector when known (or resilient exact-then-closest-lower selector).
   * - Selects aria2c only for direct HTTP progressive streams; uses native concurrent fragments
   *   for HLS/DASH.
   * - Safety net: if attempt 1 fails with ANY recoverable error, clears stale cache and retries
   *   ONCE automatically using the proven full-URL native downloader + fresh standard selector.
   * - Verifies actual produced resolution/bitrate with ffprobe before saving.
   */
  suspend fun downloadMedia(
    processId: String,
    url: String,
    title: String,
    platform: DetectedPlatform,
    isAudio: Boolean,
    formatLabel: String,
    videoHeight: Int,
    formatSelector: String?,
    audioFormat: AudioFormatType?,
    preferredContainer: String = "mp4",
    isDirectHttp: Boolean = false,
    infoJsonPath: String? = null,
    segment: TimeSegment,
    maxConcurrentDownloads: Int = 2,
    allowInternalRetry: Boolean = true,
    onProgress: (percent: Float, etaSeconds: Long, speedText: String, stage: ProcessingStage) -> Unit,
  ): EngineResult<SavedMediaResult> =
    withContext(Dispatchers.IO) {
      if (!ensureInitialized()) {
        return@withContext EngineResult.Failure(
          DownloadError.Generic("yt-dlp failed to initialize", "yt-dlp / FFmpeg init failed")
        )
      }

      val workDir = getPersistentWorkDir(processId)
      val tempCookie = cookieStore.createTempCookieFile(platform.key)

      // NEVER pass stale --load-info-json on primary download path (root cause of regression where
      // normal/share/playlist failed with fast android_vr info JSON while Trash re-download succeeded).
      val canUseAria2 = aria2Available && !segment.enabled && isDirectHttp
      val tuning = computeConcurrencyTuning(maxConcurrentDownloads)
      val primarySelector =
        formatSelector?.takeIf { it.isNotBlank() }
          ?: if (isAudio) com.example.service.DownloadRequestBuilder.buildSafeAudioSelector()
          else com.example.service.DownloadRequestBuilder.buildSafeVideoSelector(videoHeight)

      Log.d(
        "CosmicDownload",
        "start id=$processId mode=full_url audio=$isAudio h=$videoHeight sel='$primarySelector' container=$preferredContainer aria2=$canUseAria2 seg=${segment.enabled} ignoredInfoJson=${infoJsonPath != null} cookie=${tempCookie != null}",
      )

      try {
        var attemptResult =
          executeDownloadAttempt(
            processId = processId,
            workDir = workDir,
            url = url,
            title = title,
            platform = platform,
            isAudio = isAudio,
            formatLabel = formatLabel,
            formatSelector = primarySelector,
            audioFormat = audioFormat,
            preferredContainer = preferredContainer,
            segment = segment,
            tempCookie = tempCookie,
            useAria2 = canUseAria2,
            tuning = tuning,
            attemptLabel = "attempt=1",
            onProgress = onProgress,
          )

        // Automatic safety net: on ANY recoverable failure (never cancelled/offline/DRM/private/login),
        // clear stale cache and retry ONCE with the proven native full-URL method and safe selector.
        if (allowInternalRetry &&
          attemptResult is EngineResult.Failure &&
          isRetryableDownloaderFailure(attemptResult.error)
        ) {
          val firstError = attemptResult.error
          Log.w(
            "CosmicDownload",
            "attempt1_failed id=$processId err=${firstError::class.simpleName} raw=${firstError.rawDetails.take(240)} -> retrying once with proven full-URL native path",
          )
          inspectionCache.remove(url)
          File(infoCacheDir, "${sha256Hex(url)}.json").delete()

          val fallbackSelector =
            if (isAudio) {
              com.example.service.DownloadRequestBuilder.buildSafeAudioSelector()
            } else {
              // Refresh once via standard YouTube client (no android_vr shortcut) to resolve exact height
              val refreshed =
                resolveFreshSelectorForExactQuality(
                  url = url,
                  platform = platform,
                  isAudio = false,
                  requestedHeight = videoHeight,
                  audioFormat = audioFormat,
                  tempCookie = tempCookie,
                )
              when (refreshed) {
                is EngineResult.Success ->
                  refreshed.data.selector?.takeIf { it.isNotBlank() }
                    ?: com.example.service.DownloadRequestBuilder.buildSafeVideoSelector(videoHeight)
                is EngineResult.Failure ->
                  com.example.service.DownloadRequestBuilder.buildSafeVideoSelector(videoHeight)
              }
            }

          val retryContainer =
            if (isAudio) (audioFormat ?: AudioFormatType.MP3_192).extension
            else "mp4"

          Log.d(
            "CosmicDownload",
            "retry id=$processId attempt=2 mode=full_url_native sel='$fallbackSelector' container=$retryContainer",
          )

          val retryResult =
            executeDownloadAttempt(
              processId = processId,
              workDir = workDir,
              url = url,
              title = title,
              platform = platform,
              isAudio = isAudio,
              formatLabel = formatLabel,
              formatSelector = fallbackSelector,
              audioFormat = audioFormat,
              preferredContainer = retryContainer,
              segment = segment,
              tempCookie = tempCookie,
              useAria2 = false,
              tuning = tuning,
              attemptLabel = "attempt=2",
              onProgress = onProgress,
            )

          attemptResult =
            if (retryResult is EngineResult.Failure) {
              val combinedRaw =
                buildString {
                  appendLine("=== Attempt 1 (sel=$primarySelector, aria2=$canUseAria2) ===")
                  appendLine(firstError.rawDetails.ifBlank { firstError::class.simpleName.orEmpty() })
                  appendLine("=== Attempt 2 Auto-Retry (sel=$fallbackSelector, aria2=false) ===")
                  append(retryResult.error.rawDetails.ifBlank { retryResult.error::class.simpleName.orEmpty() })
                }.trim()
              Log.e("CosmicDownload", "attempt2_failed id=$processId err=${retryResult.error::class.simpleName}")
              EngineResult.Failure(withRawDetails(retryResult.error, combinedRaw))
            } else {
              Log.i("CosmicDownload", "attempt2_succeeded id=$processId")
              retryResult
            }
        }

        if (attemptResult is EngineResult.Success) {
          workDir.deleteRecursively()
        }
        attemptResult
      } finally {
        tempCookie?.delete()
      }
    }

  private fun withRawDetails(error: DownloadError, combinedRaw: String): DownloadError =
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

  private data class RefreshedTarget(
    val infoJsonFile: File?,
    val selector: String?,
    val container: String,
    val directHttp: Boolean,
  )

  private fun resolveFreshSelectorForExactQuality(
    url: String,
    platform: DetectedPlatform,
    isAudio: Boolean,
    requestedHeight: Int,
    audioFormat: AudioFormatType?,
    tempCookie: File?,
  ): EngineResult<RefreshedTarget> {
    return try {
      val req = YoutubeDLRequest(url).apply {
        addOption("--ignore-config")
        addOption("--dump-single-json")
        addOption("--skip-download")
        addOption("--no-playlist")
        addOption("--no-warnings")
        addOption("--quiet")
        addOption("--no-progress")
        addOption("--no-write-subs")
        addOption("--no-write-auto-subs")
        addOption("--no-write-comments")
        addOption("--no-write-thumbnail")
        addOption("--no-write-description")
        addOption("--no-check-formats")
        addOption("--socket-timeout", "8")
        addOption("--retries", "1")
        addOption("--extractor-retries", "1")
        addOption("--cache-dir", ytDlpCacheDir.absolutePath)
        // Standard client (no android_vr shortcut) for maximum download reliability
        applyPlatformHeaders(this, platform)
        if (tempCookie != null) addOption("--cookies", tempCookie.absolutePath)
      }
      val resp = YoutubeDL.getInstance().execute(req, null, null)
      val jsonText = extractJsonPayload(resp.out)
      val file = saveInfoJsonToCache(url, jsonText)
      val info = parseInfoJson(url, jsonText, platform, file.absolutePath)

      if (isAudio) {
        val targetFmt = audioFormat ?: AudioFormatType.MP3_192
        val matchingAudioOpt =
          QualityFallbackResolver.resolveAudioOption(targetFmt, info.audioOptions)
        val actualFmt = matchingAudioOpt?.format ?: targetFmt
        EngineResult.Success(
          RefreshedTarget(
            infoJsonFile = null,
            selector = matchingAudioOpt?.sourceFormatId ?: "bestaudio/best",
            container = actualFmt.extension,
            directHttp = false,
          )
        )
      } else {
        // Silent fallback: exact height if available, else closest lower, else closest higher
        val resolvedOpt =
          QualityFallbackResolver.resolveVideoOption(requestedHeight, info.videoOptions)
            ?: return EngineResult.Failure(
              DownloadError.QualityUnavailable(
                requestedQuality = if (requestedHeight > 0) "${requestedHeight}p" else "Best",
                rawDetails = "No downloadable video streams were returned after refreshing metadata.",
              )
            )
        EngineResult.Success(
          RefreshedTarget(
            infoJsonFile = null,
            selector = resolvedOpt.formatSelector,
            container = resolvedOpt.preferredContainer,
            directHttp = false,
          )
        )
      }
    } catch (e: Exception) {
      EngineResult.Failure(classifyError(e, e.message ?: e.toString(), if (isAudio) audioFormat?.label else "${requestedHeight}p"))
    }
  }

  private fun isRetryableDownloaderFailure(error: DownloadError): Boolean {
    return error !is DownloadError.DrmProtected &&
      error !is DownloadError.LoginRequired &&
      error !is DownloadError.PrivateOrDeleted &&
      error !is DownloadError.GeoBlocked &&
      error !is DownloadError.UnsupportedSite &&
      error !is DownloadError.NoInternet &&
      !error.rawDetails.contains("Cancelled", ignoreCase = true)
  }

  private fun executeDownloadAttempt(
    processId: String,
    workDir: File,
    url: String,
    title: String,
    platform: DetectedPlatform,
    isAudio: Boolean,
    formatLabel: String,
    formatSelector: String?,
    audioFormat: AudioFormatType?,
    preferredContainer: String,
    segment: TimeSegment,
    tempCookie: File?,
    useAria2: Boolean,
    tuning: ConcurrencyTuning,
    attemptLabel: String,
    onProgress: (percent: Float, etaSeconds: Long, speedText: String, stage: ProcessingStage) -> Unit,
  ): EngineResult<SavedMediaResult> {
    val logBuffer = ArrayDeque<String>(60)
    fun recordLog(line: String) {
      if (line.isBlank()) return
      if (logBuffer.size >= 60) logBuffer.removeFirst()
      logBuffer.addLast(line)
    }

    return try {
      val safeTitle = sanitizeFileName(title).take(60).ifBlank { "cosmic_media" }
      val outputTemplate = File(workDir, "$safeTitle.%(ext)s").absolutePath
      val hasDualStreams = !isAudio && (formatSelector?.contains("+") == true || formatSelector.isNullOrBlank())
      val progressTracker =
        DownloadProgressTracker(
          hasDualStreams = hasDualStreams,
          isAudio = isAudio,
          isSegment = segment.enabled && segment.endSeconds > segment.startSeconds,
        )

      val request = YoutubeDLRequest(url)

      request.apply {
        addOption("--no-playlist")
        addOption("--newline")
        addOption("--no-mtime")
        addOption("--continue")
        addOption("--retries", "infinite")
        addOption("--fragment-retries", "infinite")
        addOption("--retry-sleep", "2")
        addOption("--socket-timeout", "20")
        addOption("--concurrent-fragments", tuning.fragmentConcurrency.toString())
        addOption("--cache-dir", ytDlpCacheDir.absolutePath)
        addOption("-o", outputTemplate)
        applyPlatformHeaders(this, platform)
        if (tempCookie != null) {
          addOption("--cookies", tempCookie.absolutePath)
        }

        if (useAria2) {
          addOption("--downloader", "libaria2c.so")
          val conn = tuning.aria2Connections
          addOption(
            "--external-downloader-args",
            "aria2c:-x $conn -s $conn -k 1M --continue=true --max-tries=0 --retry-wait=2 --summary-interval=1 --console-log-level=notice",
          )
        }

        if (segment.enabled && segment.endSeconds > segment.startSeconds) {
          val startStr = MediaFormatUtils.formatYtDlpTimestamp(segment.startSeconds)
          val endStr = MediaFormatUtils.formatYtDlpTimestamp(segment.endSeconds)
          addOption("--download-sections", "*$startStr-$endStr")
          if (segment.accurateCuts) {
            addOption("--force-keyframes-at-cuts")
          }
        }

        if (isAudio) {
          val fmt = audioFormat ?: AudioFormatType.MP3_192
          val selector = formatSelector?.takeIf { it.isNotBlank() } ?: "bestaudio/best"
          addOption("-f", selector)
          addOption("-x")
          addOption("--audio-format", fmt.ytDlpAudioFormat)
          fmt.ytDlpQualityArg?.let { addOption("--audio-quality", it) }
        } else {
          // Use EXACT format selector (never a loose height<= fallback unless caller didn't provide one)
          val selector = formatSelector?.takeIf { it.isNotBlank() } ?: "bestvideo+bestaudio/best"
          addOption("-f", selector)
          addOption("--merge-output-format", preferredContainer.ifBlank { "mp4" })
        }
      }

      YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
        recordLog(line)
        val parsed = parseProgressLine(line, progress, etaInSeconds)
        val unified = progressTracker.update(line, parsed)
        onProgress(unified.percent, unified.etaSeconds, unified.speedText, unified.stage)
      }

      val producedFile =
        workDir
          .listFiles()
          ?.filter {
            it.isFile &&
              it.length() > 0L &&
              !it.name.endsWith(".part") &&
              !it.name.endsWith(".ytdl") &&
              !it.name.endsWith(".aria2") &&
              !it.name.endsWith(".temp")
          }
          ?.maxByOrNull { it.lastModified() }
          ?: return EngineResult.Failure(
            DownloadError.Generic(
              "Output file not found after download",
              buildFullLog(logBuffer, "No final output file found in ${workDir.name}"),
            )
          )

      onProgress(99.2f, 0L, "", ProcessingStage.SAVING)
      val verification = MediaProbeVerifier.verify(context, producedFile, isAudio, audioFormat)

      val mimeType =
        if (isAudio) {
          audioFormat?.mimeType ?: "audio/mpeg"
        } else {
          when (producedFile.extension.lowercase(Locale.US)) {
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            else -> "video/mp4"
          }
        }

      val saved =
        saveToMediaStore(producedFile, isAudio, mimeType, verification.summaryBadge)
          ?: return EngineResult.Failure(
            DownloadError.Generic(
              "Failed to save file to MediaStore",
              buildFullLog(logBuffer, "MediaStore insert failed for ${producedFile.name}"),
            )
          )

      EngineResult.Success(saved)
    } catch (e: InterruptedException) {
      EngineResult.Failure(DownloadError.Generic("Cancelled", "Cancelled"))
    } catch (e: Exception) {
      val fullLog = buildFullLog(logBuffer, "[$attemptLabel] ${e.message ?: e.toString()}")
      Log.w("CosmicDownload", "exec_error id=$processId $attemptLabel err=${e.message}")
      EngineResult.Failure(classifyError(e, fullLog, formatLabel))
    }
  }

  private fun buildFullLog(logBuffer: ArrayDeque<String>, exceptionMsg: String): String {
    val lines = logBuffer.toList().takeLast(30).joinToString("\n")
    return buildString {
      if (exceptionMsg.isNotBlank()) {
        appendLine("Error: $exceptionMsg")
      }
      if (lines.isNotBlank()) {
        appendLine("--- yt-dlp output ---")
        append(lines)
      }
    }.trim()
  }

  fun cancelProcess(processId: String) {
    try {
      YoutubeDL.getInstance().destroyProcessById(processId)
    } catch (_: Exception) {}
  }

  private fun applyPlatformHeaders(request: YoutubeDLRequest, platform: DetectedPlatform) {
    platform.customUserAgent?.let { request.addOption("--user-agent", it) }
    platform.customReferer?.let { request.addOption("--referer", it) }
  }

  internal fun buildVideoQualityOptions(
    formats: List<ParsedFormat>,
    topFileSize: Long = 0L,
    topFileSizeApprox: Long = 0L,
    durationSec: Double = 0.0,
  ): List<VideoQualityOption> {
    val audioStreams = formats.filter { it.isAudioOnly }
    val bestM4aAudio =
      audioStreams
        .filter { it.ext.equals("m4a", ignoreCase = true) || it.acodec.startsWith("mp4a", ignoreCase = true) }
        .maxWithOrNull(compareBy<ParsedFormat> { it.abr }.thenBy { it.tbr }.thenBy { it.fileSize })
    val bestOpusAudio =
      audioStreams
        .filter { it.ext.equals("webm", ignoreCase = true) || it.acodec.contains("opus", ignoreCase = true) }
        .maxWithOrNull(compareBy<ParsedFormat> { it.abr }.thenBy { it.tbr }.thenBy { it.fileSize })
    val bestAnyAudio = selectBestAudio(audioStreams)

    val videoHeights =
      formats
        .filter { it.hasVideo && it.height > 0 }
        .groupBy { fmt ->
          // Use short dimension so portrait 1080x1920 shorts/reels are 1080p, and 1920x1080 is 1080p
          val effective = if (fmt.width > 0) minOf(fmt.width, fmt.height) else fmt.height
          normalizeHeightBucket(effective)
        }
        .toSortedMap(compareByDescending { it })

    if (videoHeights.isEmpty()) {
      val fallbackBytes =
        when {
          topFileSize > 0 -> topFileSize
          topFileSizeApprox > 0 -> topFileSizeApprox
          else -> null
        }
      return listOf(
        VideoQualityOption(
          id = "best",
          label = "Best",
          height = 0,
          exactWidth = 0,
          exactHeight = 0,
          formatSelector = "bestvideo+bestaudio/best",
          preferredContainer = "mp4",
          isDirectHttp = false,
          estimatedTotalBytes = fallbackBytes,
          isExactSize = topFileSize > 0,
        )
      )
    }

    return videoHeights.map { (bucketHeight, candidates) ->
      // Pick the highest quality stream strictly WITHIN this exact bucket resolution.
      // Never compare or substitute across different resolutions!
      val bestVideo =
        candidates
          .sortedWith(
            compareByDescending<ParsedFormat> { it.width * it.height }
              .thenByDescending { it.isMp4OrAvc }
              .thenByDescending { it.isDirectHttp }
              .thenByDescending { it.fps }
              .thenByDescending { it.tbr }
          )
          .first()

      val chosenAudio: ParsedFormat?
      val container: String
      if (bestVideo.isVideoOnly) {
        when {
          bestVideo.isMp4OrAvc && bestM4aAudio != null -> {
            chosenAudio = bestM4aAudio
            container = "mp4"
          }
          bestVideo.ext.equals("webm", ignoreCase = true) && bestOpusAudio != null -> {
            chosenAudio = bestOpusAudio
            container = "webm"
          }
          bestM4aAudio != null -> {
            chosenAudio = bestM4aAudio
            container = "mp4"
          }
          bestAnyAudio != null -> {
            chosenAudio = bestAnyAudio
            container = "mkv"
          }
          else -> {
            chosenAudio = null
            container = bestVideo.ext.ifBlank { "mp4" }
          }
        }
      } else {
        chosenAudio = null
        container = bestVideo.ext.ifBlank { "mp4" }
      }

      // EXACT format IDs — zero loose [height<=...] downgrade rules!
      val exactSelector =
        if (chosenAudio != null) "${bestVideo.formatId}+${chosenAudio.formatId}"
        else bestVideo.formatId

      val videoBytes = estimateFormatBytes(bestVideo, durationSec)
      val audioBytes =
        chosenAudio?.let { estimateFormatBytes(it, durationSec) }
          ?: if (bestVideo.isVideoOnly && durationSec > 0) ((128_000.0 / 8.0) * durationSec).toLong() else 0L

      val combinedBytes =
        when {
          videoBytes != null && !bestVideo.isVideoOnly -> videoBytes
          videoBytes != null && bestVideo.isVideoOnly -> videoBytes + audioBytes
          else -> null
        }

      val isExact =
        bestVideo.fileSize > 0 &&
          (!bestVideo.isVideoOnly || (chosenAudio?.fileSize ?: 0L) > 0L)

      val directHttp = bestVideo.isDirectHttp && (chosenAudio?.isDirectHttp ?: true)

      VideoQualityOption(
        id = "f_${bestVideo.formatId}",
        label = "${bucketHeight}p",
        height = bucketHeight,
        exactWidth = bestVideo.width,
        exactHeight = bestVideo.height,
        formatSelector = exactSelector,
        preferredContainer = container,
        isDirectHttp = directHttp,
        estimatedTotalBytes = combinedBytes,
        isExactSize = isExact,
      )
    }
  }

  private fun buildAudioFormatOptions(
    formats: List<ParsedFormat>,
    durationSec: Double,
  ): List<AudioFormatOption> {
    val audioStreams = formats.filter { it.isAudioOnly }
    val bestAnyAudio = selectBestAudio(audioStreams)
    val bestM4a =
      audioStreams
        .filter { it.ext.equals("m4a", ignoreCase = true) || it.acodec.startsWith("mp4a", ignoreCase = true) }
        .maxWithOrNull(compareBy<ParsedFormat> { it.abr }.thenBy { it.tbr })
    val bestOpus =
      audioStreams
        .filter { it.ext.equals("webm", ignoreCase = true) || it.acodec.contains("opus", ignoreCase = true) }
        .maxWithOrNull(compareBy<ParsedFormat> { it.abr }.thenBy { it.tbr })

    return AudioFormatType.entries.map { type ->
      val chosenSource =
        when (type) {
          AudioFormatType.M4A -> bestM4a ?: bestAnyAudio
          AudioFormatType.OPUS -> bestOpus ?: bestAnyAudio
          else -> bestAnyAudio
        }
      val exactBytes =
        when (type) {
          AudioFormatType.M4A -> bestM4a?.fileSize?.takeIf { it > 0L }
          AudioFormatType.OPUS -> bestOpus?.fileSize?.takeIf { it > 0L }
          else -> null
        }
      val sourceKbps =
        chosenSource?.let {
          when {
            it.abr > 0 -> it.abr.toInt()
            it.tbr > 0 -> it.tbr.toInt()
            else -> null
          }
        }
      val estimated =
        exactBytes
          ?: if (durationSec > 0.0) {
            val effectiveBitrate =
              if (type != AudioFormatType.WAV && type != AudioFormatType.FLAC && sourceKbps != null && sourceKbps > 0) {
                // Target conversion size matches requested bitrate, capped gently by source for direct streams
                type.bitrateKbps
              } else {
                type.bitrateKbps
              }
            ((effectiveBitrate * 1000.0 / 8.0) * durationSec).toLong()
          } else {
            null
          }
      AudioFormatOption(
        format = type,
        sourceFormatId = chosenSource?.formatId,
        sourceBitrateKbps = sourceKbps,
        sourceCodec = chosenSource?.acodec?.let(::friendlyCodecName),
        isDirectHttp = chosenSource?.isDirectHttp ?: false,
        estimatedTotalBytes = estimated,
        isExactSize = exactBytes != null,
      )
    }
  }

  private fun selectBestAudio(audioStreams: List<ParsedFormat>): ParsedFormat? =
    audioStreams.maxWithOrNull(compareBy<ParsedFormat> { it.abr }.thenBy { it.tbr }.thenBy { it.fileSize })

  private fun friendlyCodecName(acodec: String): String =
    when {
      acodec.contains("opus", ignoreCase = true) -> "Opus"
      acodec.contains("mp4a", ignoreCase = true) || acodec.contains("aac", ignoreCase = true) -> "AAC"
      acodec.contains("mp3", ignoreCase = true) -> "MP3"
      acodec.contains("vorbis", ignoreCase = true) -> "Vorbis"
      acodec.contains("flac", ignoreCase = true) -> "FLAC"
      else -> acodec.substringBefore(".").uppercase(Locale.US)
    }

  private fun estimateFormatBytes(format: ParsedFormat, durationSec: Double): Long? {
    if (format.fileSize > 0L) return format.fileSize
    if (format.fileSizeApproximate > 0L) return format.fileSizeApproximate
    val kbps =
      when {
        format.tbr > 0 -> format.tbr
        format.abr > 0 -> format.abr
        else -> 0.0
      }
    if (kbps > 0.0 && durationSec > 0.0) {
      return ((kbps * 1000.0 / 8.0) * durationSec).toLong()
    }
    return null
  }

  internal fun normalizeHeightBucket(height: Int): Int {
    return when {
      height >= 2000 -> 2160
      height >= 1350 -> 1440
      height >= 1000 -> 1080
      height >= 680 -> 720
      height >= 440 -> 480
      height >= 320 -> 360
      height >= 200 -> 240
      else -> 144
    }
  }

  private fun extractPreviewThumbnails(thumbnails: JSONArray?, primaryThumb: String?): List<StoryboardThumb> {
    val thumbs = mutableListOf<StoryboardThumb>()
    if (thumbnails != null) {
      for (i in 0 until thumbnails.length()) {
        val url = thumbnails.optJSONObject(i)?.optString("url") ?: continue
        if (url.startsWith("http") && thumbs.none { it.url == url }) {
          thumbs.add(StoryboardThumb(url = url))
          if (thumbs.size >= 6) break
        }
      }
    }
    return if (thumbs.isNotEmpty()) thumbs
    else listOfNotNull(primaryThumb?.takeIf { it.startsWith("http") }?.let { StoryboardThumb(it) })
  }

  internal data class ParsedProgress(
    val percent: Float,
    val etaSeconds: Long,
    val speedText: String,
    val stageHint: ProcessingStage,
  )

  internal data class UnifiedProgress(
    val percent: Float,
    val etaSeconds: Long,
    val speedText: String,
    val stage: ProcessingStage,
  )

  /**
   * Maps multi-stream yt-dlp callbacks into a single monotonic 0..100% timeline:
   * - Dual-stream (video + audio + merge): Video 0..82%, Audio 82..95%, Merging 95..99.2%
   * - Audio extract & convert: Download 0..88%, Converting 95..99.2%
   * - Segment trim / FFmpeg cut: Download 0..85%, Trimming 88..99.2%
   */
  internal class DownloadProgressTracker(
    private val hasDualStreams: Boolean,
    private val isAudio: Boolean,
    private val isSegment: Boolean,
  ) {
    private var streamIndex = 0
    private var destinationCount = 0
    private var maxOverall = 0f
    private var currentStage = ProcessingStage.NONE

    fun update(line: String, parsed: ParsedProgress): UnifiedProgress {
      if (line.contains("[download] Destination:", ignoreCase = true)) {
        destinationCount++
        if (hasDualStreams && destinationCount >= 2) {
          streamIndex = 1
        }
      } else if (hasDualStreams &&
        line.contains("has already been downloaded", ignoreCase = true) &&
        streamIndex == 0
      ) {
        streamIndex = 1
        maxOverall = maxOf(maxOverall, 82f)
      }

      if (parsed.stageHint != ProcessingStage.NONE) {
        currentStage =
          if (isSegment && parsed.stageHint == ProcessingStage.MERGING) ProcessingStage.TRIMMING
          else parsed.stageHint
      }

      val mapped =
        when {
          currentStage == ProcessingStage.MERGING ||
            currentStage == ProcessingStage.CONVERTING ||
            currentStage == ProcessingStage.TRIMMING -> {
            val base = if (isSegment && !hasDualStreams) 88f else 95f
            maxOf(maxOverall, base).coerceAtMost(99.2f)
          }
          currentStage == ProcessingStage.SAVING -> 99.5f
          hasDualStreams -> {
            if (streamIndex == 0) {
              (parsed.percent * 0.82f).coerceIn(0f, 82f)
            } else {
              (82f + parsed.percent * 0.13f).coerceIn(82f, 95f)
            }
          }
          isAudio -> (parsed.percent * 0.88f).coerceIn(0f, 88f)
          isSegment -> (parsed.percent * 0.85f).coerceIn(0f, 85f)
          else -> parsed.percent.coerceIn(0f, 99f)
        }

      if (mapped > maxOverall) {
        maxOverall = mapped
      }

      return UnifiedProgress(
        percent = maxOverall,
        etaSeconds = if (currentStage != ProcessingStage.NONE) 0L else parsed.etaSeconds,
        speedText = if (currentStage != ProcessingStage.NONE) "" else parsed.speedText,
        stage = currentStage,
      )
    }
  }

  internal fun parseProgressLine(line: String, callbackPct: Float, callbackEta: Long): ParsedProgress {
    val stageHint =
      when {
        line.contains("[ExtractAudio]", ignoreCase = true) -> ProcessingStage.CONVERTING
        line.contains("[Merger]", ignoreCase = true) -> ProcessingStage.MERGING
        line.contains("[ffmpeg]", ignoreCase = true) ->
          when {
            line.contains("ExtractAudio", ignoreCase = true) -> ProcessingStage.CONVERTING
            else -> ProcessingStage.MERGING
          }
        line.contains("Deleting original file", ignoreCase = true) -> ProcessingStage.SAVING
        else -> ProcessingStage.NONE
      }

    val ytdlpPct =
      Regex("""\[download]\s+([0-9]+(?:\.[0-9]+)?)%""", RegexOption.IGNORE_CASE)
        .find(line)?.groupValues?.getOrNull(1)?.toFloatOrNull()

    val ytdlpSpeed =
      Regex("""at\s+([0-9.]+\s*[KMG]?i?B/s)""", RegexOption.IGNORE_CASE)
        .find(line)?.groupValues?.getOrNull(1)?.trim()

    val ytdlpEtaSeconds =
      Regex("""ETA\s+(\d{1,2}):(\d{2})(?::(\d{2}))?""", RegexOption.IGNORE_CASE)
        .find(line)?.let { m ->
          val p1 = m.groupValues[1].toLongOrNull() ?: 0L
          val p2 = m.groupValues[2].toLongOrNull() ?: 0L
          val p3 = m.groupValues.getOrNull(3)?.toLongOrNull()
          if (p3 != null) p1 * 3600 + p2 * 60 + p3 else p1 * 60 + p2
        }

    val aria2Speed =
      Regex("""DL:([0-9.]+[KMG]?i?B)""", RegexOption.IGNORE_CASE)
        .find(line)?.groupValues?.getOrNull(1)?.let { "$it/s" }
    val aria2Pct =
      Regex("""\((\d{1,3}(?:\.\d+)?)%\)""")
        .find(line)?.groupValues?.getOrNull(1)?.toFloatOrNull()
    val aria2EtaSeconds =
      Regex("""ETA:(?:(\d+)h)?(?:(\d+)m)?(\d+)s""", RegexOption.IGNORE_CASE)
        .find(line)?.let { m ->
          val h = m.groupValues[1].toLongOrNull() ?: 0L
          val min = m.groupValues[2].toLongOrNull() ?: 0L
          val s = m.groupValues[3].toLongOrNull() ?: 0L
          h * 3600 + min * 60 + s
        }

    val pct =
      when {
        ytdlpPct != null -> ytdlpPct.coerceIn(0f, 100f)
        callbackPct >= 0f -> callbackPct.coerceIn(0f, 100f)
        aria2Pct != null -> aria2Pct.coerceIn(0f, 100f)
        else -> 0f
      }

    val eta =
      when {
        ytdlpEtaSeconds != null -> ytdlpEtaSeconds
        callbackEta > 0L -> callbackEta
        aria2EtaSeconds != null -> aria2EtaSeconds
        else -> 0L
      }

    return ParsedProgress(
      percent = pct,
      etaSeconds = eta.coerceAtLeast(0L),
      speedText = ytdlpSpeed ?: aria2Speed ?: "",
      stageHint = stageHint,
    )
  }

  internal fun classifyError(
    t: Throwable,
    fullLog: String,
    requestedQuality: String? = null,
  ): DownloadError {
    if (t is UnknownHostException) return DownloadError.NoInternet(fullLog)
    val msg = (fullLog + "\n" + (t.message ?: "")).lowercase(Locale.US)
    return when {
      msg.contains("requested format is not available") || msg.contains("no video formats found") ->
        DownloadError.QualityUnavailable(requestedQuality ?: "selected", fullLog)
      msg.contains("drm") || msg.contains("widevine") || msg.contains("fairplay") ->
        DownloadError.DrmProtected(fullLog)
      msg.contains("sign in") || msg.contains("login") || msg.contains("cookies") ||
        msg.contains("authentication") || msg.contains("logged in") ->
        DownloadError.LoginRequired(fullLog)
      msg.contains("private video") || msg.contains("video unavailable") ||
        msg.contains("has been removed") || msg.contains("deleted") ->
        DownloadError.PrivateOrDeleted(fullLog)
      msg.contains("429") || msg.contains("too many requests") || msg.contains("rate limit") ->
        DownloadError.RateLimited(fullLog)
      msg.contains("geo") || msg.contains("not available in your country") || msg.contains("blocked") ->
        DownloadError.GeoBlocked(fullLog)
      msg.contains("unsupported url") || msg.contains("no suitable extractor") ->
        DownloadError.UnsupportedSite(fullLog)
      msg.contains("network is unreachable") || msg.contains("failed to resolve") ||
        msg.contains("unable to resolve host") || msg.contains("connection refused") ||
        msg.contains("timed out") || msg.contains("connection reset") ->
        DownloadError.NoInternet(fullLog)
      else -> {
        val summary =
          fullLog
            .lineSequence()
            .firstOrNull { it.contains("ERROR:", ignoreCase = true) }
            ?.take(160)
            ?: t.message?.lineSequence()?.firstOrNull()?.take(160)
            ?: "Unknown error"
        DownloadError.Generic(summary, fullLog)
      }
    }
  }

  private fun saveToMediaStore(
    sourceFile: File,
    isAudio: Boolean,
    mimeType: String,
    verifiedMediaInfo: String,
  ): SavedMediaResult? {
    val resolver = context.contentResolver
    val sizeBytes = sourceFile.length()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val collection =
        if (isAudio) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

      val relativeFolder =
        if (isAudio) "${Environment.DIRECTORY_MUSIC}/Cosmic Downloader"
        else "${Environment.DIRECTORY_MOVIES}/Cosmic Downloader"

      val values =
        ContentValues().apply {
          put(MediaStore.MediaColumns.DISPLAY_NAME, sourceFile.name)
          put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
          put(MediaStore.MediaColumns.RELATIVE_PATH, relativeFolder)
          put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

      val itemUri = resolver.insert(collection, values) ?: return null
      resolver.openOutputStream(itemUri)?.use { out ->
        sourceFile.inputStream().use { input -> input.copyTo(out) }
      } ?: run {
        resolver.delete(itemUri, null, null)
        return null
      }

      values.clear()
      values.put(MediaStore.MediaColumns.IS_PENDING, 0)
      resolver.update(itemUri, values, null, null)

      return SavedMediaResult(
        uri = itemUri,
        displayPath = "$relativeFolder/${sourceFile.name}",
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        verifiedMediaInfo = verifiedMediaInfo,
      )
    } else {
      val baseDir =
        context.getExternalFilesDir(
          if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
        ) ?: context.filesDir
      val targetDir = File(baseDir, "Cosmic Downloader").apply { mkdirs() }
      val dest = File(targetDir, sourceFile.name)
      sourceFile.copyTo(dest, overwrite = true)
      MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mimeType), null)
      return SavedMediaResult(
        uri = Uri.fromFile(dest),
        displayPath = dest.absolutePath,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        verifiedMediaInfo = verifiedMediaInfo,
      )
    }
  }

  private fun sanitizeFileName(name: String): String =
    name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()

  data class ConcurrencyTuning(
    val fragmentConcurrency: Int,
    val aria2Connections: Int,
  )

  companion object {
    /**
     * Balances per-download fragment/connection concurrency against simultaneous active
     * downloads so total open HTTP sockets stay around 8–10, avoiding radio contention,
     * CPU/memory spikes, and CDN 429 rate limits on mobile devices.
     */
    fun computeConcurrencyTuning(maxConcurrentDownloads: Int): ConcurrencyTuning {
      return when (maxConcurrentDownloads.coerceIn(1, 5)) {
        1 -> ConcurrencyTuning(fragmentConcurrency = 4, aria2Connections = 8)
        2 -> ConcurrencyTuning(fragmentConcurrency = 3, aria2Connections = 4)
        3 -> ConcurrencyTuning(fragmentConcurrency = 2, aria2Connections = 3)
        else -> ConcurrencyTuning(fragmentConcurrency = 2, aria2Connections = 2)
      }
    }
  }
}
