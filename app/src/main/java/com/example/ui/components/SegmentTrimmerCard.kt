package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.MediaFormatUtils
import com.example.domain.model.StoryboardThumb
import com.example.domain.model.TimeSegment
import com.example.ui.theme.MiqassThemeExtras
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.round

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SegmentTrimmerCard(
  totalDurationSeconds: Double,
  segment: TimeSegment,
  estimatedFullBytes: Long?,
  isEstimatedSizeApprox: Boolean,
  previewThumbnails: List<StoryboardThumb>,
  compact: Boolean = false,
  onSegmentChange: (TimeSegment) -> Unit,
  modifier: Modifier = Modifier,
) {
  val ext = MiqassThemeExtras.colors
  val safeDuration = totalDurationSeconds.coerceAtLeast(0.0)
  var finePrecision by remember { mutableStateOf(false) }
  var zoomLevel by remember { mutableIntStateOf(1) } // 1x, 2x, 5x, 10x
  var previewCursor by remember(safeDuration) {
    mutableFloatStateOf((segment.startSeconds).toFloat().coerceIn(0f, safeDuration.toFloat()))
  }
  var editingField by remember { mutableStateOf<String?>(null) } // "from" or "to"
  var editText by remember { mutableStateOf("") }
  var editError by remember { mutableStateOf<String?>(null) }

  val invalidFormatMsg = stringResource(R.string.err_invalid_time_format)
  val endBeforeStartMsg = stringResource(R.string.err_end_before_start)
  val outOfBoundsMsg =
    stringResource(R.string.err_out_of_bounds, MediaFormatUtils.formatDurationHms(safeDuration))

  val stepSnap =
    when {
      safeDuration > 0.0 && safeDuration <= 1.0 -> 0.1
      finePrecision -> 0.5
      else -> 1.0
    }
  fun snap(value: Double): Double {
    val clamped = value.coerceIn(0.0, safeDuration)
    return (round(clamped / stepSnap) * stepSnap).coerceIn(0.0, safeDuration)
  }

  // Calculate visible zoomed window around current handles
  val windowLength = if (safeDuration > 0.0) (safeDuration / zoomLevel).coerceAtLeast(10.0).coerceAtMost(safeDuration) else 0.0
  val centerPoint = ((segment.startSeconds + segment.endSeconds) / 2.0).coerceIn(0.0, safeDuration)
  val windowStart =
    if (zoomLevel <= 1 || safeDuration <= windowLength) 0.0
    else (centerPoint - windowLength / 2.0).coerceIn(0.0, (safeDuration - windowLength).coerceAtLeast(0.0))
  val windowEnd =
    if (zoomLevel <= 1 || safeDuration <= windowLength) safeDuration
    else (windowStart + windowLength).coerceAtMost(safeDuration)

  val validationError: String? =
    if (segment.enabled && safeDuration > 0.0) {
      when {
        segment.startSeconds < 0.0 || segment.endSeconds > safeDuration -> outOfBoundsMsg
        segment.endSeconds <= segment.startSeconds -> endBeforeStartMsg
        else -> null
      }
    } else null

  val liveSegmentBytes = segment.estimateBytes(estimatedFullBytes, safeDuration)

  Floating3DCard(
    modifier = modifier.fillMaxWidth(),
    contentPadding = PaddingValues(if (compact) 12.dp else 16.dp),
    depth = if (compact) 4.dp else 5.dp,
    enableTilt = false,
  ) {
    // Prominent total duration readout (HH:MM:SS + total seconds)
    if (safeDuration > 0.0) {
      val hms = MediaFormatUtils.formatFullHmsAlways(safeDuration)
      val totalSecInt = safeDuration.toLong()
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.total_duration_label),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = "$hms = $totalSecInt ${stringResource(R.string.seconds_unit)}",
          style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily),
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
      Spacer(Modifier.height(10.dp))
    }

    // Segment Toggle Row
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.ContentCut,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(20.dp),
        )
        Column {
          Text(
            text = stringResource(R.string.segment_toggle),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          if (!segment.enabled) {
            Text(
              text = stringResource(R.string.segment_full_hint),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
      Tactile3DSwitch(
        checked = segment.enabled,
        onCheckedChange = { enabled ->
          val initEnd =
            if (segment.endSeconds > segment.startSeconds) segment.endSeconds
            else safeDuration
          onSegmentChange(
            segment.copy(
              enabled = enabled,
              startSeconds = segment.startSeconds.coerceIn(0.0, safeDuration),
              endSeconds = initEnd.coerceIn(0.0, safeDuration),
            )
          )
        },
      )
    }

    AnimatedVisibility(visible = segment.enabled && safeDuration > 0.0) {
      Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        // Lightweight preview frames at Start and End (zero extra video bandwidth)
        if (!compact && previewThumbnails.isNotEmpty()) {
          val startThumb =
            previewThumbnails[
              ((segment.startSeconds / safeDuration) * (previewThumbnails.size - 1))
                .toInt()
                .coerceIn(0, previewThumbnails.lastIndex)
            ]
          val endThumb =
            previewThumbnails[
              ((segment.endSeconds / safeDuration) * (previewThumbnails.size - 1))
                .toInt()
                .coerceIn(0, previewThumbnails.lastIndex)
            ]
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            PreviewFrameChip(
              thumbUrl = startThumb.url,
              label =
                "${stringResource(R.string.preview_start_frame)}: ${
                  MediaFormatUtils.formatDurationHms(segment.startSeconds, finePrecision)
                }",
              modifier = Modifier.weight(1f),
            )
            PreviewFrameChip(
              thumbUrl = endThumb.url,
              label =
                "${stringResource(R.string.preview_end_frame)}: ${
                  MediaFormatUtils.formatDurationHms(segment.endSeconds, finePrecision)
                }",
              modifier = Modifier.weight(1f),
            )
          }
          Spacer(Modifier.height(10.dp))
        }

        // Zoom + Precision controls
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Tactile3DChip(
              selected = zoomLevel > 1,
              onClick = { zoomLevel = when (zoomLevel) { 1 -> 2; 2 -> 5; 5 -> 10; else -> 1 } },
              label = "${stringResource(R.string.zoom_timeline)} ${zoomLevel}x",
              leadingIcon = if (zoomLevel >= 10) Icons.Rounded.ZoomOut else Icons.Rounded.ZoomIn,
              selectedColor = ext.chartreuse,
              selectedEdge = ext.chartreuseEdge,
              selectedInk = ext.chartreuseInk,
            )
            Tactile3DChip(
              selected = finePrecision,
              onClick = { finePrecision = !finePrecision },
              label = stringResource(R.string.fine_precision),
              selectedColor = MaterialTheme.colorScheme.tertiary,
              selectedEdge = ext.tertiaryEdge,
              selectedInk = MaterialTheme.colorScheme.onTertiary,
            )
          }
        }

        Spacer(Modifier.height(6.dp))

        // Range Slider (start & end handles) within zoomed window
        val sliderStart = segment.startSeconds.toFloat().coerceIn(windowStart.toFloat(), windowEnd.toFloat())
        val sliderEnd = segment.endSeconds.toFloat().coerceIn(sliderStart, windowEnd.toFloat())
        if (windowEnd > windowStart) {
          RangeSlider(
            value = sliderStart..sliderEnd,
            onValueChange = { range ->
              val minGap = stepSnap.coerceAtMost(safeDuration / 2.0).coerceAtLeast(0.05)
              val s = snap(range.start.toDouble()).coerceAtMost((safeDuration - minGap).coerceAtLeast(0.0))
              val e = snap(range.endInclusive.toDouble()).coerceAtLeast((s + minGap).coerceAtMost(safeDuration))
              onSegmentChange(
                segment.copy(
                  startSeconds = s,
                  endSeconds = e,
                )
              )
            },
            valueRange = windowStart.toFloat()..windowEnd.toFloat(),
            colors =
              SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = ext.chartreuse,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
              ),
          )
        }

        // Preview scrub bar + "Start here" / "End here" quick helpers (Main screen)
        if (!compact && safeDuration > 1.0) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = "${stringResource(R.string.scrub_preview_label)}: ${MediaFormatUtils.formatDurationHms(previewCursor.toDouble())}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
              value = previewCursor.coerceIn(0f, safeDuration.toFloat()),
              onValueChange = { previewCursor = it },
              valueRange = 0f..safeDuration.toFloat(),
              modifier = Modifier.weight(1f),
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Tactile3DChip(
              selected = false,
              onClick = {
                val target = snap(previewCursor.toDouble()).coerceAtMost(segment.endSeconds - stepSnap)
                onSegmentChange(segment.copy(startSeconds = target.coerceAtLeast(0.0)))
              },
              label = stringResource(R.string.set_start_here),
              modifier = Modifier.weight(1f),
            )
            Tactile3DChip(
              selected = false,
              onClick = {
                val target = snap(previewCursor.toDouble()).coerceAtLeast(segment.startSeconds + stepSnap)
                onSegmentChange(segment.copy(endSeconds = target.coerceAtMost(safeDuration)))
              },
              label = stringResource(R.string.set_end_here),
              modifier = Modifier.weight(1f),
            )
          }
          Spacer(Modifier.height(8.dp))
        }

        // From & To tappable exact value fields + fast hold-to-repeat +/- steppers
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          TimeHandleStepperCard(
            title = stringResource(R.string.segment_from),
            formattedTime = MediaFormatUtils.formatDurationHms(segment.startSeconds, finePrecision),
            onEditTap = {
              editText = MediaFormatUtils.formatDurationHms(segment.startSeconds, finePrecision)
              editError = null
              editingField = "from"
            },
            onDelta = { delta ->
              val updated = snap(segment.startSeconds + delta)
                .coerceIn(0.0, (segment.endSeconds - stepSnap).coerceAtLeast(0.0))
              onSegmentChange(segment.copy(startSeconds = updated))
            },
            modifier = Modifier.weight(1f),
          )

          TimeHandleStepperCard(
            title = stringResource(R.string.segment_to),
            formattedTime = MediaFormatUtils.formatDurationHms(segment.endSeconds, finePrecision),
            onEditTap = {
              editText = MediaFormatUtils.formatDurationHms(segment.endSeconds, finePrecision)
              editError = null
              editingField = "to"
            },
            onDelta = { delta ->
              val updated = snap(segment.endSeconds + delta)
                .coerceIn((segment.startSeconds + stepSnap).coerceAtMost(safeDuration), safeDuration)
              onSegmentChange(segment.copy(endSeconds = updated))
            },
            modifier = Modifier.weight(1f),
          )
        }

        Spacer(Modifier.height(10.dp))

        // Quick presets
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          PresetMiniChip(stringResource(R.string.preset_first_10s), Modifier.weight(1f)) {
            onSegmentChange(segment.copy(startSeconds = 0.0, endSeconds = 10.0.coerceAtMost(safeDuration)))
          }
          PresetMiniChip(stringResource(R.string.preset_first_30s), Modifier.weight(1f)) {
            onSegmentChange(segment.copy(startSeconds = 0.0, endSeconds = 30.0.coerceAtMost(safeDuration)))
          }
          PresetMiniChip(stringResource(R.string.preset_first_1m), Modifier.weight(1f)) {
            onSegmentChange(segment.copy(startSeconds = 0.0, endSeconds = 60.0.coerceAtMost(safeDuration)))
          }
          PresetMiniChip(stringResource(R.string.preset_last_1m), Modifier.weight(1f)) {
            val s = (safeDuration - 60.0).coerceAtLeast(0.0)
            onSegmentChange(segment.copy(startSeconds = s, endSeconds = safeDuration))
          }
        }

        Spacer(Modifier.height(10.dp))

        // Accurate cut toggle (stream copy vs frame-accurate re-encode)
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
              text = stringResource(R.string.accurate_cuts_label),
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = stringResource(R.string.accurate_cuts_hint),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Tactile3DSwitch(
            checked = segment.accurateCuts,
            onCheckedChange = { onSegmentChange(segment.copy(accurateCuts = it)) },
          )
        }

        Spacer(Modifier.height(10.dp))

        // Live selected length + live updated estimated file size
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(14.dp))
              .background(ext.chartreuse)
              .border(1.5.dp, ext.chartreuseEdge, RoundedCornerShape(14.dp))
              .padding(horizontal = 14.dp, vertical = 10.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "${stringResource(R.string.selected_length)}: ${MediaFormatUtils.formatDurationHms(segment.selectedDuration, finePrecision)}",
            style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily),
            color = ext.chartreuseInk,
          )
          val sizeStr =
            if (liveSegmentBytes != null) {
              MediaFormatUtils.formatBytes(liveSegmentBytes, approx = true)
            } else {
              stringResource(R.string.unknown_size)
            }
          Text(
            text = "${stringResource(R.string.estimated_segment_size)}: $sizeStr",
            style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily),
            color = ext.chartreuseInk,
          )
        }

        if (validationError != null) {
          Spacer(Modifier.height(6.dp))
          Text(
            text = validationError,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }
      }
    }
  }

  // Exact timestamp typing dialog
  if (editingField != null) {
    AlertDialog(
      onDismissRequest = { editingField = null },
      title = {
        Text(
          text =
            if (editingField == "from") stringResource(R.string.segment_from)
            else stringResource(R.string.segment_to),
          style = MaterialTheme.typography.titleLarge,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = editText,
            onValueChange = {
              editText = it
              editError = null
            },
            label = { Text(stringResource(R.string.err_invalid_time_format)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
              val parsed = MediaFormatUtils.parseTimeInput(editText)
              if (parsed == null) {
                editError = invalidFormatMsg
              } else if (parsed < 0.0 || parsed > safeDuration) {
                editError = outOfBoundsMsg
              } else if (editingField == "from" && parsed >= segment.endSeconds) {
                editError = endBeforeStartMsg
              } else if (editingField == "to" && parsed <= segment.startSeconds) {
                editError = endBeforeStartMsg
              } else {
                onSegmentChange(
                  if (editingField == "from") segment.copy(startSeconds = parsed)
                  else segment.copy(endSeconds = parsed)
                )
                editingField = null
              }
            }),
          )
          if (editError != null) {
            Text(text = editError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
          }
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            val parsed = MediaFormatUtils.parseTimeInput(editText)
            if (parsed == null) {
              editError = invalidFormatMsg
            } else if (parsed < 0.0 || parsed > safeDuration) {
              editError = outOfBoundsMsg
            } else if (editingField == "from" && parsed >= segment.endSeconds) {
              editError = endBeforeStartMsg
            } else if (editingField == "to" && parsed <= segment.startSeconds) {
              editError = endBeforeStartMsg
            } else {
              onSegmentChange(
                if (editingField == "from") segment.copy(startSeconds = parsed)
                else segment.copy(endSeconds = parsed)
              )
              editingField = null
            }
          }
        ) {
          Text(stringResource(R.string.btn_ok))
        }
      },
      dismissButton = {
        TextButton(onClick = { editingField = null }) {
          Text(stringResource(R.string.btn_cancel))
        }
      },
    )
  }
}

