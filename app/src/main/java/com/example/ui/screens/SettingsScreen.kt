package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.data.engine.EngineUpdateResult
import com.example.domain.model.AudioFormatType
import com.example.ui.components.Floating3DCard
import com.example.ui.components.Tactile3DButton
import com.example.ui.components.Tactile3DChip
import com.example.ui.components.Tactile3DSegmentedBar
import com.example.ui.components.Tactile3DSwitch
import com.example.ui.theme.MiqassThemeExtras
import com.example.ui.viewmodel.MainViewModel
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
  viewModel: MainViewModel,
  modifier: Modifier = Modifier,
) {
  val prefs by viewModel.preferences.collectAsStateWithLifecycle()
  val engineState by viewModel.engineUpdateState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val ext = MiqassThemeExtras.colors

  LaunchedEffect(engineState.engineUpdateResult) {
    when (engineState.engineUpdateResult) {
      EngineUpdateResult.UPDATED ->
        Toast.makeText(context, context.getString(R.string.settings_updated), Toast.LENGTH_SHORT).show()
      EngineUpdateResult.ALREADY_UP_TO_DATE ->
        Toast.makeText(context, context.getString(R.string.settings_up_to_date), Toast.LENGTH_SHORT).show()
      EngineUpdateResult.FAILED ->
        Toast.makeText(
          context,
          context.getString(R.string.settings_update_failed, engineState.engineUpdateError ?: ""),
          Toast.LENGTH_LONG,
        ).show()
      null -> Unit
    }
  }

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
      modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      item(key = "settings_header", contentType = "header") {
        Text(
          text = stringResource(R.string.settings_title),
          style = MaterialTheme.typography.headlineMedium,
          color = MaterialTheme.colorScheme.onBackground,
        )
      }

      // Appearance & Language Card
      item(key = "settings_appearance", contentType = "card") {
        Floating3DCard(depth = 5.dp, enableTilt = false) {
          Text(
            text = stringResource(R.string.settings_appearance),
            style = MaterialTheme.typography.titleMedium,
          )
          Spacer(Modifier.height(12.dp))

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(Icons.Rounded.DarkMode, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
              Text(stringResource(R.string.settings_dark_mode), style = MaterialTheme.typography.bodyLarge)
            }
            Tactile3DSwitch(
              checked = prefs.isDarkMode,
              onCheckedChange = viewModel::setDarkMode,
              modifier = Modifier.testTag("dark_mode_switch"),
            )
          }

          Spacer(Modifier.height(14.dp))

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(
              modifier = Modifier.weight(1f).padding(end = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(Icons.Rounded.Speed, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
              Column {
                Text(stringResource(R.string.settings_reduce_3d), style = MaterialTheme.typography.bodyLarge)
                Text(
                  text =
                    if (prefs.autoReduced3DEffects && prefs.reduce3DEffects) {
                      stringResource(R.string.settings_reduce_3d_auto)
                    } else {
                      stringResource(R.string.settings_reduce_3d_hint)
                    },
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
            Tactile3DSwitch(
              checked = prefs.reduce3DEffects,
              onCheckedChange = viewModel::setReduce3DEffects,
              modifier = Modifier.testTag("reduce_3d_switch"),
            )
          }

          Spacer(Modifier.height(14.dp))

          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(Icons.Rounded.Translate, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
            Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.bodyLarge)
          }
          Spacer(Modifier.height(8.dp))

          Tactile3DSegmentedBar(
            options =
              listOf(
                stringResource(R.string.lang_arabic) to null,
                stringResource(R.string.lang_english) to null,
              ),
            selectedIndex = if (prefs.languageCode == "en") 1 else 0,
            onSelect = { idx -> viewModel.setLanguage(if (idx == 1) "en" else "ar") },
          )
        }
      }

      // Download Defaults — split into lighter cards so scrolling never spikes a frame
      item(key = "settings_default_video", contentType = "card") {
        Floating3DCard(depth = 5.dp, enableTilt = false) {
          Text(
            text = stringResource(R.string.settings_defaults),
            style = MaterialTheme.typography.titleMedium,
          )
          Spacer(Modifier.height(10.dp))

          Text(
            text = stringResource(R.string.settings_default_mode),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(Modifier.height(6.dp))
          Tactile3DSegmentedBar(
            options =
              listOf(
                stringResource(R.string.tab_video) to Icons.Rounded.Videocam,
                stringResource(R.string.tab_audio) to Icons.Rounded.Audiotrack,
              ),
            selectedIndex = if (prefs.defaultAudioMode) 1 else 0,
            onSelect = { viewModel.setDefaultAudioMode(it == 1) },
          )

          Spacer(Modifier.height(12.dp))
          Text(
            text = stringResource(R.string.settings_default_video_q),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(Modifier.height(6.dp))
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            listOf(1080, 720, 480, 360).forEach { h ->
              Tactile3DChip(
                selected = prefs.defaultVideoHeight == h,
                onClick = { viewModel.setDefaultVideoHeight(h) },
                label = "${h}p",
              )
            }
          }
        }
      }

      item(key = "settings_default_audio", contentType = "card") {
        Floating3DCard(depth = 5.dp, enableTilt = false) {
          Text(
            text = stringResource(R.string.settings_default_audio_f),
            style = MaterialTheme.typography.titleMedium,
          )
          Spacer(Modifier.height(8.dp))
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            AudioFormatType.entries.forEach { fmt ->
              Tactile3DChip(
                selected = prefs.defaultAudioFormat == fmt,
                onClick = { viewModel.setDefaultAudioFormat(fmt) },
                label = fmt.label,
              )
            }
          }
        }
      }

      item(key = "settings_concurrency", contentType = "card") {
        Floating3DCard(depth = 5.dp, enableTilt = false) {
          Text(
            text = stringResource(R.string.settings_concurrent_downloads),
            style = MaterialTheme.typography.titleMedium,
          )
          Spacer(Modifier.height(4.dp))
          Text(
            text = stringResource(R.string.settings_concurrent_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
          )
          Spacer(Modifier.height(8.dp))
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            (1..5).forEach { count ->
              Tactile3DChip(
                selected = prefs.maxConcurrentDownloads == count,
                onClick = { viewModel.setMaxConcurrentDownloads(count) },
                label = count.toString(),
                modifier = Modifier.testTag("concurrent_limit_$count"),
              )
            }
          }
        }
      }

      // Downloader Engine (yt-dlp) Update Card
      item(key = "settings_engine", contentType = "card") {
        Floating3DCard(depth = 5.dp, enableTilt = false) {
          Text(
            text = stringResource(R.string.settings_engine),
            style = MaterialTheme.typography.titleMedium,
          )
          Spacer(Modifier.height(6.dp))
          Text(
            text = stringResource(R.string.settings_engine_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(Modifier.height(10.dp))

          val neverStr = stringResource(R.string.settings_never)
          val lastStr =
            remember(prefs.lastEngineUpdateMillis, neverStr) {
              if (prefs.lastEngineUpdateMillis > 0L) {
                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                  .format(Date(prefs.lastEngineUpdateMillis))
              } else {
                neverStr
              }
            }
          Text(
            text = stringResource(R.string.settings_last_updated, lastStr),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
          )
          Spacer(Modifier.height(10.dp))

          Tactile3DButton(
            onClick = viewModel::updateEngineNow,
            enabled = !engineState.isUpdatingEngine,
            faceColor = MaterialTheme.colorScheme.secondary,
            edgeColor = ext.secondaryEdge,
            contentColor = MaterialTheme.colorScheme.onSecondary,
            modifier = Modifier.fillMaxWidth().testTag("update_engine_button"),
          ) {
            if (engineState.isUpdatingEngine) {
              CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.5.dp,
                color = MaterialTheme.colorScheme.onSecondary,
              )
              Spacer(Modifier.width(8.dp))
              Text(stringResource(R.string.settings_updating), style = MaterialTheme.typography.labelLarge)
            } else {
              Icon(Icons.Rounded.SystemUpdate, contentDescription = null)
              Spacer(Modifier.width(8.dp))
              Text(stringResource(R.string.settings_update_now), style = MaterialTheme.typography.labelLarge)
            }
          }

          Spacer(Modifier.height(12.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(stringResource(R.string.settings_auto_update), style = MaterialTheme.typography.bodyMedium)
            Tactile3DSwitch(
              checked = prefs.autoUpdateEngine,
              onCheckedChange = { viewModel.setAutoUpdate(it, prefs.autoUpdateWifiOnly) },
            )
          }

          Spacer(Modifier.height(8.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(stringResource(R.string.settings_wifi_only), style = MaterialTheme.typography.bodyMedium)
            Tactile3DSwitch(
              checked = prefs.autoUpdateWifiOnly,
              onCheckedChange = { viewModel.setAutoUpdate(prefs.autoUpdateEngine, it) },
            )
          }
        }
      }

      // Contact us on WhatsApp + About + Copyright Notice
      item(key = "settings_support", contentType = "card") {
        Floating3DCard(depth = 5.dp, enableTilt = false) {
          Text(
            text = stringResource(R.string.settings_support),
            style = MaterialTheme.typography.titleMedium,
          )
          Spacer(Modifier.height(10.dp))

          // WhatsApp button -> https://wa.me/249906610859 (Sudan +249, leading 0 dropped from 0906610859)
          Tactile3DButton(
            onClick = {
              val waUri = Uri.parse("https://wa.me/249906610859")
              val waIntent = Intent(Intent.ACTION_VIEW, waUri).apply {
                setPackage("com.whatsapp")
              }
              try {
                context.startActivity(waIntent)
              } catch (_: Exception) {
                // Fallback to browser if WhatsApp is not installed
                try {
                  context.startActivity(Intent(Intent.ACTION_VIEW, waUri))
                } catch (_: Exception) {}
              }
            },
            faceColor = ext.chartreuse,
            edgeColor = ext.chartreuseEdge,
            contentColor = ext.chartreuseInk,
            modifier = Modifier.fillMaxWidth().testTag("whatsapp_contact_button"),
          ) {
            Icon(Icons.AutoMirrored.Rounded.Chat, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Column {
              Text(stringResource(R.string.settings_whatsapp), style = MaterialTheme.typography.labelLarge)
              Text(stringResource(R.string.settings_whatsapp_sub), style = MaterialTheme.typography.labelSmall)
            }
          }

          Spacer(Modifier.height(14.dp))

          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(Icons.Rounded.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column {
              Text(
                text = stringResource(R.string.settings_about_dev),
                style = MaterialTheme.typography.titleMedium,
              )
              Text(
                text = stringResource(R.string.settings_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }

          Spacer(Modifier.height(12.dp))
          Row(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
          ) {
            Icon(Icons.Rounded.Gavel, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
            Column {
              Text(
                text = stringResource(R.string.settings_legal_title),
                style = MaterialTheme.typography.labelLarge,
              )
              Text(
                text = stringResource(R.string.settings_legal_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }
  }
}
