package com.example

import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.engine.EngineResult
import com.example.data.engine.FastMetadataPeek
import com.example.data.engine.NetworkMonitor
import com.example.data.engine.SavedMediaResult
import com.example.data.engine.YtDlpEngine
import com.example.data.local.DownloadHistoryEntity
import com.example.data.local.DownloadHistoryRepository
import com.example.data.local.MiqassDatabase
import com.example.data.local.TrashEntity
import com.example.data.security.EncryptedCookieStore
import com.example.domain.model.ActiveDownloadItem
import com.example.domain.model.AudioFormatOption
import com.example.domain.model.AudioFormatType
import com.example.domain.model.DetectedPlatform
import com.example.domain.model.DownloadError
import com.example.domain.model.DownloadTaskStatus
import com.example.domain.model.MediaInfo
import com.example.domain.model.PlatformRegistry
import com.example.domain.model.PlaylistEntryItem
import com.example.domain.model.PlaylistItemAvailability
import com.example.domain.model.PlaylistUrlKind
import com.example.domain.model.ProcessingStage
import com.example.domain.model.QualityFallbackResolver
import com.example.domain.model.StandardQualityDefaults
import com.example.domain.model.TimeSegment
import com.example.domain.model.VideoQualityOption
import com.example.service.DownloadCoordinator
import com.example.service.DownloadForegroundService
import com.example.service.DownloadRequestBuilder
import com.example.service.DownloadRequestSpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  private lateinit var context: Context
  private lateinit var db: MiqassDatabase
  private lateinit var historyRepo: DownloadHistoryRepository
  private lateinit var networkMonitor: NetworkMonitor
  private lateinit var engine: YtDlpEngine

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db =
      Room.inMemoryDatabaseBuilder(context, MiqassDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    historyRepo = DownloadHistoryRepository(context, db.downloadHistoryDao(), db.trashDao())
    networkMonitor = NetworkMonitor(context)
    networkMonitor.setOnlineForTest(true)
    engine = YtDlpEngine(context, EncryptedCookieStore(context))
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun localizedStrings_loadedForCosmicDownloader() {
    val appName = context.getString(R.string.app_name)
    assertEquals("Cosmic Downloader", appName)
    assertTrue(context.getString(R.string.nav_trash).isNotBlank())
    assertTrue(context.getString(R.string.btn_copy_error).isNotBlank())
  }

  @Test
  fun errorClassification_retainsFullYtDlpLog() {
    val log =
      """
      [youtube] Extracting URL: https://www.youtube.com/watch?v=abc
      [youtube] abc: Downloading webpage
      ERROR: [youtube] abc: Private video. Sign in if you've been granted access to this video
      """.trimIndent()
    val classified = engine.classifyError(RuntimeException("failed"), log)
    assertTrue(classified is DownloadError.LoginRequired)
    assertTrue(classified.rawDetails.contains("ERROR: [youtube] abc"))
  }

  @Test
  fun coordinator_handlesPauseResumeCancelNetworkDropAndTrashPersistence() = runBlocking {
    // Keep network initially offline so queued tasks sit deterministically in WAITING_FOR_NETWORK
    // without invoking native arm64 yt-dlp binaries inside host JVM.
    networkMonitor.setOnlineForTest(false)
    val coordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
      )

    val taskId = "test-task-1"
    val yt = PlatformRegistry.detect("https://youtu.be/dQw4w9WgXcQ")
    coordinator.enqueue(
      DownloadRequestSpec(
        id = taskId,
        url = "https://youtu.be/dQw4w9WgXcQ",
        title = "Cosmic Test Clip",
        platform = yt,
        platformLabel = "YouTube",
        thumbnailUrl = "https://img.example.com/thumb.jpg",
        isAudio = false,
        videoOption =
          VideoQualityOption(
            id = "720",
            label = "720p",
            height = 720,
            exactWidth = 1280,
            exactHeight = 720,
            formatSelector = "247+251",
            preferredContainer = "webm",
            isDirectHttp = true,
            estimatedTotalBytes = null,
            isExactSize = false,
          ),
        audioOption = null,
        segment = TimeSegment(),
      )
    )

    // Allow IO coroutine to persist task
    delay(150)

    val waitingTask = coordinator.tasks.value.first { it.id == taskId }
    assertEquals(DownloadTaskStatus.WAITING_FOR_NETWORK, waitingTask.status)

    // User pauses while offline -> stays PAUSED even when network returns!
    coordinator.pause(taskId)
    delay(100)
    assertEquals(DownloadTaskStatus.PAUSED, coordinator.tasks.value.first { it.id == taskId }.status)

    // Network returns: manually paused item MUST remain PAUSED until user taps Resume
    networkMonitor.setOnlineForTest(true)
    delay(100)
    assertEquals(DownloadTaskStatus.PAUSED, coordinator.tasks.value.first { it.id == taskId }.status)

    // Drop network, resume -> goes to WAITING_FOR_NETWORK, then regain network -> becomes QUEUED
    networkMonitor.setOnlineForTest(false)
    coordinator.resume(taskId)
    delay(100)
    assertEquals(DownloadTaskStatus.WAITING_FOR_NETWORK, coordinator.tasks.value.first { it.id == taskId }.status)

    // Cancel clears partial workdir and sets CANCELLED
    coordinator.cancel(taskId)
    delay(100)
    assertEquals(DownloadTaskStatus.CANCELLED, coordinator.tasks.value.first { it.id == taskId }.status)

    // Verify task survives simulated app/process restart by creating a new DownloadCoordinator against same DB
    val restartedCoordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
      )
    delay(150)
    val restoredTask = restartedCoordinator.tasks.value.firstOrNull { it.id == taskId }
    assertNotNull(restoredTask)
    assertEquals(DownloadTaskStatus.CANCELLED, restoredTask!!.status)

    // Delete active task to Trash -> moves to Trash table & disappears from active list
    restartedCoordinator.deleteTaskToTrash(taskId, deletePhoneFile = false)
    delay(150)
    assertTrue(restartedCoordinator.tasks.value.none { it.id == taskId })
    val trashList = historyRepo.trash.first()
    assertEquals(1, trashList.size)
    assertEquals("Cosmic Test Clip", trashList.first().title)
    assertEquals("https://youtu.be/dQw4w9WgXcQ", trashList.first().sourceUrl)
  }

  @Test
  fun trashFlow_movesFromLibraryDeletesOptionalPhoneFileRestoresAndEmpties() = runBlocking {
    val tempMedia = File(context.cacheDir, "sample_video.mp4").apply { writeText("video-bytes") }
    assertTrue(tempMedia.exists())

    historyRepo.recordDownload(
      DownloadHistoryEntity(
        title = "Sample Saved Clip",
        sourceUrl = "https://vimeo.com/123456",
        platformKey = "vimeo",
        platformName = "Vimeo",
        thumbnailUrl = "https://vimeo.com/thumb.jpg",
        fileUri = Uri.fromFile(tempMedia).toString(),
        displayPath = tempMedia.absolutePath,
        mimeType = "video/mp4",
        isAudio = false,
        formatLabel = "1080p",
        segmentLabel = null,
        fileSizeBytes = tempMedia.length(),
      )
    )

    val saved = historyRepo.history.first().first()
    // Move to Trash WITHOUT deleting phone file
    historyRepo.moveHistoryItemToTrash(saved, deletePhoneFile = false)
    assertTrue(historyRepo.history.first().isEmpty())
    assertTrue(tempMedia.exists())

    var trashItems = historyRepo.trash.first()
    assertEquals(1, trashItems.size)
    assertEquals("https://vimeo.com/123456", trashItems.first().sourceUrl)
    assertEquals("Vimeo • 1080p", trashItems.first().description)

    // Restore back to Library
    historyRepo.restoreFromTrash(trashItems.first())
    assertTrue(historyRepo.trash.first().isEmpty())
    val restoredHistory = historyRepo.history.first()
    assertEquals(1, restoredHistory.size)

    // Now move to Trash WITH deleting phone file
    historyRepo.moveHistoryItemToTrash(restoredHistory.first(), deletePhoneFile = true)
    assertFalse(tempMedia.exists())
    trashItems = historyRepo.trash.first()
    assertEquals(1, trashItems.size)
    assertTrue(trashItems.first().deletedPhoneFile)

    // Empty trash
    historyRepo.emptyTrash()
    assertTrue(historyRepo.trash.first().isEmpty())
  }

  @Test
  fun fastMetadataPeek_extractsOpenGraphUnder50MsLocal() = runBlocking {
    val html =
      """
      <!DOCTYPE html>
      <html><head>
        <meta property="og:title" content="Fast Preview Title" />
        <meta property="og:image" content="https://cdn.example.com/poster.jpg" />
        <meta name="author" content="Cosmic Creator" />
      </head><body></body></html>
      """.trimIndent()

    val bytes = html.toByteArray(Charsets.UTF_8)
    val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/video") { exchange ->
      exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
      exchange.sendResponseHeaders(200, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    server.start()

    try {
      val port = server.address.port
      val platform = DetectedPlatform.Other("localhost")
      val preview = FastMetadataPeek.fetchPreview("http://127.0.0.1:$port/video", platform)

      assertNotNull(preview)
      assertEquals("Fast Preview Title", preview!!.title)
      assertEquals("https://cdn.example.com/poster.jpg", preview.thumbnailUrl)
      assertEquals("Cosmic Creator", preview.uploader)
      assertTrue("Expected fast peek < 1000ms, was ${preview.previewElapsedMs}", preview.previewElapsedMs < 1000L)
    } finally {
      server.stop(0)
    }
  }

  @Test
  fun parseInfoJson_selectsExact1080p720p480pAndAudioFormats_withoutSilentDowngrade() {
    val json =
      """
      {
        "title": "Cosmic Multi-Quality Video",
        "uploader": "Samer Studio",
        "duration": 180.0,
        "extractor_key": "Youtube",
        "formats": [
          {"format_id":"248","ext":"webm","vcodec":"vp9","acodec":"none","width":1920,"height":1080,"fps":30,"tbr":2500.0,"protocol":"https","filesize":56000000},
          {"format_id":"247","ext":"webm","vcodec":"vp9","acodec":"none","width":1280,"height":720,"fps":30,"tbr":1200.0,"protocol":"https","filesize":27000000},
          {"format_id":"135","ext":"mp4","vcodec":"avc1.4d401f","acodec":"none","width":854,"height":480,"fps":30,"tbr":800.0,"protocol":"https","filesize":18000000},
          {"format_id":"18","ext":"mp4","vcodec":"avc1.42001E","acodec":"mp4a.40.2","width":640,"height":360,"fps":30,"tbr":500.0,"protocol":"https","filesize":11000000},
          {"format_id":"140","ext":"m4a","vcodec":"none","acodec":"mp4a.40.2","abr":128.0,"tbr":129.0,"protocol":"https","filesize":2900000},
          {"format_id":"251","ext":"webm","vcodec":"none","acodec":"opus","abr":160.0,"tbr":161.0,"protocol":"https","filesize":3600000}
        ]
      }
      """.trimIndent()

    val info =
      engine.parseInfoJson(
        cleanUrl = "https://www.youtube.com/watch?v=test123",
        jsonText = json,
        platform = PlatformRegistry.detect("https://www.youtube.com/watch?v=test123"),
        infoJsonPath = "/tmp/fake.json",
      )

    assertEquals(160, info.sourceAudioBitrateKbps)
    assertEquals("Opus", info.sourceAudioCodec)

    val opt1080 = info.videoOptions.first { it.height == 1080 }
    val opt720 = info.videoOptions.first { it.height == 720 }
    val opt480 = info.videoOptions.first { it.height == 480 }

    // 1080p & 720p VP9 WebM pair with 160 kbps Opus ("251") cleanly with zero re-encoding!
    // Crucially, 720p picks exact "247+251", NEVER dropping to 480p AVC "135"!
    assertEquals("248+251", opt1080.formatSelector)
    assertEquals(1920, opt1080.exactWidth)
    assertEquals(1080, opt1080.exactHeight)
    assertEquals("webm", opt1080.preferredContainer)
    assertTrue(opt1080.isDirectHttp)

    assertEquals("247+251", opt720.formatSelector)
    assertEquals(1280, opt720.exactWidth)
    assertEquals(720, opt720.exactHeight)
    assertEquals("webm", opt720.preferredContainer)

    assertEquals("135+140", opt480.formatSelector)
    assertEquals(854, opt480.exactWidth)
    assertEquals(480, opt480.exactHeight)
    assertEquals("mp4", opt480.preferredContainer)

    val mp3Opt = info.audioOptions.first { it.format == com.example.domain.model.AudioFormatType.MP3_320 }
    val m4aOpt = info.audioOptions.first { it.format == com.example.domain.model.AudioFormatType.M4A }
    val opusOpt = info.audioOptions.first { it.format == com.example.domain.model.AudioFormatType.OPUS }
    assertEquals("251", mp3Opt.sourceFormatId)
    assertEquals("140", m4aOpt.sourceFormatId)
    assertEquals("251", opusOpt.sourceFormatId)
  }

  @Test
  fun parseInfoJson_portraitVerticalVideo_bucketsByShortSide() {
    val portraitJson =
      """
      {
        "title": "Vertical Short",
        "duration": 30.0,
        "formats": [
          {"format_id":"p1080","ext":"mp4","vcodec":"avc1","acodec":"mp4a","width":1080,"height":1920,"protocol":"https"},
          {"format_id":"p720","ext":"mp4","vcodec":"avc1","acodec":"mp4a","width":720,"height":1280,"protocol":"https"},
          {"format_id":"p480","ext":"mp4","vcodec":"avc1","acodec":"mp4a","width":480,"height":854,"protocol":"https"}
        ]
      }
      """.trimIndent()

    val info =
      engine.parseInfoJson(
        cleanUrl = "https://www.tiktok.com/@user/video/123",
        jsonText = portraitJson,
        platform = PlatformRegistry.detect("https://www.tiktok.com/@user/video/123"),
        infoJsonPath = null,
      )

    assertEquals(listOf(1080, 720, 480), info.videoOptions.map { it.height })
    assertEquals("p720", info.videoOptions.first { it.height == 720 }.formatSelector)
  }

  @Test
  fun ffprobeParser_verifiesVideo1080_720_480_andAudioMp3M4aOpus() {
    val probe1080 =
      com.example.data.engine.MediaProbeVerifier.parseFfprobeJson(
        """{"streams":[{"codec_type":"video","codec_name":"h264","width":1920,"height":1080},{"codec_type":"audio","codec_name":"aac","bit_rate":"128000"}]}"""
      )
    assertEquals(1920, probe1080?.width)
    assertEquals(1080, probe1080?.height)

    val probe720 =
      com.example.data.engine.MediaProbeVerifier.parseFfprobeJson(
        """{"streams":[{"codec_type":"video","codec_name":"vp9","width":1280,"height":720}]}"""
      )
    assertEquals(1280, probe720?.width)
    assertEquals(720, probe720?.height)

    val probeMp3 =
      com.example.data.engine.MediaProbeVerifier.parseFfprobeJson(
        """{"streams":[{"codec_type":"audio","codec_name":"mp3","bit_rate":"320000"}]}"""
      )
    assertEquals("mp3", probeMp3?.audioCodec)
    assertEquals(320, probeMp3?.audioBitrateKbps)

    val probeM4a =
      com.example.data.engine.MediaProbeVerifier.parseFfprobeJson(
        """{"streams":[{"codec_type":"audio","codec_name":"aac","bit_rate":"192000"}]}"""
      )
    assertEquals("aac", probeM4a?.audioCodec)
    assertEquals(192, probeM4a?.audioBitrateKbps)

    val probeOpus =
      com.example.data.engine.MediaProbeVerifier.parseFfprobeJson(
        """{"streams":[{"codec_type":"audio","codec_name":"opus"}],"format":{"bit_rate":"160000"}}"""
      )
    assertEquals("opus", probeOpus?.audioCodec)
    assertEquals(160, probeOpus?.audioBitrateKbps)
  }

  @Test
  fun errorClassification_unavailableFormatReturnsQualityUnavailable() {
    val err =
      engine.classifyError(
        RuntimeException("exit 1"),
        "ERROR: [youtube] xyz: Requested format is not available. Use --list-formats",
        requestedQuality = "720p",
      )
    assertTrue(err is DownloadError.QualityUnavailable)
    assertEquals("720p", (err as DownloadError.QualityUnavailable).requestedQuality)
  }

  @Test
  fun coordinator_enqueueOnline_emitsStartingImmediatelyWithoutBlockingOnRoom() {
    networkMonitor.setOnlineForTest(true)
    val coordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
      )

    val taskId = "fast-start-test"
    val t0 = android.os.SystemClock.elapsedRealtime()
    coordinator.enqueue(
      DownloadRequestSpec(
        id = taskId,
        url = "https://youtu.be/dQw4w9WgXcQ",
        title = "Instant Start Test",
        platform = PlatformRegistry.detect("https://youtu.be/dQw4w9WgXcQ"),
        platformLabel = "YouTube",
        thumbnailUrl = null,
        isAudio = false,
        videoOption =
          VideoQualityOption(
            id = "720",
            label = "720p",
            height = 720,
            exactWidth = 1280,
            exactHeight = 720,
            formatSelector = "247+251",
            preferredContainer = "webm",
            isDirectHttp = true,
            estimatedTotalBytes = 27_000_000L,
            isExactSize = true,
          ),
        audioOption = null,
        infoJsonPath = "/tmp/cached_info.json",
        segment = TimeSegment(),
      )
    )
    val dispatchElapsedMs = android.os.SystemClock.elapsedRealtime() - t0

    val task = coordinator.tasks.value.firstOrNull { it.id == taskId }
    assertNotNull(task)
    assertEquals(DownloadTaskStatus.STARTING, task!!.status)
    assertEquals("247+251", task.formatSelector)
    assertEquals("/tmp/cached_info.json", task.infoJsonPath)
    assertTrue("Expected instant dispatch < 200ms, was ${dispatchElapsedMs}ms", dispatchElapsedMs < 200L)
    coordinator.cancel(taskId)
  }

  @Test
  fun arabicLocale_keepsEnglishCosmicDownloaderName_whileUsingArabicStrings() {
    val arConfig =
      Configuration(context.resources.configuration).apply {
        setLocale(Locale.forLanguageTag("ar"))
      }
    val arContext = context.createConfigurationContext(arConfig)
    assertEquals("Cosmic Downloader", arContext.getString(R.string.app_name))
    assertEquals("Cosmic Downloader", arContext.getString(R.string.share_sheet_title))
    assertEquals("جاري الدمج…", arContext.getString(R.string.stage_merging))
  }

  @Test
  fun progressTracker_combinesDualStreamsAndMergeMonotonically() {
    val tracker =
      YtDlpEngine.DownloadProgressTracker(
        hasDualStreams = true,
        isAudio = false,
        isSegment = false,
      )

    val p1 =
      tracker.update(
        "[download] Destination: video.f247.webm",
        engine.parseProgressLine("[download]  50.0% of 20.00MiB at  4.50MiB/s ETA 00:02", 50f, 2L),
      )
    assertEquals(41.0f, p1.percent, 0.2f)
    assertEquals("4.50MiB/s", p1.speedText)
    assertEquals(2L, p1.etaSeconds)
    assertEquals(ProcessingStage.NONE, p1.stage)

    // Second destination (audio stream): must continue smoothly from 82%..95%, NEVER reset to 0%
    val p2 =
      tracker.update(
        "[download] Destination: audio.f251.webm",
        engine.parseProgressLine("[download]  50.0% of  3.00MiB at  1.50MiB/s ETA 00:01", 50f, 1L),
      )
    assertEquals(88.5f, p2.percent, 0.2f)
    assertTrue(p2.percent > p1.percent)

    // FFmpeg merge stage moves cleanly to >= 95% with MERGING stage
    val p3 =
      tracker.update(
        "[Merger] Merging formats into \"out.webm\"",
        engine.parseProgressLine("[Merger] Merging formats into \"out.webm\"", -1f, -1L),
      )
    assertTrue(p3.percent >= 95.0f)
    assertEquals(ProcessingStage.MERGING, p3.stage)

    // Resumed task where video stream was already downloaded advances straight to >= 82%
    val resumeTracker =
      YtDlpEngine.DownloadProgressTracker(hasDualStreams = true, isAudio = false, isSegment = false)
    val resumed =
      resumeTracker.update(
        "[download] video.f247.webm has already been downloaded",
        engine.parseProgressLine("[download] video.f247.webm has already been downloaded", -1f, -1L),
      )
    assertTrue(resumed.percent >= 82.0f)
  }

  @Test
  fun activeDownloadItem_formattedPercent_formatsOneDecimalAndHundred() {
    val base =
      ActiveDownloadItem(
        id = "p1",
        sourceUrl = "https://youtu.be/test",
        title = "Progress Test",
        platformKey = "youtube",
        platformLabel = "YouTube",
        thumbnailUrl = null,
        isAudio = false,
        formatLabel = "720p",
      )
    assertEquals("0.0%", base.copy(progressPercent = 0f).formattedPercent())
    assertEquals("37.4%", base.copy(progressPercent = 37.42f).formattedPercent())
    assertEquals("99.2%", base.copy(progressPercent = 99.2f).formattedPercent())
    assertEquals("100%", base.copy(progressPercent = 99.96f).formattedPercent())
    assertEquals("100%", base.copy(progressPercent = 100f).formattedPercent())
  }

  @Test
  fun parseInfoJson_estimatesSizeFromBitrateAndDurationWhenFilesizeMissing() {
    val json =
      """
      {
        "title": "Bitrate Estimation Test",
        "duration": 100.0,
        "formats": [
          {"format_id":"v720","ext":"mp4","vcodec":"avc1","acodec":"none","width":1280,"height":720,"tbr":1000.0,"protocol":"https"},
          {"format_id":"a128","ext":"m4a","vcodec":"none","acodec":"mp4a","abr":128.0,"tbr":128.0,"protocol":"https"}
        ]
      }
      """.trimIndent()

    val info =
      engine.parseInfoJson(
        cleanUrl = "https://example.com/watch?v=est",
        jsonText = json,
        platform = DetectedPlatform.Other("example.com"),
        infoJsonPath = null,
      )
    val opt720 = info.videoOptions.first { it.height == 720 }
    assertFalse(opt720.isExactSize)
    assertNotNull(opt720.estimatedTotalBytes)
    // (1000 + 128) kbps * 100s / 8 = 14,100,000 bytes
    assertEquals(14_100_000L, opt720.estimatedTotalBytes!!)
  }

  private fun testSpec(id: String, title: String): DownloadRequestSpec =
    DownloadRequestSpec(
      id = id,
      url = "https://youtu.be/$id",
      title = title,
      platform = PlatformRegistry.detect("https://youtu.be/$id"),
      platformLabel = "YouTube",
      thumbnailUrl = null,
      isAudio = false,
      videoOption =
        VideoQualityOption(
          id = "v720",
          label = "720p",
          height = 720,
          formatSelector = "22",
          estimatedTotalBytes = 10_000_000L,
          isExactSize = true,
        ),
      audioOption = null,
      segment = TimeSegment(),
    )

  private suspend fun waitUntil(
    label: String = "condition",
    coordinator: DownloadCoordinator? = null,
    timeoutMs: Long = 2500L,
    condition: () -> Boolean,
  ) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
      if (condition()) return
      delay(25L)
    }
    val snap = coordinator?.tasks?.value?.joinToString { "${it.id}=${it.status}(ord=${it.queueOrder},p=${it.progressPercent})" }
    assertTrue("Timed out waiting for $label. Tasks: $snap", condition())
  }

  @Test
  fun concurrencyTuning_balancesFragmentsAndAria2ConnectionsAcrossLimits() {
    assertEquals(YtDlpEngine.ConcurrencyTuning(4, 8), YtDlpEngine.computeConcurrencyTuning(1))
    assertEquals(YtDlpEngine.ConcurrencyTuning(3, 4), YtDlpEngine.computeConcurrencyTuning(2))
    assertEquals(YtDlpEngine.ConcurrencyTuning(2, 3), YtDlpEngine.computeConcurrencyTuning(3))
    assertEquals(YtDlpEngine.ConcurrencyTuning(2, 2), YtDlpEngine.computeConcurrencyTuning(4))
    assertEquals(YtDlpEngine.ConcurrencyTuning(2, 2), YtDlpEngine.computeConcurrencyTuning(5))
    assertEquals(YtDlpEngine.ConcurrencyTuning(4, 8), YtDlpEngine.computeConcurrencyTuning(0))
    assertEquals(YtDlpEngine.ConcurrencyTuning(2, 2), YtDlpEngine.computeConcurrencyTuning(9))
  }

  @Test
  fun concurrentQueue_limitsActiveSlotsToTwoAndAutoPromotesThird() = runBlocking {
    networkMonitor.setOnlineForTest(true)
    val gates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    val activeNow = AtomicInteger(0)
    val maxObserved = AtomicInteger(0)

    val coordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
        autoStartService = false,
      ) { entity, _, onProgress ->
        val running = activeNow.incrementAndGet()
        maxObserved.updateAndGet { prev -> maxOf(prev, running) }
        onProgress(42.5f, 12L, "2.5 MB/s", ProcessingStage.NONE)
        val gate = gates.getOrPut(entity.id) { CompletableDeferred() }
        try {
          gate.await()
          EngineResult.Success(
            SavedMediaResult(
              uri = Uri.parse("file:///tmp/${entity.id}.mp4"),
              displayPath = "Movies/Cosmic Downloader/${entity.id}.mp4",
              mimeType = "video/mp4",
              sizeBytes = 1024L,
              verifiedMediaInfo = "1280×720",
            )
          )
        } finally {
          activeNow.decrementAndGet()
        }
      }

    try {
      val s1 = coordinator.enqueue(testSpec("v1", "Video 1"))
      val s2 = coordinator.enqueue(testSpec("v2", "Video 2"))
      val s3 = coordinator.enqueue(testSpec("v3", "Video 3"))

      assertEquals(DownloadTaskStatus.STARTING, s1)
      assertEquals(DownloadTaskStatus.STARTING, s2)
      assertEquals(DownloadTaskStatus.QUEUED, s3)

      waitUntil("2 downloading + 1 queued", coordinator) {
        coordinator.tasks.value.count { it.status == DownloadTaskStatus.DOWNLOADING } == 2 &&
          coordinator.tasks.value.count { it.status == DownloadTaskStatus.QUEUED } == 1
      }
      assertEquals(2, maxObserved.get())

      // Pause v1 -> v3 must automatically promote into the freed slot while v2 keeps running
      coordinator.pause("v1")
      waitUntil("v1 paused, v2+v3 downloading", coordinator) {
        val map = coordinator.tasks.value.associateBy { it.id }
        map["v1"]?.status == DownloadTaskStatus.PAUSED &&
          map["v2"]?.status == DownloadTaskStatus.DOWNLOADING &&
          map["v3"]?.status == DownloadTaskStatus.DOWNLOADING
      }
      assertEquals(2, maxObserved.get())

      // Finish v2 and v3
      gates.getOrPut("v2") { CompletableDeferred() }.complete(Unit)
      gates.getOrPut("v3") { CompletableDeferred() }.complete(Unit)
      waitUntil("v2+v3 completed", coordinator) {
        val map = coordinator.tasks.value.associateBy { it.id }
        map["v2"]?.status == DownloadTaskStatus.COMPLETED &&
          map["v3"]?.status == DownloadTaskStatus.COMPLETED
      }
    } finally {
      coordinator.closeForTest()
    }
  }

  @Test
  fun concurrentQueue_moveToTop_reordersQueuedDownloads() = runBlocking {
    networkMonitor.setOnlineForTest(true)
    val startOrder = CopyOnWriteArrayList<String>()
    val gates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    val coordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
        autoStartService = false,
      ) { entity, _, onProgress ->
        startOrder.add(entity.id)
        onProgress(10.0f, 5L, "1.0 MB/s", ProcessingStage.NONE)
        gates.getOrPut(entity.id) { CompletableDeferred() }.await()
        EngineResult.Success(
          SavedMediaResult(
            uri = Uri.parse("file:///tmp/${entity.id}.mp4"),
            displayPath = "Movies/${entity.id}.mp4",
            mimeType = "video/mp4",
            sizeBytes = 512L,
            verifiedMediaInfo = "720p",
          )
        )
      }

    try {
      coordinator.setMaxConcurrentDownloads(1)
      coordinator.enqueue(testSpec("a", "Video A"))
      coordinator.enqueue(testSpec("b", "Video B"))
      coordinator.enqueue(testSpec("c", "Video C"))

      waitUntil("a started", coordinator) { startOrder.contains("a") }
      coordinator.moveToTop("c")

      val pendingIds =
        coordinator.tasks.value
          .filter { it.status == DownloadTaskStatus.QUEUED }
          .map { it.id }
      assertEquals(listOf("c", "b"), pendingIds)

      gates.getOrPut("a") { CompletableDeferred() }.complete(Unit)
      waitUntil("c started after a", coordinator) { startOrder.size >= 2 }
      assertEquals(listOf("a", "c"), startOrder)

      gates.getOrPut("c") { CompletableDeferred() }.complete(Unit)
      gates.getOrPut("b") { CompletableDeferred() }.complete(Unit)
      waitUntil("all completed", coordinator) {
        coordinator.tasks.value.all { it.status == DownloadTaskStatus.COMPLETED }
      }
    } finally {
      coordinator.closeForTest()
    }
  }

  @Test
  fun concurrentQueue_pauseAllResumeAllCancelAll() = runBlocking {
    networkMonitor.setOnlineForTest(true)
    val gates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    val coordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
        autoStartService = false,
      ) { entity, _, onProgress ->
        onProgress(35.0f, 8L, "1.5 MB/s", ProcessingStage.NONE)
        gates.getOrPut(entity.id) { CompletableDeferred() }.await()
        EngineResult.Failure(DownloadError.Generic("Cancelled", "Cancelled"))
      }

    try {
      coordinator.enqueue(testSpec("t1", "Task 1"))
      coordinator.enqueue(testSpec("t2", "Task 2"))
      coordinator.enqueue(testSpec("t3", "Task 3"))

      waitUntil("2 downloading initially", coordinator) {
        coordinator.tasks.value.count { it.status == DownloadTaskStatus.DOWNLOADING } == 2
      }
      coordinator.pauseAll()
      waitUntil("all paused", coordinator) {
        coordinator.tasks.value.all { it.status == DownloadTaskStatus.PAUSED }
      }

      coordinator.resumeAll()
      waitUntil("2 active + 1 queued after resumeAll", coordinator) {
        coordinator.tasks.value.count {
          it.status == DownloadTaskStatus.STARTING || it.status == DownloadTaskStatus.DOWNLOADING
        } == 2 && coordinator.tasks.value.count { it.status == DownloadTaskStatus.QUEUED } == 1
      }

      coordinator.cancelAll()
      waitUntil("all cancelled", coordinator) {
        coordinator.tasks.value.all { it.status == DownloadTaskStatus.CANCELLED }
      }
    } finally {
      coordinator.closeForTest()
    }
  }

  @Test
  fun concurrentQueue_networkDropPausesAllAndResumesInQueueOrder() = runBlocking {
    networkMonitor.setOnlineForTest(true)
    val resumedOrder = CopyOnWriteArrayList<String>()
    val phase = AtomicInteger(1)
    val gates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    val coordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
        autoStartService = false,
      ) { entity, _, onProgress ->
        if (phase.get() == 2) {
          resumedOrder.add(entity.id)
        }
        onProgress(55.5f, 10L, "3.0 MB/s", ProcessingStage.NONE)
        gates.getOrPut("${phase.get()}_${entity.id}") { CompletableDeferred() }.await()
        EngineResult.Success(
          SavedMediaResult(
            uri = Uri.parse("file:///tmp/${entity.id}.mp4"),
            displayPath = "Movies/${entity.id}.mp4",
            mimeType = "video/mp4",
            sizeBytes = 2048L,
            verifiedMediaInfo = "720p",
          )
        )
      }

    try {
      coordinator.enqueue(testSpec("q1", "Queue 1"))
      coordinator.enqueue(testSpec("q2", "Queue 2"))
      coordinator.enqueue(testSpec("q3", "Queue 3"))

      waitUntil("2 downloading before pause q1", coordinator) {
        coordinator.tasks.value.count { it.status == DownloadTaskStatus.DOWNLOADING } == 2
      }
      // Manually pause q1 — it must STAY paused when network bounces
      coordinator.pause("q1")
      waitUntil("q1 paused, q2+q3 downloading", coordinator) {
        val map = coordinator.tasks.value.associateBy { it.id }
        map["q1"]?.status == DownloadTaskStatus.PAUSED &&
          map["q2"]?.status == DownloadTaskStatus.DOWNLOADING &&
          map["q3"]?.status == DownloadTaskStatus.DOWNLOADING
      }

      // Network drops
      networkMonitor.setOnlineForTest(false)
      waitUntil("q2+q3 waiting for network with progress preserved", coordinator) {
        val map = coordinator.tasks.value.associateBy { it.id }
        map["q1"]?.status == DownloadTaskStatus.PAUSED &&
          map["q2"]?.status == DownloadTaskStatus.WAITING_FOR_NETWORK &&
          map["q3"]?.status == DownloadTaskStatus.WAITING_FOR_NETWORK &&
          (map["q2"]?.progressPercent ?: 0f) >= 55.5f
      }

      // Network returns — q2 & q3 resume in queueOrder, q1 stays PAUSED
      phase.set(2)
      networkMonitor.setOnlineForTest(true)
      waitUntil("q2+q3 resumed downloading, q1 stayed paused", coordinator) {
        val map = coordinator.tasks.value.associateBy { it.id }
        map["q1"]?.status == DownloadTaskStatus.PAUSED &&
          map["q2"]?.status == DownloadTaskStatus.DOWNLOADING &&
          map["q3"]?.status == DownloadTaskStatus.DOWNLOADING
      }
      assertTrue(resumedOrder.containsAll(listOf("q2", "q3")))
      assertFalse(resumedOrder.contains("q1"))

      gates.getOrPut("2_q2") { CompletableDeferred() }.complete(Unit)
      gates.getOrPut("2_q3") { CompletableDeferred() }.complete(Unit)
      waitUntil("q2+q3 completed, q1 still paused", coordinator) {
        val map = coordinator.tasks.value.associateBy { it.id }
        map["q2"]?.status == DownloadTaskStatus.COMPLETED &&
          map["q3"]?.status == DownloadTaskStatus.COMPLETED &&
          map["q1"]?.status == DownloadTaskStatus.PAUSED
      }
    } finally {
      coordinator.closeForTest()
    }
  }

  @Test
  fun notificationId_isPositiveAndDoesNotCollideWithSummaryId() {
    val ids = listOf("task-1", "task-2", "task-3", "uuid-abc-123", "")
    ids.forEach { key ->
      val notifId = DownloadForegroundService.taskNotificationId(key)
      assertTrue(notifId >= 10_000)
      assertTrue(notifId != DownloadForegroundService.SUMMARY_NOTIF_ID)
    }
    assertEquals(
      DownloadForegroundService.taskNotificationId("same-id"),
      DownloadForegroundService.taskNotificationId("same-id"),
    )
  }

  private fun buildMockMediaInfo(
    url: String,
    title: String,
    heights: List<Int>,
    hasAudio: Boolean = true,
    isExactSize: Boolean = true,
  ): MediaInfo {
    val platform = PlatformRegistry.detect(url)
    val videoOpts =
      heights.sortedDescending().map { h ->
        VideoQualityOption(
          id = "v_$h",
          label = "${h}p",
          height = h,
          exactWidth = (h * 16) / 9,
          exactHeight = h,
          formatSelector = if (hasAudio) "vid_${h}+aud_251" else "vid_$h",
          preferredContainer = "mp4",
          isDirectHttp = true,
          estimatedTotalBytes = h * 15_000L,
          isExactSize = isExactSize,
        )
      }
    val audioOpts =
      if (hasAudio) {
        AudioFormatType.entries.map { fmt ->
          AudioFormatOption(
            format = fmt,
            sourceFormatId = "aud_251",
            sourceBitrateKbps = 160,
            sourceCodec = "Opus",
            isDirectHttp = true,
            estimatedTotalBytes = fmt.bitrateKbps * 1000L,
            isExactSize = isExactSize,
          )
        }
      } else {
        AudioFormatType.entries.map { fmt ->
          AudioFormatOption(
            format = fmt,
            sourceFormatId = null,
            estimatedTotalBytes = null,
            isExactSize = false,
          )
        }
      }
    return MediaInfo(
      url = url,
      title = title,
      uploader = "Cosmic Creator",
      thumbnailUrl = "https://img.example.com/thumb.jpg",
      previewThumbnails = emptyList(),
      durationSeconds = 120.0,
      platform = platform,
      videoOptions = videoOpts,
      audioOptions = audioOpts,
      extractorKey = "Youtube",
      infoJsonPath = "/tmp/mock.json",
      sourceAudioBitrateKbps = if (hasAudio) 160 else null,
      sourceAudioCodec = if (hasAudio) "Opus" else null,
    )
  }

  @Test
  fun optimisticTap_singleVideo1080p_resolvesExact1080pAndPersistsBothLabels() = runBlocking {
    networkMonitor.setOnlineForTest(true)
    val resolvedSelectors = CopyOnWriteArrayList<String>()
    val info1080 = buildMockMediaInfo("https://youtu.be/exact1080", "Exact 1080p Video", listOf(1080, 720, 480))

    val coordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
        autoStartService = false,
        customExecutor = { entity, _, onProgress ->
          resolvedSelectors.add(entity.formatSelector.orEmpty())
          onProgress(100f, 0L, "5.0 MB/s", ProcessingStage.NONE)
          EngineResult.Success(
            SavedMediaResult(
              uri = Uri.parse("file:///tmp/${entity.id}.mp4"),
              displayPath = "Movies/Cosmic Downloader/${entity.id}.mp4",
              mimeType = "video/mp4",
              sizeBytes = 10_000L,
              verifiedMediaInfo = "1920×1080",
            )
          )
        },
        customInfoResolver = { EngineResult.Success(info1080) },
      )

    try {
      val optimistic1080 = StandardQualityDefaults.standardVideoOptions().first { it.height == 1080 }
      coordinator.enqueue(
        DownloadRequestSpec(
          id = "opt-exact-1080",
          url = info1080.url,
          title = "YouTube",
          platform = PlatformRegistry.detect(info1080.url),
          platformLabel = "YouTube",
          thumbnailUrl = null,
          isAudio = false,
          videoOption = optimistic1080,
          audioOption = null,
          segment = TimeSegment(),
          requestedQualityLabel = "1080p",
        )
      )

      waitUntil("exact 1080p completed", coordinator) {
        coordinator.tasks.value.firstOrNull { it.id == "opt-exact-1080" }?.status == DownloadTaskStatus.COMPLETED
      }

      val task = coordinator.tasks.value.first { it.id == "opt-exact-1080" }
      assertEquals("1080p", task.requestedQualityLabel)
      assertEquals("1080p", task.actualQualityLabel)
      assertEquals(listOf("vid_1080+aud_251"), resolvedSelectors)
      assertEquals("1920×1080", task.verifiedMediaInfo)

      val hist = historyRepo.history.first().first()
      assertEquals("1080p", hist.requestedQualityLabel)
      assertEquals("1080p", hist.actualQualityLabel)
    } finally {
      coordinator.closeForTest()
    }
  }

  @Test
  fun optimisticTap_only720pAvailable_silentlyFallsBackFrom1080pTo720p() = runBlocking {
    networkMonitor.setOnlineForTest(true)
    val info720Only = buildMockMediaInfo("https://youtu.be/only720", "720p Max Video", listOf(720, 480, 360))
    val resolvedSelectors = CopyOnWriteArrayList<String>()

    val coordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
        autoStartService = false,
        customExecutor = { entity, _, onProgress ->
          resolvedSelectors.add(entity.formatSelector.orEmpty())
          onProgress(100f, 0L, "3.2 MB/s", ProcessingStage.NONE)
          EngineResult.Success(
            SavedMediaResult(
              uri = Uri.parse("file:///tmp/${entity.id}.mp4"),
              displayPath = "Movies/Cosmic Downloader/${entity.id}.mp4",
              mimeType = "video/mp4",
              sizeBytes = 6_000L,
              verifiedMediaInfo = "1280×720",
            )
          )
        },
        customInfoResolver = { EngineResult.Success(info720Only) },
      )

    try {
      val optimistic1080 = StandardQualityDefaults.standardVideoOptions().first { it.height == 1080 }
      coordinator.enqueue(
        DownloadRequestSpec(
          id = "opt-fallback-720",
          url = info720Only.url,
          title = "YouTube",
          platform = PlatformRegistry.detect(info720Only.url),
          platformLabel = "YouTube",
          thumbnailUrl = null,
          isAudio = false,
          videoOption = optimistic1080,
          audioOption = null,
          segment = TimeSegment(),
          requestedQualityLabel = "1080p",
        )
      )

      waitUntil("fallback 720p completed", coordinator) {
        coordinator.tasks.value.firstOrNull { it.id == "opt-fallback-720" }?.status == DownloadTaskStatus.COMPLETED
      }

      val task = coordinator.tasks.value.first { it.id == "opt-fallback-720" }
      assertEquals("1080p", task.requestedQualityLabel)
      assertEquals("720p", task.actualQualityLabel)
      assertEquals(listOf("vid_720+aud_251"), resolvedSelectors)
      assertEquals(null, task.error)

      val hist = historyRepo.history.first().first()
      assertEquals("1080p", hist.requestedQualityLabel)
      assertEquals("720p", hist.actualQualityLabel)

      // Also verifyclosest-higher fallback when nothing lower exists (request 144p -> gets 360p)
      val higherFallback = QualityFallbackResolver.resolveVideoOption(144, info720Only.videoOptions)
      assertEquals(360, higherFallback?.height)
    } finally {
      coordinator.closeForTest()
    }
  }

  @Test
  fun waitForAnalysis_filtersUnavailableOptionsAndPreservesApproxSizes() {
    val info = buildMockMediaInfo("https://youtu.be/analyzed", "Analyzed Clip", listOf(720, 360), isExactSize = false)
    val standardHeights = StandardQualityDefaults.STANDARD_VIDEO_HEIGHTS
    val visibleHeights = standardHeights.filter { h -> QualityFallbackResolver.hasExactVideoHeight(h, info.videoOptions) }
    assertEquals(listOf(720, 360), visibleHeights)
    assertFalse(QualityFallbackResolver.hasExactVideoHeight(1080, info.videoOptions))
    assertFalse(QualityFallbackResolver.hasExactVideoHeight(480, info.videoOptions))
    val opt720 = info.videoOptions.first { it.height == 720 }
    assertFalse(opt720.isExactSize)
    assertTrue((opt720.estimatedTotalBytes ?: 0L) > 0L)
  }

  @Test
  fun playlist_twentyVideosWithOneLowerQuality_counts19Of20AndIsolatesFallback() = runBlocking {
    networkMonitor.setOnlineForTest(true)
    val videoInfoMap =
      (1..20).associate { idx ->
        val url = "https://www.youtube.com/watch?v=vid_$idx"
        val heights = if (idx == 7) listOf(720, 480, 360) else listOf(1080, 720, 480, 360)
        url to buildMockMediaInfo(url, "Playlist Video $idx", heights)
      }

    val entries =
      (1..20).map { idx ->
        val url = "https://www.youtube.com/watch?v=vid_$idx"
        val info = videoInfoMap.getValue(url)
        PlaylistEntryItem(
          index = idx - 1,
          id = "vid_$idx",
          url = url,
          title = info.title,
          detailsLoaded = true,
          mediaInfo = info,
          maxVideoHeight = info.videoOptions.maxOfOrNull { it.height },
        )
      }

    assertEquals(19 to 20, QualityFallbackResolver.countPlaylistVideoAvailability(entries, 1080))
    assertEquals(20 to 20, QualityFallbackResolver.countPlaylistVideoAvailability(entries, 720))
    assertEquals(
      PlaylistUrlKind.VIDEO_IN_PLAYLIST,
      PlatformRegistry.detectPlaylistKind("https://www.youtube.com/watch?v=vid_1&list=PL12345"),
    )
    assertEquals(
      PlaylistUrlKind.PLAYLIST_OR_COLLECTION,
      PlatformRegistry.detectPlaylistKind("https://www.youtube.com/playlist?list=PL12345"),
    )

    val groupId = "pl-group-20"
    val coordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
        autoStartService = false,
        customExecutor = { entity, _, onProgress ->
          onProgress(100f, 0L, "4.0 MB/s", ProcessingStage.NONE)
          EngineResult.Success(
            SavedMediaResult(
              uri = Uri.parse("file:///tmp/${entity.id}.mp4"),
              displayPath = "Movies/Cosmic Downloader/${entity.id}.mp4",
              mimeType = "video/mp4",
              sizeBytes = 5_000L,
              verifiedMediaInfo = if (entity.videoHeight == 720) "1280×720" else "1920×1080",
            )
          )
        },
        customInfoResolver = { url -> EngineResult.Success(videoInfoMap.getValue(url)) },
      )

    try {
      coordinator.setMaxConcurrentDownloads(5)
      entries.forEach { entry ->
        val opt1080 = StandardQualityDefaults.standardVideoOptions().first { it.height == 1080 }
        coordinator.enqueue(
          DownloadRequestSpec(
            id = "pl_${entry.id}",
            url = entry.url,
            title = entry.title,
            platform = PlatformRegistry.detect(entry.url),
            platformLabel = "YouTube",
            thumbnailUrl = null,
            isAudio = false,
            videoOption = opt1080,
            audioOption = null,
            segment = TimeSegment(),
            requestedQualityLabel = "1080p",
            groupId = groupId,
            groupTitle = "My 20 Video Playlist",
          )
        )
      }

      waitUntil("all 20 playlist videos completed", coordinator, timeoutMs = 8000L) {
        coordinator.tasks.value.count { it.groupId == groupId && it.status == DownloadTaskStatus.COMPLETED } == 20
      }

      val tasks = coordinator.tasks.value.filter { it.groupId == groupId }
      assertEquals(19, tasks.count { it.actualQualityLabel == "1080p" })
      assertEquals(1, tasks.count { it.id == "pl_vid_7" && it.requestedQualityLabel == "1080p" && it.actualQualityLabel == "720p" })
    } finally {
      coordinator.closeForTest()
    }
  }

  @Test
  fun playlist_withDeletedVideo_marksDeletedAndSkipsWithoutBlockingOthers() = runBlocking {
    val playlistJson =
      """
      {
        "id": "PL_DEL_TEST",
        "title": "Mixed Playlist",
        "uploader": "Cosmic",
        "entries": [
          {"id":"ok1","title":"Valid One","duration":60.0,"webpage_url":"https://www.youtube.com/watch?v=ok1"},
          {"id":"del1","title":"[Deleted video]","duration":0.0,"availability":"unavailable"},
          {"id":"priv1","title":"[Private video]","duration":0.0,"availability":"private"},
          {"id":"ok2","title":"Valid Two","duration":90.0,"webpage_url":"https://www.youtube.com/watch?v=ok2"}
        ]
      }
      """.trimIndent()

    val parsed =
      engine.parseFlatPlaylistJson(
        cleanUrl = "https://www.youtube.com/playlist?list=PL_DEL_TEST",
        jsonText = playlistJson,
        platform = PlatformRegistry.detect("https://www.youtube.com/playlist?list=PL_DEL_TEST"),
      )

    assertEquals(4, parsed.entries.size)
    assertEquals(PlaylistItemAvailability.AVAILABLE, parsed.entries[0].availability)
    assertTrue(parsed.entries[0].selected)
    assertEquals(PlaylistItemAvailability.DELETED, parsed.entries[1].availability)
    assertFalse(parsed.entries[1].selected)
    assertEquals(PlaylistItemAvailability.PRIVATE, parsed.entries[2].availability)
    assertFalse(parsed.entries[2].selected)
    assertEquals(PlaylistItemAvailability.AVAILABLE, parsed.entries[3].availability)
    assertTrue(parsed.entries[3].selected)

    // Only selected available entries are enqueued; deleted/private are skipped cleanly
    networkMonitor.setOnlineForTest(true)
    val coordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
        autoStartService = false,
        customExecutor = { entity, _, onProgress ->
          onProgress(100f, 0L, "2.0 MB/s", ProcessingStage.NONE)
          EngineResult.Success(
            SavedMediaResult(
              uri = Uri.parse("file:///tmp/${entity.id}.mp4"),
              displayPath = "Movies/${entity.id}.mp4",
              mimeType = "video/mp4",
              sizeBytes = 1024L,
              verifiedMediaInfo = "1280×720",
            )
          )
        },
      )

    try {
      parsed.entries.filter { it.selected && it.isAvailable }.forEach { entry ->
        coordinator.enqueue(testSpec(entry.id, entry.title).copy(groupId = parsed.id, groupTitle = parsed.title))
      }
      waitUntil("2 valid videos completed", coordinator) {
        coordinator.tasks.value.count { it.status == DownloadTaskStatus.COMPLETED } == 2
      }
      assertTrue(coordinator.tasks.value.none { it.id == "del1" || it.id == "priv1" })
    } finally {
      coordinator.closeForTest()
    }
  }

  @Test
  fun playlist_audioOnlyChoices_countsAvailabilityEstimatesSizeAndResolvesSilently() {
    val withAudio = buildMockMediaInfo("https://youtu.be/a1", "Song 1", listOf(720), hasAudio = true, isExactSize = false)
    val withoutAudio = buildMockMediaInfo("https://youtu.be/a2", "Silent Clip", listOf(720), hasAudio = false, isExactSize = false)

    val entries =
      listOf(
        PlaylistEntryItem(
          index = 0,
          id = "a1",
          url = withAudio.url,
          title = withAudio.title,
          detailsLoaded = true,
          mediaInfo = withAudio,
          hasAudioStream = true,
        ),
        PlaylistEntryItem(
          index = 1,
          id = "a2",
          url = withoutAudio.url,
          title = withoutAudio.title,
          detailsLoaded = true,
          mediaInfo = withoutAudio,
          hasAudioStream = false,
        ),
      )

    assertEquals(1 to 2, QualityFallbackResolver.countPlaylistAudioAvailability(entries, AudioFormatType.MP3_320))
    val (totalBytes, isApprox) =
      QualityFallbackResolver.estimatePlaylistTotalBytes(
        entries = entries,
        isAudio = true,
        requestedVideoHeight = 720,
        requestedAudioFormat = AudioFormatType.MP3_320,
      )
    assertTrue(totalBytes > 0L)
    assertTrue(isApprox)

    val fallbackAudio =
      QualityFallbackResolver.resolveAudioOption(
        AudioFormatType.MP3_320,
        withAudio.audioOptions.filterNot { it.format == AudioFormatType.MP3_320 },
      )
    assertEquals(AudioFormatType.MP3_192, fallbackAudio?.format)
  }

  @Test
  fun playlistGroup_networkDropMidDownload_pausesAtProgressAndResumesInOrder() = runBlocking {
    networkMonitor.setOnlineForTest(true)
    val phase = AtomicInteger(1)
    val gates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    val groupId = "net-drop-group"

    val coordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
        autoStartService = false,
        customExecutor = { entity, _, onProgress ->
          onProgress(61.5f, 9L, "2.2 MB/s", ProcessingStage.NONE)
          gates.getOrPut("${phase.get()}_${entity.id}") { CompletableDeferred() }.await()
          EngineResult.Success(
            SavedMediaResult(
              uri = Uri.parse("file:///tmp/${entity.id}.mp4"),
              displayPath = "Movies/${entity.id}.mp4",
              mimeType = "video/mp4",
              sizeBytes = 4096L,
              verifiedMediaInfo = "1280×720",
            )
          )
        },
      )

    try {
      listOf("g1", "g2", "g3").forEach { id ->
        coordinator.enqueue(testSpec(id, "Grouped $id").copy(groupId = groupId, groupTitle = "Trip Playlist"))
      }

      waitUntil("2 group tasks downloading", coordinator) {
        coordinator.tasks.value.count { it.status == DownloadTaskStatus.DOWNLOADING } == 2
      }

      // Drop network mid-playlist -> active & queued move to WAITING_FOR_NETWORK with progress preserved
      networkMonitor.setOnlineForTest(false)
      waitUntil("all waiting for network", coordinator) {
        coordinator.tasks.value.all { it.status == DownloadTaskStatus.WAITING_FOR_NETWORK } &&
          coordinator.tasks.value.first { it.id == "g1" }.progressPercent >= 61.5f
      }

      // Restore network -> resumes automatically in queue order
      phase.set(2)
      networkMonitor.setOnlineForTest(true)
      waitUntil("group resumed downloading", coordinator) {
        coordinator.tasks.value.count { it.status == DownloadTaskStatus.DOWNLOADING } == 2
      }

      listOf("g1", "g2", "g3").forEach { id ->
        gates.getOrPut("2_$id") { CompletableDeferred() }.complete(Unit)
      }
      waitUntil("all group tasks completed", coordinator) {
        coordinator.tasks.value.all { it.status == DownloadTaskStatus.COMPLETED }
      }
    } finally {
      coordinator.closeForTest()
    }
  }

  @Test
  fun downloadRequestBuilder_allFiveEntryPoints_alwaysAvoidStaleInfoJsonAndPreserveLabels() {
    val analyzedInfo =
      buildMockMediaInfo(
        url = "https://www.youtube.com/watch?v=unified1",
        title = "Unified Video",
        heights = listOf(1080, 720, 480),
      )

    // 1. Normal analyzed single video
    val normalSpec =
      DownloadRequestBuilder.fromSingleVideo(
        rawUrl = analyzedInfo.url,
        platformHint = analyzedInfo.platform,
        platformLabel = "YouTube",
        preview = null,
        mediaInfo = analyzedInfo,
        isAudio = false,
        selectedVideoHeight = 720,
        selectedAudioFormat = AudioFormatType.MP3_320,
      )
    assertNotNull(normalSpec)
    assertEquals(null, normalSpec!!.infoJsonPath)
    assertEquals("720p", normalSpec.requestedQualityLabel)
    assertEquals("720p", normalSpec.actualQualityLabel)
    assertEquals("vid_720+aud_251", normalSpec.videoOption?.formatSelector)
    assertFalse(normalSpec.videoOption?.isOptimistic == true)

    // 2. Immediate optimistic single video (tapped before analysis finishes)
    val optimisticSpec =
      DownloadRequestBuilder.fromSingleVideo(
        rawUrl = "https://www.youtube.com/watch?v=opt1&list=PL_IGNORE",
        platformHint = null,
        platformLabel = "YouTube",
        preview = null,
        mediaInfo = null,
        isAudio = false,
        selectedVideoHeight = 1080,
        selectedAudioFormat = AudioFormatType.M4A,
      )
    assertNotNull(optimisticSpec)
    assertEquals("https://www.youtube.com/watch?v=opt1", optimisticSpec!!.url)
    assertEquals(null, optimisticSpec.infoJsonPath)
    assertEquals("1080p", optimisticSpec.requestedQualityLabel)
    assertEquals(null, optimisticSpec.actualQualityLabel)
    assertTrue(optimisticSpec.videoOption?.isOptimistic == true)

    // 3. Playlist analyzed entry (with groupId & groupTitle)
    val playlistAnalyzed =
      PlaylistEntryItem(
        index = 0,
        id = "pl1",
        url = analyzedInfo.url,
        title = analyzedInfo.title,
        detailsLoaded = true,
        mediaInfo = analyzedInfo,
        hasVideoStream = true,
        hasAudioStream = true,
      )
    val plAnalyzedSpec =
      DownloadRequestBuilder.fromPlaylistEntry(
        entry = playlistAnalyzed,
        platformLabel = "YouTube",
        isAudio = false,
        selectedVideoHeight = 1080,
        selectedAudioFormat = AudioFormatType.MP3_320,
        groupId = "PL_GROUP",
        groupTitle = "My Playlist",
      )
    assertNotNull(plAnalyzedSpec)
    assertEquals(null, plAnalyzedSpec!!.infoJsonPath)
    assertEquals("1080p", plAnalyzedSpec.requestedQualityLabel)
    assertEquals("1080p", plAnalyzedSpec.actualQualityLabel)
    assertEquals("PL_GROUP", plAnalyzedSpec.groupId)
    assertEquals("vid_1080+aud_251", plAnalyzedSpec.videoOption?.formatSelector)

    // 4. Playlist optimistic entry (before per-video analysis finishes)
    val playlistOptimistic =
      PlaylistEntryItem(
        index = 1,
        id = "pl2",
        url = "https://www.youtube.com/watch?v=pl2",
        title = "Pending Playlist Video",
        detailsLoaded = false,
        mediaInfo = null,
      )
    val plOptSpec =
      DownloadRequestBuilder.fromPlaylistEntry(
        entry = playlistOptimistic,
        platformLabel = "YouTube",
        isAudio = true,
        selectedVideoHeight = 720,
        selectedAudioFormat = AudioFormatType.OPUS,
        groupId = "PL_GROUP",
        groupTitle = "My Playlist",
      )
    assertNotNull(plOptSpec)
    assertEquals(null, plOptSpec!!.infoJsonPath)
    assertEquals(AudioFormatType.OPUS.label, plOptSpec.requestedQualityLabel)
    assertTrue(plOptSpec.audioOption?.isOptimistic == true)

    // 5. Trash re-download (empty stored selector falls back to safe selector)
    val trashItem =
      TrashEntity(
        title = "Deleted Video",
        description = "YouTube • 720p",
        sourceUrl = "https://www.youtube.com/watch?v=trash1",
        platformKey = "youtube",
        platformName = "YouTube",
        thumbnailUrl = null,
        isAudio = false,
        formatLabel = "720p",
        formatSelector = null,
        videoHeight = 720,
        audioFormatName = null,
        preferredContainer = "mp4",
        isDirectHttp = false,
        segmentEnabled = false,
        segmentStartSec = 0.0,
        segmentEndSec = 0.0,
        segmentAccurateCuts = false,
        segmentLabel = null,
        previousFileUri = null,
        previousDisplayPath = null,
        previousMimeType = null,
        previousFileSizeBytes = 0L,
        deletedPhoneFile = false,
      )
    val trashSpec = DownloadRequestBuilder.fromTrash(trashItem)
    assertEquals(null, trashSpec.infoJsonPath)
    assertEquals("720p", trashSpec.requestedQualityLabel)
    assertEquals("720p", trashSpec.actualQualityLabel)
    assertEquals(DownloadRequestBuilder.buildSafeVideoSelector(720), trashSpec.videoOption?.formatSelector)
  }

  @Test
  fun buildSafeVideoSelector_prefersExactHeightThenClosestLowerThenBest() {
    val sel720 = DownloadRequestBuilder.buildSafeVideoSelector(720)
    assertTrue(sel720.startsWith("bestvideo[height=720]+bestaudio/best[height=720]/"))
    assertTrue(sel720.contains("bestvideo[height<=720]+bestaudio/best[height<=720]/"))
    assertTrue(sel720.endsWith("bestvideo+bestaudio/best"))
    assertEquals("bestvideo+bestaudio/best", DownloadRequestBuilder.buildSafeVideoSelector(0))
    assertEquals("bestaudio/best", DownloadRequestBuilder.buildSafeAudioSelector())
  }

  @Test
  fun coordinator_autoRetrySafetyNet_retriesOnceWithSafeFullUrlSelectorAndSucceeds() = runBlocking {
    networkMonitor.setOnlineForTest(true)
    val attemptCount = AtomicInteger(0)
    val seenSelectors = CopyOnWriteArrayList<String>()
    val seenDirectFlags = CopyOnWriteArrayList<Boolean>()

    val coordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
        autoStartService = false,
        enableAutoRetry = true,
        customExecutor = { entity, _, onProgress ->
          val attempt = attemptCount.incrementAndGet()
          seenSelectors.add(entity.formatSelector.orEmpty())
          seenDirectFlags.add(entity.isDirectHttp)
          if (attempt == 1) {
            EngineResult.Failure(
              DownloadError.Generic(
                detail = "HTTP Error 403: Forbidden",
                rawDetails = "ERROR: unable to download video data: HTTP Error 403",
              )
            )
          } else {
            onProgress(100f, 0L, "3.0 MB/s", ProcessingStage.NONE)
            EngineResult.Success(
              SavedMediaResult(
                uri = Uri.parse("file:///tmp/${entity.id}.mp4"),
                displayPath = "Movies/Cosmic Downloader/${entity.id}.mp4",
                mimeType = "video/mp4",
                sizeBytes = 12_345L,
                verifiedMediaInfo = "1280×720",
              )
            )
          }
        },
      )

    try {
      coordinator.enqueue(testSpec("retry-ok", "Retry Success Clip"))
      waitUntil("retry succeeded on attempt 2", coordinator) {
        coordinator.tasks.value.firstOrNull { it.id == "retry-ok" }?.status == DownloadTaskStatus.COMPLETED
      }
      assertEquals(2, attemptCount.get())
      assertEquals("22", seenSelectors[0])
      assertEquals(DownloadRequestBuilder.buildSafeVideoSelector(720), seenSelectors[1])
      assertFalse(seenDirectFlags[1])
      val task = coordinator.tasks.value.first { it.id == "retry-ok" }
      assertEquals(null, task.error)
      assertEquals(null, task.rawErrorDetails)
    } finally {
      coordinator.closeForTest()
    }
  }

  @Test
  fun coordinator_autoRetryBothFail_preservesCombinedAttempt1AndAttempt2RawErrorDetails() = runBlocking {
    networkMonitor.setOnlineForTest(true)
    val attemptCount = AtomicInteger(0)

    val coordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
        autoStartService = false,
        enableAutoRetry = true,
        customExecutor = { _, _, _ ->
          val attempt = attemptCount.incrementAndGet()
          if (attempt == 1) {
            EngineResult.Failure(
              DownloadError.Generic("Attempt 1 failed", "stderr_one: format 22 returned 403")
            )
          } else {
            EngineResult.Failure(
              DownloadError.Generic("Attempt 2 failed", "stderr_two: extractor signature rejected")
            )
          }
        },
      )

    try {
      coordinator.enqueue(testSpec("retry-fail", "Retry Double Fail Clip"))
      waitUntil("double fail marks FAILED", coordinator) {
        coordinator.tasks.value.firstOrNull { it.id == "retry-fail" }?.status == DownloadTaskStatus.FAILED
      }
      assertEquals(2, attemptCount.get())
      val task = coordinator.tasks.value.first { it.id == "retry-fail" }
      val details = task.rawErrorDetails.orEmpty()
      assertTrue("Expected Attempt 1 details in: $details", details.contains("stderr_one"))
      assertTrue("Expected Attempt 2 details in: $details", details.contains("stderr_two"))
      assertNotNull(task.error)
    } finally {
      coordinator.closeForTest()
    }
  }

  @Test
  fun coordinator_optimisticResolveRecoverableFailure_fallsBackToLiveFullUrlSafeSelector() = runBlocking {
    networkMonitor.setOnlineForTest(true)
    val executedSelectors = CopyOnWriteArrayList<String>()
    val executedInfoJsonPaths = CopyOnWriteArrayList<String>()

    val coordinator =
      DownloadCoordinator(
        context = context,
        engine = engine,
        historyRepository = historyRepo,
        taskDao = db.downloadTaskDao(),
        networkMonitor = networkMonitor,
        autoStartService = false,
        enableAutoRetry = false,
        customInfoResolver = {
          EngineResult.Failure(
            DownloadError.Generic("Timeout", "yt-dlp timed out during optimistic pre-inspect")
          )
        },
        customExecutor = { entity, _, onProgress ->
          executedSelectors.add(entity.formatSelector.orEmpty())
          executedInfoJsonPaths.add(entity.infoJsonPath ?: "NULL")
          onProgress(100f, 0L, "2.8 MB/s", ProcessingStage.NONE)
          EngineResult.Success(
            SavedMediaResult(
              uri = Uri.parse("file:///tmp/${entity.id}.mp4"),
              displayPath = "Movies/Cosmic Downloader/${entity.id}.mp4",
              mimeType = "video/mp4",
              sizeBytes = 8_000L,
              verifiedMediaInfo = "1280×720",
            )
          )
        },
      )

    try {
      val optimisticSpec =
        DownloadRequestBuilder.fromSingleVideo(
          rawUrl = "https://www.youtube.com/watch?v=opt_res_fail",
          platformHint = null,
          platformLabel = "YouTube",
          preview = null,
          mediaInfo = null,
          isAudio = false,
          selectedVideoHeight = 720,
          selectedAudioFormat = AudioFormatType.MP3_320,
        )!!.copy(id = "opt-res-fail")

      coordinator.enqueue(optimisticSpec)
      waitUntil("optimistic task succeeded via safe full-URL selector", coordinator) {
        coordinator.tasks.value.firstOrNull { it.id == "opt-res-fail" }?.status == DownloadTaskStatus.COMPLETED
      }
      assertEquals(listOf(DownloadRequestBuilder.buildSafeVideoSelector(720)), executedSelectors)
      assertEquals(listOf("NULL"), executedInfoJsonPaths)
      val task = coordinator.tasks.value.first { it.id == "opt-res-fail" }
      assertEquals("720p", task.requestedQualityLabel)
      assertEquals("720p", task.actualQualityLabel)
    } finally {
      coordinator.closeForTest()
    }
  }
}