@Composable
private fun TimeHandleStepperCard(
  title: String,
  formattedTime: String,
  onEditTap: () -> Unit,
  onDelta: (Double) -> Unit,
  modifier: Modifier = Modifier,
) {
  val ext = MiqassThemeExtras.colors
  val shape = RoundedCornerShape(14.dp)
  Column(
    modifier =
      modifier
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .border(1.dp, ext.surfaceEdge, shape)
        .padding(8.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 48.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(MaterialTheme.colorScheme.surface)
          .clickable(onClick = onEditTap)
          .padding(horizontal = 10.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column {
        Text(
          text = title,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = formattedTime,
          style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.Bold),
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
      Icon(
        imageVector = Icons.Rounded.Edit,
        contentDescription = title,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(16.dp),
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      RepeatStepButton("-10", { onDelta(-10.0) }, Modifier.weight(1f))
      RepeatStepButton("-1", { onDelta(-1.0) }, Modifier.weight(1f))
      RepeatStepButton("+1", { onDelta(1.0) }, Modifier.weight(1f))
      RepeatStepButton("+10", { onDelta(10.0) }, Modifier.weight(1f))
    }
  }
}

@Composable
private fun RepeatStepButton(
  label: String,
  onStep: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val latestOnStep by rememberUpdatedState(onStep)
  val scope = rememberCoroutineScope()
  val shape = RoundedCornerShape(10.dp)
  val ext = MiqassThemeExtras.colors

  Box(
    modifier =
      modifier
        .defaultMinSize(minHeight = 48.dp)
        .clip(shape)
        .background(ext.surfaceEdge)
        .padding(bottom = 2.dp)
        .clip(shape)
        .background(MaterialTheme.colorScheme.surface)
        .pointerInput(Unit) {
          detectTapGestures(
            onPress = {
              latestOnStep()
              val job =
                scope.launch {
                  delay(340L)
                  while (true) {
                    latestOnStep()
                    delay(75L)
                  }
                }
              tryAwaitRelease()
              job.cancel()
            }
          )
        },
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
    )
  }
}

@Composable
private fun PresetMiniChip(
  label: String,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  val ext = MiqassThemeExtras.colors
  val shape = RoundedCornerShape(12.dp)
  Box(
    modifier =
      modifier
        .defaultMinSize(minHeight = 48.dp)
        .clip(shape)
        .background(ext.secondaryEdge)
        .padding(bottom = 3.dp)
        .clip(shape)
        .background(MaterialTheme.colorScheme.secondaryContainer)
        .clickable(onClick = onClick)
        .padding(horizontal = 6.dp, vertical = 6.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSecondaryContainer,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun PreviewFrameChip(
  thumbUrl: String,
  label: String,
  modifier: Modifier = Modifier,
) {
  val shape = RoundedCornerShape(12.dp)
  Column(
    modifier =
      modifier
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .padding(6.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    OptimizedThumbnail(
      url = thumbUrl,
      contentDescription = label,
      widthDp = 160.dp,
      heightDp = 90.dp,
      modifier =
        Modifier
          .fillMaxWidth()
          .aspectRatio(16f / 9f)
          .clip(RoundedCornerShape(8.dp)),
    )
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
