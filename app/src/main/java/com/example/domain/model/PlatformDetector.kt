package com.example.domain.model

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.example.R
import java.net.URI

/**
 * Extensible platform registry. Adding a new site only requires adding an entry
 * to [PlatformRegistry.entries] — download and UI logic stay untouched.
 */
@Immutable
data class PlatformSpec(
  val key: String,
  @StringRes val nameRes: Int,
  val shortTag: String,
  val accentColor: Color,
  val hostPatterns: List<String>,
  val loginUrl: String? = null,
  val cookieDomains: List<String> = emptyList(),
  val customReferer: String? = null,
  val customUserAgent: String? = null,
)

@Immutable
sealed interface DetectedPlatform {
  val key: String
  val shortTag: String
  val accentColor: Color
  val customReferer: String?
  val customUserAgent: String?
  val cookieDomains: List<String>

  data class Known(val spec: PlatformSpec) : DetectedPlatform {
    override val key: String get() = spec.key
    override val shortTag: String get() = spec.shortTag
    override val accentColor: Color get() = spec.accentColor
    override val customReferer: String? get() = spec.customReferer
    override val customUserAgent: String? get() = spec.customUserAgent
    override val cookieDomains: List<String> get() = spec.cookieDomains
  }

  data class Other(val domain: String) : DetectedPlatform {
    override val key: String get() = "other:$domain"
    override val shortTag: String get() = domain.take(3).uppercase()
    override val accentColor: Color get() = Color(0xFFFF9F1C)
    override val customReferer: String? get() = null
    override val customUserAgent: String? get() = null
    override val cookieDomains: List<String> get() = listOf(domain)
  }
}

object PlatformRegistry {
  private const val MOBILE_CHROME_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

