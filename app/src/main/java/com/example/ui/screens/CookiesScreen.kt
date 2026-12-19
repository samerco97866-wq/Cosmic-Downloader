package com.example.ui.screens

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.PlatformRegistry
import com.example.domain.model.PlatformSpec
import com.example.ui.components.Floating3DCard
import com.example.ui.components.Tactile3DButton
import com.example.ui.components.Tactile3DChip
import com.example.ui.components.Tactile3DIconButton
import com.example.ui.theme.MiqassThemeExtras
import com.example.ui.viewmodel.MainViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CookiesScreen(
  viewModel: MainViewModel,
  modifier: Modifier = Modifier,
) {
  val summaries by viewModel.cookieSummaries.collectAsStateWithLifecycle()
  val loginPlatforms = remember { PlatformRegistry.loginPlatforms }
  var selectedPlatform by remember { mutableStateOf(loginPlatforms.first()) }
  var webViewPlatform by remember { mutableStateOf<PlatformSpec?>(null) }
  var manualCookieText by remember { mutableStateOf("") }
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val ext = MiqassThemeExtras.colors

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
      modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      item(key = "cookies_header", contentType = "header") {
        Text(
          text = stringResource(R.string.cookies_title),
          style = MaterialTheme.typography.headlineMedium,
          color = MaterialTheme.colorScheme.onBackground,
        )
      }

      // Encryption & Usage Explanation
      item(key = "cookies_explain", contentType = "card") {
        Floating3DCard(
          containerColor = MaterialTheme.colorScheme.secondaryContainer,
          edgeColor = ext.secondaryEdge,
          depth = 4.dp,
          enableTilt = false,
        ) {
          Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
          ) {
            Icon(
              imageVector = Icons.Rounded.Security,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.secondary,
            )
            Text(
              text = stringResource(R.string.cookies_explain),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
          }
        }
      }

      // Platform Browser Sign-In Card
      item(key = "cookies_signin", contentType = "card") {
        Floating3DCard(depth = 5.dp, enableTilt = false) {
          Text(
            text = stringResource(R.string.cookies_signin_title),
            style = MaterialTheme.typography.titleMedium,
          )
          Spacer(Modifier.height(10.dp))

          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            loginPlatforms.forEach { spec ->
              val count = summaries[spec.key] ?: 0
              Tactile3DChip(
                selected = selectedPlatform.key == spec.key,
                onClick = { selectedPlatform = spec },
                label = stringResource(spec.nameRes),
                subLabel =
                  if (count > 0) stringResource(R.string.cookies_saved_badge, count)
                  else stringResource(R.string.cookies_none_badge),
                selectedColor = spec.accentColor,
              )
            }
          }

          Spacer(Modifier.height(14.dp))

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Tactile3DButton(
              onClick = { webViewPlatform = selectedPlatform },
              modifier = Modifier.weight(1f),
            ) {
              Icon(Icons.AutoMirrored.Rounded.Login, contentDescription = null)
              Spacer(Modifier.width(8.dp))
              Text(
                text = stringResource(selectedPlatform.nameRes),
                style = MaterialTheme.typography.labelLarge,
              )
            }
            if ((summaries[selectedPlatform.key] ?: 0) > 0) {
              Tactile3DIconButton(
                onClick = { viewModel.deletePlatformCookies(selectedPlatform.key) },
                icon = Icons.Rounded.Delete,
                contentDescription = stringResource(R.string.cookies_delete_btn),
                iconTint = MaterialTheme.colorScheme.error,
              )
            }
          }
        }
      }

      // Manual Netscape cookies.txt Paste Fallback
      item(key = "cookies_manual", contentType = "card") {
        Floating3DCard(depth = 5.dp, enableTilt = false) {
          Text(
            text = stringResource(R.string.cookies_manual_title),
            style = MaterialTheme.typography.titleMedium,
          )
          Spacer(Modifier.height(8.dp))
          OutlinedTextField(
            value = manualCookieText,
            onValueChange = { manualCookieText = it },
            placeholder = { Text(stringResource(R.string.cookies_manual_hint)) },
            minLines = 3,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
          )
          Spacer(Modifier.height(10.dp))
          val platformName = stringResource(selectedPlatform.nameRes)
          val emptyToast = stringResource(R.string.cookies_empty_toast)
          Tactile3DButton(
            onClick = {
              scope.launch {
                val count = viewModel.saveManualCookies(selectedPlatform.key, manualCookieText)
                if (count > 0) {
                  manualCookieText = ""
                  Toast.makeText(
                    context,
                    context.getString(R.string.cookies_captured_toast, platformName),
                    Toast.LENGTH_SHORT,
                  ).show()
                } else {
                  Toast.makeText(context, emptyToast, Toast.LENGTH_SHORT).show()
                }
              }
            },
            enabled = manualCookieText.isNotBlank(),
            faceColor = MaterialTheme.colorScheme.secondary,
            edgeColor = ext.secondaryEdge,
            contentColor = MaterialTheme.colorScheme.onSecondary,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Icon(Icons.Rounded.Cookie, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.cookies_save_manual), style = MaterialTheme.typography.labelLarge)
          }
        }
      }

      if (summaries.isNotEmpty()) {
        item(key = "cookies_delete_all", contentType = "action") {
          Tactile3DButton(
            onClick = viewModel::deleteAllCookies,
            faceColor = MaterialTheme.colorScheme.error,
            edgeColor = ext.tertiaryEdge,
            contentColor = MaterialTheme.colorScheme.onError,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Icon(Icons.Rounded.Delete, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.cookies_delete_all), style = MaterialTheme.typography.labelLarge)
          }
        }
      }
    }
  }

  webViewPlatform?.let { spec ->
    WebViewLoginDialog(
      platform = spec,
      onDismiss = { webViewPlatform = null },
      onCaptureCookies = {
        scope.launch {
          val count = viewModel.captureWebViewCookies(spec.key, spec.cookieDomains)
          val name = context.getString(spec.nameRes)
          if (count > 0) {
            Toast.makeText(
              context,
              context.getString(R.string.cookies_captured_toast, name),
              Toast.LENGTH_SHORT,
            ).show()
            webViewPlatform = null
          } else {
            Toast.makeText(
              context,
              context.getString(R.string.cookies_empty_toast),
              Toast.LENGTH_SHORT,
            ).show()
          }
        }
      },
    )
  }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebViewLoginDialog(
  platform: PlatformSpec,
  onDismiss: () -> Unit,
  onCaptureCookies: () -> Unit,
) {
  val ext = MiqassThemeExtras.colors
  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      modifier = Modifier.fillMaxSize().padding(10.dp),
      shape = RoundedCornerShape(22.dp),
      color = MaterialTheme.colorScheme.surface,
    ) {
      Column(modifier = Modifier.fillMaxSize()) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = stringResource(platform.nameRes),
            style = MaterialTheme.typography.titleLarge,
          )
          Tactile3DIconButton(
            onClick = onDismiss,
            icon = Icons.Rounded.Close,
            contentDescription = stringResource(R.string.btn_cancel),
            depth = 2.dp,
          )
        }

        val webViewRef = remember { mutableStateOf<WebView?>(null) }

        DisposableEffect(Unit) {
          onDispose {
            webViewRef.value?.let { wv ->
              wv.onPause()
              wv.stopLoading()
              wv.loadUrl("about:blank")
              wv.clearHistory()
              wv.removeAllViews()
              wv.destroy()
            }
            webViewRef.value = null
          }
        }

        AndroidView(
          factory = { ctx ->
            WebView(ctx).apply {
              CookieManager.getInstance().setAcceptCookie(true)
              CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
              settings.javaScriptEnabled = true
              settings.domStorageEnabled = true
              settings.setSupportMultipleWindows(false)
              settings.loadsImagesAutomatically = true
              webViewClient = WebViewClient()
              loadUrl(platform.loginUrl ?: "https://google.com")
              webViewRef.value = this
            }
          },
          modifier = Modifier.weight(1f).fillMaxWidth(),
        )

        Box(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
          Tactile3DButton(
            onClick = onCaptureCookies,
            faceColor = ext.chartreuse,
            edgeColor = ext.chartreuseEdge,
            contentColor = ext.chartreuseInk,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Icon(Icons.Rounded.Cookie, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.cookies_save_btn), style = MaterialTheme.typography.labelLarge)
          }
        }
      }
    }
  }
}
