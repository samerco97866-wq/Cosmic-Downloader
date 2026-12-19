package com.example.ui.components

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.DetectedPlatform
import com.example.domain.model.DownloadError
import com.example.ui.theme.MiqassThemeExtras
import com.example.ui.theme.MonoFontFamily

fun DetectedPlatform.localizedName(context: Context): String {
  return when (this) {
    is DetectedPlatform.Known -> context.getString(spec.nameRes)
    is DetectedPlatform.Other -> "${context.getString(R.string.other_site_prefix)} • $domain"
  }
}

@Composable
fun PlatformBadge(
  platform: DetectedPlatform,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val ext = MiqassThemeExtras.colors
  val label = platform.localizedName(context)
  val shape = RoundedCornerShape(12.dp)

  Row(
    modifier =
      modifier
        .clip(shape)
        .background(platform.accentColor.copy(alpha = 0.16f))
        .border(1.5.dp, platform.accentColor.copy(alpha = 0.7f), shape)
        .padding(horizontal = 10.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Box(
      modifier =
        Modifier
          .size(26.dp)
          .clip(RoundedCornerShape(8.dp))
          .background(platform.accentColor)
          .border(1.dp, ext.highlightTop, RoundedCornerShape(8.dp)),
      contentAlignment = Alignment.Center,
    ) {
      if (platform is DetectedPlatform.Other) {
        Icon(
          imageVector = Icons.Rounded.Language,
          contentDescription = null,
          tint = Color.White,
          modifier = Modifier.size(16.dp),
        )
      } else {
        Text(
          text = platform.shortTag,
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Bold,
          color = Color.White,
        )
      }
    }
    Text(
      text = label,
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
fun DownloadErrorCard(
  error: DownloadError,
  onOpenCookies: (() -> Unit)? = null,
  onDismiss: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current
  var showDetails by remember { mutableStateOf(false) }

  val message =
    when (error) {
      is DownloadError.NoUrl -> stringResource(R.string.err_no_url)
      is DownloadError.NoInternet -> stringResource(R.string.err_no_internet)
      is DownloadError.DrmProtected -> stringResource(R.string.err_drm)
      is DownloadError.LoginRequired -> stringResource(R.string.err_login_required)
      is DownloadError.PrivateOrDeleted -> stringResource(R.string.err_private)
      is DownloadError.GeoBlocked -> stringResource(R.string.err_geo_blocked)
      is DownloadError.RateLimited -> stringResource(R.string.err_rate_limited)
      is DownloadError.UnsupportedSite -> stringResource(R.string.err_unsupported)
      is DownloadError.QualityUnavailable ->
        stringResource(R.string.err_quality_unavailable, error.requestedQuality)
      is DownloadError.Generic -> stringResource(R.string.err_generic, error.detail)
    }

  val icon =
    when (error) {
      is DownloadError.NoInternet -> Icons.Rounded.WifiOff
      is DownloadError.DrmProtected,
      is DownloadError.LoginRequired,
      is DownloadError.PrivateOrDeleted -> Icons.Rounded.Lock
      else -> Icons.Rounded.ErrorOutline
    }

  val showCookiesAction =
    onOpenCookies != null &&
      (error is DownloadError.LoginRequired || error is DownloadError.RateLimited)

  val rawDetails = error.rawDetails.trim()
  val copiedMsg = stringResource(R.string.error_details_copied)

  Floating3DCard(
    modifier = modifier.fillMaxWidth(),
    containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
    edgeColor = MaterialTheme.colorScheme.error.copy(alpha = 0.65f),
    depth = 4.dp,
    enableTilt = false,
  ) {
    Row(
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.error,
        modifier = Modifier.size(24.dp),
      )
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = message,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )

        if (rawDetails.isNotEmpty() && showDetails) {
          Box(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                .border(
                  1.dp,
                  MaterialTheme.colorScheme.error.copy(alpha = 0.35f),
                  RoundedCornerShape(10.dp),
                )
                .padding(10.dp),
          ) {
            Text(
              text = rawDetails,
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 12,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (onOpenCookies != null &&
            (error is DownloadError.LoginRequired || error is DownloadError.RateLimited)
          ) {
            Tactile3DChip(
              selected = true,
              onClick = { onOpenCookies.invoke() },
              label = stringResource(R.string.hint_add_cookies),
              leadingIcon = Icons.Rounded.Cookie,
              selectedColor = MaterialTheme.colorScheme.tertiary,
              selectedEdge = MiqassThemeExtras.colors.tertiaryEdge,
              selectedInk = MaterialTheme.colorScheme.onTertiary,
            )
          }
          if (rawDetails.isNotEmpty()) {
            Tactile3DChip(
              selected = false,
              onClick = {
                clipboard.setText(AnnotatedString(rawDetails))
                Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
              },
              label = stringResource(R.string.btn_copy_error),
              leadingIcon = Icons.Rounded.ContentCopy,
            )
            Tactile3DChip(
              selected = showDetails,
              onClick = { showDetails = !showDetails },
              label = stringResource(R.string.show_error_details),
              leadingIcon = if (showDetails) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            )
          }
          if (onDismiss != null) {
            Box(
              modifier =
                Modifier
                  .defaultMinSize(minHeight = 48.dp)
                  .clip(RoundedCornerShape(12.dp))
                  .clickable(onClick = onDismiss)
                  .padding(horizontal = 12.dp, vertical = 10.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = stringResource(R.string.btn_clear),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.error,
              )
            }
          }
        }
      }
    }
  }
}