  val entries: List<PlatformSpec> =
    listOf(
      PlatformSpec(
        key = "youtube",
        nameRes = R.string.platform_youtube,
        shortTag = "YT",
        accentColor = Color(0xFFFF3D00),
        hostPatterns = listOf("youtube.com", "youtu.be", "youtube-nocookie.com", "music.youtube.com"),
        loginUrl = "https://accounts.google.com/ServiceLogin?service=youtube",
        cookieDomains = listOf("youtube.com", "google.com"),
      ),
      PlatformSpec(
        key = "tiktok",
        nameRes = R.string.platform_tiktok,
        shortTag = "TT",
        accentColor = Color(0xFFFF0050),
        hostPatterns = listOf("tiktok.com", "vm.tiktok.com", "vt.tiktok.com"),
        loginUrl = "https://www.tiktok.com/login",
        cookieDomains = listOf("tiktok.com"),
        customReferer = "https://www.tiktok.com/",
        customUserAgent = MOBILE_CHROME_UA,
      ),
      PlatformSpec(
        key = "facebook",
        nameRes = R.string.platform_facebook,
        shortTag = "FB",
        accentColor = Color(0xFF00A8E8),
        hostPatterns = listOf("facebook.com", "fb.watch", "fb.com", "m.facebook.com"),
        loginUrl = "https://m.facebook.com/login/",
        cookieDomains = listOf("facebook.com"),
        customReferer = "https://www.facebook.com/",
        customUserAgent = MOBILE_CHROME_UA,
      ),
      PlatformSpec(
        key = "instagram",
        nameRes = R.string.platform_instagram,
        shortTag = "IG",
        accentColor = Color(0xFFE11D74),
        hostPatterns = listOf("instagram.com", "instagr.am"),
        loginUrl = "https://www.instagram.com/accounts/login/",
        cookieDomains = listOf("instagram.com"),
        customReferer = "https://www.instagram.com/",
        customUserAgent = MOBILE_CHROME_UA,
      ),
      PlatformSpec(
        key = "x",
        nameRes = R.string.platform_x,
        shortTag = "X",
        accentColor = Color(0xFF1E293B),
        hostPatterns = listOf("x.com", "twitter.com", "t.co", "mobile.twitter.com"),
        loginUrl = "https://x.com/i/flow/login",
        cookieDomains = listOf("x.com", "twitter.com"),
        customReferer = "https://x.com/",
        customUserAgent = MOBILE_CHROME_UA,
      ),
      PlatformSpec(
        key = "reddit",
        nameRes = R.string.platform_reddit,
        shortTag = "RD",
        accentColor = Color(0xFFFF4500),
        hostPatterns = listOf("reddit.com", "redd.it", "v.redd.it"),
        cookieDomains = listOf("reddit.com"),
      ),
      PlatformSpec(
        key = "vimeo",
        nameRes = R.string.platform_vimeo,
        shortTag = "VM",
        accentColor = Color(0xFF00ADEF),
        hostPatterns = listOf("vimeo.com", "player.vimeo.com"),
        cookieDomains = listOf("vimeo.com"),
      ),
      PlatformSpec(
        key = "dailymotion",
        nameRes = R.string.platform_dailymotion,
        shortTag = "DM",
        accentColor = Color(0xFF0066DC),
        hostPatterns = listOf("dailymotion.com", "dai.ly"),
      ),
      PlatformSpec(
        key = "twitch",
        nameRes = R.string.platform_twitch,
        shortTag = "TW",
        accentColor = Color(0xFF9146FF),
        hostPatterns = listOf("twitch.tv", "clips.twitch.tv"),
      ),
      PlatformSpec(
        key = "pinterest",
        nameRes = R.string.platform_pinterest,
        shortTag = "PIN",
        accentColor = Color(0xFFE60023),
        hostPatterns = listOf("pinterest.com", "pin.it"),
      ),
      PlatformSpec(
        key = "snapchat",
        nameRes = R.string.platform_snapchat,
        shortTag = "SC",
        accentColor = Color(0xFFE6C200),
        hostPatterns = listOf("snapchat.com", "story.snapchat.com"),
      ),
      PlatformSpec(
        key = "linkedin",
        nameRes = R.string.platform_linkedin,
        shortTag = "IN",
        accentColor = Color(0xFF0A66C2),
        hostPatterns = listOf("linkedin.com", "lnkd.in"),
      ),
      PlatformSpec(
        key = "threads",
        nameRes = R.string.platform_threads,
        shortTag = "TH",
        accentColor = Color(0xFF2B2D42),
        hostPatterns = listOf("threads.net", "threads.com"),
        customUserAgent = MOBILE_CHROME_UA,
      ),
      PlatformSpec(
        key = "likee",
        nameRes = R.string.platform_likee,
        shortTag = "LK",
        accentColor = Color(0xFFFF2E93),
        hostPatterns = listOf("likee.video", "l.likee.video", "like.video"),
      ),
      PlatformSpec(
        key = "bilibili",
        nameRes = R.string.platform_bilibili,
        shortTag = "BL",
        accentColor = Color(0xFF00A1D6),
        hostPatterns = listOf("bilibili.com", "b23.tv"),
        customReferer = "https://www.bilibili.com/",
      ),
      PlatformSpec(
        key = "vk",
        nameRes = R.string.platform_vk,
        shortTag = "VK",
        accentColor = Color(0xFF0077FF),
        hostPatterns = listOf("vk.com", "vkvideo.ru"),
      ),
      PlatformSpec(
        key = "rumble",
        nameRes = R.string.platform_rumble,
        shortTag = "RM",
        accentColor = Color(0xFF85C742),
        hostPatterns = listOf("rumble.com"),
      ),
      PlatformSpec(
        key = "soundcloud",
        nameRes = R.string.platform_soundcloud,
        shortTag = "SC",
        accentColor = Color(0xFFFF5500),
        hostPatterns = listOf("soundcloud.com", "on.soundcloud.com"),
      ),
      PlatformSpec(
        key = "telegram",
        nameRes = R.string.platform_telegram,
        shortTag = "TG",
        accentColor = Color(0xFF0088CC),
        hostPatterns = listOf("t.me", "telegram.me"),
      ),
    )

  val loginPlatforms: List<PlatformSpec>
    get() = entries.filter { it.loginUrl != null }

  fun detect(url: String): DetectedPlatform {
    val host = extractHost(url) ?: return DetectedPlatform.Other("web")
    val match =
      entries.firstOrNull { spec ->
        spec.hostPatterns.any { pattern ->
          host == pattern || host.endsWith(".$pattern")
        }
      }
    return if (match != null) DetectedPlatform.Known(match) else DetectedPlatform.Other(host)
  }

  fun findByKey(key: String): PlatformSpec? = entries.firstOrNull { it.key == key }

  fun extractHost(rawUrl: String): String? {
    return try {
      val uri = URI(rawUrl.trim())
      uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.")
    } catch (_: Exception) {
      null
    }
  }

  private val URL_REGEX = Regex("""https?://[^\s<>"'\])]+""", RegexOption.IGNORE_CASE)

  fun extractFirstUrl(text: String?): String? {
    if (text.isNullOrBlank()) return null
    val match = URL_REGEX.find(text.trim())?.value ?: return null
    return match.trimEnd('.', ',', ';', '!', '?', ')')
  }

