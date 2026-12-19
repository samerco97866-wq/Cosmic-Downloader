package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.TrashEntity
import com.example.ui.components.Floating3DCard
import com.example.ui.components.OptimizedThumbnail
import com.example.ui.components.Tactile3DChip
import com.example.ui.components.Tactile3DIconButton
import com.example.ui.theme.MiqassThemeExtras
import com.example.ui.theme.MonoFontFamily
import com.example.ui.viewmodel.MainViewModel
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrashScreen(
  viewModel: MainViewModel,
  onNavigateToHome: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val trash by viewModel.trash.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val ext = MiqassThemeExtras.colors
  var confirmEmptyTrash by remember { mutableStateOf(false) }
  var selectedForRedownload by remember { mutableStateOf<TrashEntity?>(null) }

  val startedMsg = stringResource(R.string.download_started)
  val queuedMsg = stringResource(R.string.download_queued)
  val restoredMsg = stringResource(R.string.restored_toast)

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
      modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      item(key = "trash_header", contentType = "header") {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = stringResource(R.string.trash_title),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
          )
          if (trash.isNotEmpty()) {
            Tactile3DChip(
              selected = false,
              onClick = { confirmEmptyTrash = true },
              label = stringResource(R.string.trash_empty_action),
              leadingIcon = Icons.Rounded.DeleteSweep,
              modifier = Modifier.testTag("empty_trash_button"),
            )
          }
        }
      }

      if (trash.isEmpty()) {
        item(key = "trash_empty", contentType = "empty") {
          Floating3DCard(depth = 5.dp, enableTilt = false) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(52.dp),
              )
              Text(
                text = stringResource(R.string.trash_empty_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
              )
              Text(
                text = stringResource(R.string.trash_empty_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
              )
            }
          }
        }
      } else {
        items(trash, key = { it.id }, contentType = { "trash_item" }) { item ->
          Floating3DCard(
            depth = 5.dp,
            enableTilt = false,
            modifier = Modifier.clickable { selectedForRedownload = item },
          ) {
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
                val deletedDate =
                  remember(item.deletedAtMillis) {
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                      .format(Date(item.deletedAtMillis))
                  }
                Text(
                  text = "${item.description} • $deletedDate",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.primary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = item.sourceUrl,
                  style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }

            Spacer(Modifier.height(10.dp))

            FlowRow(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Tactile3DChip(
                selected = true,
                onClick = {
                  val status = viewModel.redownloadFromTrash(item, openOptionsSheet = false)
                  val msg =
                    if (status == com.example.domain.model.DownloadTaskStatus.QUEUED) queuedMsg
                    else startedMsg
                  Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                  onNavigateToHome()
                },
                label = stringResource(R.string.trash_redownload_same, item.formatLabel),
                leadingIcon = Icons.Rounded.Download,
                selectedColor = ext.chartreuse,
                selectedEdge = ext.chartreuseEdge,
                selectedInk = ext.chartreuseInk,
              )
              Tactile3DChip(
                selected = false,
                onClick = {
                  viewModel.redownloadFromTrash(item, openOptionsSheet = true)
                  onNavigateToHome()
                },
                label = stringResource(R.string.trash_choose_options),
                leadingIcon = Icons.Rounded.Tune,
              )
              if (!item.previousFileUri.isNullOrBlank()) {
                Tactile3DChip(
                  selected = false,
                  onClick = {
                    viewModel.restoreFromTrash(item)
                    Toast.makeText(context, restoredMsg, Toast.LENGTH_SHORT).show()
                  },
                  label = stringResource(R.string.trash_restore),
                  leadingIcon = Icons.Rounded.RestoreFromTrash,
                )
              }
              Tactile3DIconButton(
                onClick = { viewModel.deleteTrashForever(item.id) },
                icon = Icons.Rounded.DeleteForever,
                contentDescription = stringResource(R.string.trash_delete_forever),
                iconTint = MaterialTheme.colorScheme.error,
                depth = 2.dp,
              )
            }
          }
        }
      }
    }
  }

  selectedForRedownload?.let { item ->
    AlertDialog(
      onDismissRequest = { selectedForRedownload = null },
      title = { Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
      text = {
        Text(
          text = "${item.description}\n${item.sourceUrl}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            selectedForRedownload = null
            val status = viewModel.redownloadFromTrash(item, openOptionsSheet = false)
            val msg =
              if (status == com.example.domain.model.DownloadTaskStatus.QUEUED) queuedMsg
              else startedMsg
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            onNavigateToHome()
          }
        ) {
          Text(stringResource(R.string.trash_redownload_same, item.formatLabel))
        }
      },
      dismissButton = {
        TextButton(
          onClick = {
            selectedForRedownload = null
            viewModel.redownloadFromTrash(item, openOptionsSheet = true)
            onNavigateToHome()
          }
        ) {
          Text(stringResource(R.string.trash_choose_options))
        }
      },
    )
  }

  if (confirmEmptyTrash) {
    AlertDialog(
      onDismissRequest = { confirmEmptyTrash = false },
      title = { Text(stringResource(R.string.empty_trash_confirm_title)) },
      text = { Text(stringResource(R.string.empty_trash_confirm_body)) },
      confirmButton = {
        Button(
          onClick = {
            confirmEmptyTrash = false
            viewModel.emptyTrash()
          },
          colors =
            ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.error,
              contentColor = MaterialTheme.colorScheme.onError,
            ),
        ) {
          Text(stringResource(R.string.trash_empty_action))
        }
      },
      dismissButton = {
        TextButton(onClick = { confirmEmptyTrash = false }) {
          Text(stringResource(R.string.btn_cancel))
        }
      },
    )
  }
}
