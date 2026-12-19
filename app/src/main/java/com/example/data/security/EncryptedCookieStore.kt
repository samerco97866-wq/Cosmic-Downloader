package com.example.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.webkit.CookieManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SavedCookieSummary(
  val platformKey: String,
  val cookieCount: Int,
)

/**
 * Encrypts and stores Netscape cookies.txt blobs locally using Android KeyStore AES-256-GCM.
 * Cookies never leave the device except when passed directly to yt-dlp for the matching site.
 */
class EncryptedCookieStore(private val context: Context) {
  private val keyAlias = "miqass_cookies_aes_gcm_v1"
  private val cookieDir = File(context.filesDir, "cookies_enc").apply { mkdirs() }

  private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val _summaries = MutableStateFlow<Map<String, Int>>(emptyMap())
  val summaries: StateFlow<Map<String, Int>> = _summaries.asStateFlow()

  init {
    ioScope.launch {
      refreshSummaries()
    }
  }

  private fun getOrCreateKey(): SecretKey {
    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (ks.getKey(keyAlias, null) as? SecretKey)?.let { return it }

    val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    val spec =
      KeyGenParameterSpec.Builder(
          keyAlias,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()
    keyGen.init(spec)
    return keyGen.generateKey()
  }

  private fun encrypt(plainText: String): ByteArray {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
    val iv = cipher.iv
    val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
    return byteArrayOf(iv.size.toByte()) + iv + encrypted
  }

  private fun decrypt(payload: ByteArray): String? {
    return try {
      if (payload.size < 2) return null
      val ivLen = payload[0].toInt() and 0xFF
      if (payload.size <= 1 + ivLen) return null
      val iv = payload.copyOfRange(1, 1 + ivLen)
      val cipherText = payload.copyOfRange(1 + ivLen, payload.size)
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
      String(cipher.doFinal(cipherText), Charsets.UTF_8)
    } catch (_: Exception) {
      null
    }
  }

  private fun sanitizeKey(platformKey: String): String =
    platformKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")

  fun refreshSummaries() {
    val map = mutableMapOf<String, Int>()
    cookieDir.listFiles()?.forEach { file ->
      if (file.extension == "enc") {
        val raw = decrypt(file.readBytes())
        if (!raw.isNullOrBlank()) {
          val count = raw.lines().count { it.isNotBlank() && !it.startsWith("#") }
          if (count > 0) {
            map[file.nameWithoutExtension] = count
          }
        }
      }
    }
    _summaries.value = map
  }

  suspend fun saveNetscapeCookies(platformKey: String, netscapeText: String): Int =
    withContext(Dispatchers.IO) {
      val normalized = normalizeNetscape(netscapeText)
      val count = normalized.lines().count { it.isNotBlank() && !it.startsWith("#") }
      if (count > 0) {
        val file = File(cookieDir, "${sanitizeKey(platformKey)}.enc")
        file.writeBytes(encrypt(normalized))
        refreshSummaries()
      }
      count
    }

  suspend fun captureFromWebView(platformKey: String, domains: List<String>): Int =
    withContext(Dispatchers.IO) {
      val cm = CookieManager.getInstance()
      cm.flush()
      val lines = mutableListOf("# Netscape HTTP Cookie File")
      val seen = mutableSetOf<String>()
      val expiry = (System.currentTimeMillis() / 1000L) + 365L * 24L * 3600L

      domains.forEach { domain ->
        val urls = listOf("https://$domain", "https://www.$domain", "https://m.$domain")
        urls.forEach { url ->
          val rawCookie = cm.getCookie(url) ?: return@forEach
          rawCookie.split(";").forEach { pair ->
            val trimmed = pair.trim()
            val eqIdx = trimmed.indexOf('=')
            if (eqIdx > 0) {
              val name = trimmed.substring(0, eqIdx).trim()
              val value = trimmed.substring(eqIdx + 1).trim()
              val cleanDomain = ".$domain"
              val uniqueId = "$cleanDomain|$name"
              if (name.isNotEmpty() && seen.add(uniqueId)) {
                lines.add("$cleanDomain\tTRUE\t/\tTRUE\t$expiry\t$name\t$value")
              }
            }
          }
        }
      }

      if (lines.size <= 1) return@withContext 0
      saveNetscapeCookies(platformKey, lines.joinToString("\n"))
    }

  suspend fun deleteCookies(platformKey: String) =
    withContext(Dispatchers.IO) {
      File(cookieDir, "${sanitizeKey(platformKey)}.enc").delete()
      refreshSummaries()
    }

  suspend fun deleteAllCookies() =
    withContext(Dispatchers.IO) {
      cookieDir.listFiles()?.forEach { it.delete() }
      CookieManager.getInstance().removeAllCookies(null)
      CookieManager.getInstance().flush()
      refreshSummaries()
    }

  /**
   * Writes a temporary decrypted cookies file for a single yt-dlp invocation.
   * Caller MUST delete the returned file in a `finally` block.
   */
  suspend fun createTempCookieFile(platformKey: String): File? =
    withContext(Dispatchers.IO) {
      val encFile = File(cookieDir, "${sanitizeKey(platformKey)}.enc")
      if (!encFile.exists()) return@withContext null
      val plain = decrypt(encFile.readBytes()) ?: return@withContext null
      if (plain.isBlank()) return@withContext null
      val temp = File.createTempFile("ck_", ".txt", context.cacheDir)
      temp.writeText(plain, Charsets.UTF_8)
      temp
    }

  private fun normalizeNetscape(input: String): String {
    val body =
      input
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
    return if (body.isEmpty()) ""
    else "# Netscape HTTP Cookie File\n" + body.joinToString("\n")
  }
}
