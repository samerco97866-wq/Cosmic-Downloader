package com.example

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.data.engine.NetworkMonitor
import com.example.data.engine.YtDlpEngine
import com.example.data.local.DownloadHistoryRepository
import com.example.data.local.MiqassDatabase
import com.example.data.local.PreferencesRepository
import com.example.data.security.EncryptedCookieStore
import com.example.service.DownloadCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

class AppContainer(context: Application) {
  val database = MiqassDatabase.getInstance(context)
  val historyRepository =
    DownloadHistoryRepository(
      context = context,
      dao = database.downloadHistoryDao(),
      trashDao = database.trashDao(),
    )
  val preferencesRepository = PreferencesRepository(context)
  val cookieStore = EncryptedCookieStore(context)
  val networkMonitor = NetworkMonitor(context)
  val ytDlpEngine = YtDlpEngine(context, cookieStore)
  val downloadCoordinator =
    DownloadCoordinator(
      context = context,
      engine = ytDlpEngine,
      historyRepository = historyRepository,
      taskDao = database.downloadTaskDao(),
      networkMonitor = networkMonitor,
      maxConcurrentFlow =
        preferencesRepository.preferences.map { it.maxConcurrentDownloads }.distinctUntilChanged(),
    )
}

class MiqassApp : Application(), ImageLoaderFactory {
  lateinit var container: AppContainer
    private set

  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  override fun onCreate() {
    super.onCreate()
    container = AppContainer(this)

    val currentLocales = AppCompatDelegate.getApplicationLocales()
    if (currentLocales.isEmpty) {
      AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("ar"))
    }

    // Warm-start yt-dlp FIRST so link inspection is ready immediately, then unpack FFmpeg/aria2c
    appScope.launch(Dispatchers.IO) {
      container.ytDlpEngine.ensureYtDlpInitialized()
      launch { container.ytDlpEngine.ensureMediaToolsInitialized() }
      val prefs = container.preferencesRepository.preferences.first()
      com.example.worker.EngineUpdateWorker.schedule(
        this@MiqassApp,
        enabled = prefs.autoUpdateEngine,
        wifiOnly = prefs.autoUpdateWifiOnly,
      )
    }
  }

  override fun newImageLoader(): ImageLoader {
    return ImageLoader.Builder(this)
      .memoryCache {
        MemoryCache.Builder(this)
          .maxSizePercent(0.20)
          .build()
      }
      .diskCache {
        DiskCache.Builder()
          .directory(File(cacheDir, "image_cache"))
          .maxSizeBytes(64L * 1024L * 1024L)
          .build()
      }
      .crossfade(false)
      .respectCacheHeaders(false)
      .build()
  }
}
