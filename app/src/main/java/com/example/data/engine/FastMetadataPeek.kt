package com.example.data.engine

import com.example.domain.model.DetectedPlatform
import com.example.domain.model.MediaPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Fetches lightweight title + thumbnail metadata in ~200-450ms via oEmbed or
 * HTML OpenGraph <head> tags so the UI can show cover art and title immediately
 * while yt-dlp extracts full formats and sizes in parallel.
 */
object FastMetadataPeek {

  suspend fun fetchPreview(url: String, platform: DetectedPlatform): MediaPreview? =
    withContext(Dispatchers.IO) {
      val startedAt = System.currentTimeMillis()
      val oembedUrl = buildOEmbedUrl(url, platform)
      if (oembedUrl != null) {
        fetchOEmbed(oembedUrl, url, platform, startedAt)?.let { return@withContext it }
      }
      fetchOpenGraph(url, platform, startedAt)
    }

  private fun buildOEmbedUrl(url: String, platform: DetectedPlatform): String? {
    val encoded = URLEncoder.encode(url, "UTF-8")
    return when (platform.key) {
      "youtube" -> "https://www.youtube.com/oembed?url=$encoded&format=json"
      "tiktok" -> "https://www.tiktok.com/oembed?url=$encoded"
      "vimeo" -> "https://vimeo.com/api/oembed.json?url=$encoded"
      "soundcloud" -> "https://soundcloud.com/oembed?url=$encoded&format=json"
      "reddit" -> "https://www.reddit.com/oembed?url=$encoded"
      else -> null
    }
  }

  private fun fetchOEmbed(
    endpoint: String,
    sourceUrl: String,
    platform: DetectedPlatform,
    startedAt: Long,
  ): MediaPreview? {
    return try {
      val conn =
        (URL(endpoint).openConnection() as HttpURLConnection).apply {
          connectTimeout = 1200
          readTimeout = 1500
          setRequestProperty("User-Agent", "Mozilla/5.0 (Android 14) AppleWebKit/537.36")
        }
      if (conn.responseCode !in 200..299) return null
      val body = conn.inputStream.bufferedReader().use { it.readText() }
      conn.disconnect()
      val json = JSONObject(body)
      val title = json.optString("title").takeIf { it.isNotBlank() } ?: return null
      val thumb = json.optString("thumbnail_url").takeIf { it.startsWith("http") }
      val author = json.optString("author_name").takeIf { it.isNotBlank() }
      MediaPreview(
        url = sourceUrl,
        title = title,
        uploader = author,
        thumbnailUrl = thumb,
        platform = platform,
        previewElapsedMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L),
      )
    } catch (_: Exception) {
      null
    }
  }

  private fun fetchOpenGraph(
    sourceUrl: String,
    platform: DetectedPlatform,
    startedAt: Long,
  ): MediaPreview? {
    return try {
      val conn =
        (URL(sourceUrl).openConnection() as HttpURLConnection).apply {
          connectTimeout = 1200
          readTimeout = 1500
          instanceFollowRedirects = true
          setRequestProperty(
            "User-Agent",
            platform.customUserAgent
              ?: "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36",
          )
        }
      if (conn.responseCode !in 200..399) return null
      // Read only first 32KB (<head>) to keep mobile data usage minimal
      val buffer = CharArray(32 * 1024)
      val reader = conn.inputStream.bufferedReader()
      val read = reader.read(buffer, 0, buffer.size)
      reader.close()
      conn.disconnect()
      if (read <= 0) return null

      val html = String(buffer, 0, read)
      parseOpenGraphHtml(html, sourceUrl, platform, startedAt)
    } catch (_: Exception) {
      null
    }
  }

  internal fun parseOpenGraphHtml(
    html: String,
    sourceUrl: String,
    platform: DetectedPlatform,
    startedAt: Long,
  ): MediaPreview? {
    val title =
      extractMetaContent(html, "og:title")
        ?: extractMetaContent(html, "twitter:title")
        ?: extractHtmlTitle(html)
        ?: return null
    val thumb =
      extractMetaContent(html, "og:image")
        ?: extractMetaContent(html, "twitter:image")
    val author = extractMetaContent(html, "author")
    return MediaPreview(
      url = sourceUrl,
      title = decodeHtmlEntities(title),
      uploader = author?.let(::decodeHtmlEntities),
      thumbnailUrl = thumb?.takeIf { it.startsWith("http") },
      platform = platform,
      previewElapsedMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L),
    )
  }

  private fun extractMetaContent(html: String, propertyName: String): String? {
    val p1 =
      Regex(
        """<meta[^>]+(?:property|name)=["']${Regex.escape(propertyName)}["'][^>]+content=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
      )
    p1.find(html)?.groupValues?.getOrNull(1)?.let { return it }
    val p2 =
      Regex(
        """<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']${Regex.escape(propertyName)}["']""",
        RegexOption.IGNORE_CASE,
      )
    return p2.find(html)?.groupValues?.getOrNull(1)
  }

  private fun extractHtmlTitle(html: String): String? {
    val regex = Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE)
    return regex.find(html)?.groupValues?.getOrNull(1)?.trim()
  }

  private fun decodeHtmlEntities(text: String): String =
    text
      .replace("&amp;", "&")
      .replace("&quot;", "\"")
      .replace("&#39;", "'")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .trim()
}
