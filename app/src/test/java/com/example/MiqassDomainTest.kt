package com.example

import com.example.domain.model.DetectedPlatform
import com.example.domain.model.DownloadError
import com.example.domain.model.MediaFormatUtils
import com.example.domain.model.PlatformRegistry
import com.example.domain.model.TimeSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiqassDomainTest {
  @Test
  fun extractFirstUrl_handlesNoisyShareText() {
    val raw = "شاهد هذا الفيديو الرائع! https://vm.tiktok.com/ZM6abc123/ #trending"
    assertEquals("https://vm.tiktok.com/ZM6abc123/", PlatformRegistry.extractFirstUrl(raw))
    assertNull(PlatformRegistry.extractFirstUrl("no link here"))
  }

  @Test
  fun detectPlatform_identifiesMainGlobalAndOtherSites() {
    val yt = PlatformRegistry.detect("https://youtu.be/dQw4w9WgXcQ")
    assertTrue(yt is DetectedPlatform.Known && yt.key == "youtube")

    val x = PlatformRegistry.detect("https://x.com/user/status/123456")
    assertTrue(x is DetectedPlatform.Known && x.key == "x")

    val sc = PlatformRegistry.detect("https://soundcloud.com/artist/track")
    assertTrue(sc is DetectedPlatform.Known && sc.key == "soundcloud")

    val other = PlatformRegistry.detect("https://streamable.com/abc123")
    assertTrue(other is DetectedPlatform.Other && other.domain == "streamable.com")
  }

  @Test
  fun parseTimeInput_supportsSecondsMmSsAndHhMmSs() {
    assertEquals(45.0, MediaFormatUtils.parseTimeInput("45")!!, 0.001)
    assertEquals(90.5, MediaFormatUtils.parseTimeInput("01:30.5")!!, 0.001)
    assertEquals(4350.0, MediaFormatUtils.parseTimeInput("1:12:30")!!, 0.001)
    assertNull(MediaFormatUtils.parseTimeInput("1:75:00"))
    assertNull(MediaFormatUtils.parseTimeInput("abc"))
  }

  @Test
  fun timeSegment_scalesEstimatedBytesProportionally() {
    val segment = TimeSegment(enabled = true, startSeconds = 30.0, endSeconds = 60.0)
    val scaled = segment.estimateBytes(totalBytes = 10_000_000L, totalDurationSeconds = 120.0)
    assertEquals(2_500_000L, scaled)
  }

  @Test
  fun downloadError_preservesFullRawDetails() {
    val rawTrace = "ERROR: [youtube] xyz: Sign in to confirm you're not a bot\nstderr line 2"
    val err = DownloadError.LoginRequired(rawTrace)
    assertEquals(rawTrace, err.rawDetails)
    val generic = DownloadError.Generic("HTTP Error 403", rawTrace)
    assertEquals("HTTP Error 403", generic.detail)
    assertEquals(rawTrace, generic.rawDetails)
  }
}