  /**
   * Classifies a URL as a single video, a video inside a playlist (eligible for the
   * "This video only / Whole playlist" switch), or a full playlist/channel/album/mix.
   */
  fun detectPlaylistKind(rawUrl: String?): PlaylistUrlKind {
    if (rawUrl.isNullOrBlank()) return PlaylistUrlKind.SINGLE_VIDEO
    val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return PlaylistUrlKind.SINGLE_VIDEO
    val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return PlaylistUrlKind.SINGLE_VIDEO
    val path = uri.path.orEmpty().lowercase()
    val query = uri.rawQuery.orEmpty()
    val params =
      query
        .split("&")
        .mapNotNull { part ->
          val idx = part.indexOf('=')
          if (idx <= 0) null
          else part.substring(0, idx).lowercase() to part.substring(idx + 1)
        }
        .toMap()

    val hasListParam = !params["list"].isNullOrBlank()
    val hasVideoParam = !params["v"].isNullOrBlank() || path.contains("/shorts/") || host == "youtu.be"

    if (host.contains("youtube") || host == "youtu.be") {
      return when {
        path.startsWith("/playlist") -> PlaylistUrlKind.PLAYLIST_OR_COLLECTION
        hasListParam && hasVideoParam -> PlaylistUrlKind.VIDEO_IN_PLAYLIST
        hasListParam -> PlaylistUrlKind.PLAYLIST_OR_COLLECTION
        path.startsWith("/@") ||
          path.startsWith("/channel/") ||
          path.startsWith("/c/") ||
          path.startsWith("/user/") ||
          path.startsWith("/browse/") -> PlaylistUrlKind.PLAYLIST_OR_COLLECTION
        else -> PlaylistUrlKind.SINGLE_VIDEO
      }
    }

    if (host.contains("soundcloud.com") && path.contains("/sets/")) {
      return PlaylistUrlKind.PLAYLIST_OR_COLLECTION
    }
    if (host.contains("bandcamp.com") && path.contains("/album/")) {
      return PlaylistUrlKind.PLAYLIST_OR_COLLECTION
    }
    if (host.contains("vimeo.com") &&
      (path.contains("/showcase/") || path.contains("/channels/") || path.contains("/album/"))
    ) {
      return PlaylistUrlKind.PLAYLIST_OR_COLLECTION
    }
    if (host.contains("bilibili.com") &&
      (path.contains("/medialist/") || path.contains("/channel/") || host.startsWith("space."))
    ) {
      return PlaylistUrlKind.PLAYLIST_OR_COLLECTION
    }

    return when {
      hasListParam && hasVideoParam -> PlaylistUrlKind.VIDEO_IN_PLAYLIST
      hasListParam -> PlaylistUrlKind.PLAYLIST_OR_COLLECTION
      path.contains("/playlist") || path.contains("/album/") || path.contains("/sets/") ->
        PlaylistUrlKind.PLAYLIST_OR_COLLECTION
      else -> PlaylistUrlKind.SINGLE_VIDEO
    }
  }

  fun isAutoGeneratedMix(rawUrl: String): Boolean {
    val query = runCatching { URI(rawUrl.trim()).rawQuery.orEmpty() }.getOrDefault("")
    val listId =
      query
        .split("&")
        .firstOrNull { it.startsWith("list=", ignoreCase = true) }
        ?.substringAfter("=")
        .orEmpty()
    return listId.startsWith("RD") || listId.startsWith("UL")
  }

  fun stripPlaylistParam(rawUrl: String): String {
    return try {
      val uri = URI(rawUrl.trim())
      val query = uri.rawQuery ?: return rawUrl
      val filtered =
        query
          .split("&")
          .filterNot {
            it.startsWith("list=", ignoreCase = true) ||
              it.startsWith("index=", ignoreCase = true) ||
              it.startsWith("start_radio=", ignoreCase = true)
          }
          .joinToString("&")
      val reconstructed =
        URI(
          uri.scheme,
          uri.authority,
          uri.path,
          filtered.ifBlank { null },
          uri.fragment,
        )
      reconstructed.toString()
    } catch (_: Exception) {
      rawUrl
    }
  }

  fun extractPlaylistUrl(rawUrl: String): String {
    return try {
      val uri = URI(rawUrl.trim())
      val host = uri.host?.lowercase().orEmpty()
      val listId =
        uri.rawQuery
          ?.split("&")
          ?.firstOrNull { it.startsWith("list=", ignoreCase = true) }
          ?.substringAfter("=")
          ?.takeIf { it.isNotBlank() }
      if ((host.contains("youtube") || host == "youtu.be") && listId != null) {
        val baseHost = if (host.contains("music.youtube")) "https://music.youtube.com" else "https://www.youtube.com"
        "$baseHost/playlist?list=$listId"
      } else {
        rawUrl
      }
    } catch (_: Exception) {
      rawUrl
    }
  }
}
