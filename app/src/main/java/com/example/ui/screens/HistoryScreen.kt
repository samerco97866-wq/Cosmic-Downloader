package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Videocam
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.DownloadHistoryEntity
import com.example.domain.model.MediaFormatUtils
import com.example.ui.components.DeleteToTrashDialog
import com.example.ui.components.Floating3DCard
import com.example.ui.components.OptimizedThumbnail
import com.example.ui.components.Tactile3DChip
import com.example.ui.components.Tactile3DIconButton
import com.example.ui.theme.MiqassThemeExtras
import com.example.ui.viewmodel.MainViewModel
import java.text.DateFormat
import java.util.Date

@Composable
fun HistoryScreen(
  viewModel: MainViewModel,
  modifier: Modifier = Modifier,
) {
  val history by viewModel.history.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val ext = MiqassThemeExtras.colors
  var itemPendingDelete by remember { mutableStateOf<DownloadHistoryEntity?>(null) }
  val movedMsg = stringResource(R.string.moved_to_trash_toast)

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
      modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      item(key = "history_header", contentType = "header") {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = stringResource(R.string.history_title),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
          )
          if (history.isNotEmpty()) {
            Tactile3DChip(
              selected = false,
              onClick = viewModel::clearAllHistory,
              label = stringResource(R.string.history_clear_all),
              leadingIcon = Icons.Rounded.DeleteSweep,
            )
          }
        }
      }

      if (history.isEmpty()) {
        item(key = "history_empty", contentType = "empty") {
          Floating3DCard(depth = 5.dp, enableTilt = false) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.FolderSpecial,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(52.dp),
              )
              Text(
                text = stringResource(R.string.history_empty_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
              )
              Text(
                text = stringResource(R.string.history_empty_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
              )
            }
          }
        }
      } else {
        items(history, key = { it.id }, contentType = { "history_item" }) { item ->
          Floating3DCard(depth = 5.dp, enableTilt = false) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Box(
                modifier =
                  Modifier
                    .size(width = 88.dp, height = 64.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
              ) {
                OptimizedThumbnail(
                  url = item.thumbnailUrl,
                  contentDescription = item.title,
                  widthDp = 88.dp,
                  heightDp = 64.dp,
                  fallbackIcon = if (item.isAudio) Icons.Rounded.Audiotrack else Icons.Rounded.Videocam,
                  fallbackTint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.fillMaxSize(),
                )
              }

              Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                  text = item.title,
                  style = MaterialTheme.typography.titleMedium,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
                val dateText =
                  remember(item.createdAtMillis) {
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                      .format(Date(item.createdAtMillis))
                  }
                Text(
                  text = "${item.platformName} • ${item.formatLabel} • ${MediaFormatUtils.formatBytes(item.fileSizeBytes)}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.primary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                if (!item.verifiedMediaInfo.isNullOrBlank()) {
                  val verifiedText =
                    if (item.isAudio) stringResource(R.string.verified_audio_badge, item.verifiedMediaInfo)
                    else stringResource(R.string.verified_video_badge, item.verifiedMediaInfo)
                  Text(
                    text = verifiedText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                if (!item.segmentLabel.isNullOrBlank()) {
                  Text(
                    text = stringResource(R.string.history_segment_badge, item.segmentLabel),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                  )
                }
                Text(
                  text = "$dateText • ${item.displayPath}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }

            Spacer(Modifier.height(10.dp))

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Tactile3DChip(
                selected = true,
                onClick = { viewModel.openMediaUri(context, item.fileUri, item.mimeType) },
                label = stringResource(R.string.btn_open_file),
                leadingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                selectedColor = ext.chartreuse,
                selectedEdge = ext.chartreuseEdge,
                selectedInk = ext.chartreuseInk,
              )
              Tactile3DChip(
                selected = false,
                onClick = { viewModel.shareMediaUri(context, item.fileUri, item.mimeType, item.title) },
                label = stringResource(R.string.btn_share_file),
                leadingIcon = Icons.Rounded.Share,
              )
              Spacer(Modifier.weight(1f))
              Tactile3DIconButton(
                onClick = { itemPendingDelete = item },
                icon = Icons.Rounded.Delete,
                contentDescription = stringResource(R.string.history_delete),
                iconTint = MaterialTheme.colorScheme.error,
                depth = 2.dp,
              )
            }
          }
        }
      }
    }
  }

  itemPendingDelete?.let { pending ->
    DeleteToTrashDialog(
      itemTitle = pending.title,
      hasPhoneFile = pending.fileUri.isNotBlank(),
      onConfirm = { deletePhoneFile ->
        viewModel.moveHistoryToTrash(pending, deletePhoneFile)
        Toast.makeText(context, movedMsg, Toast.LENGTH_SHORT).show()
        itemPendingDelete = null
      },
      onDismiss = { itemPendingDelete = null },
    )
  }
}
