package com.example.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.ui.theme.MiqassThemeExtras

/**
 * When true (user toggle or auto-enabled by JankStats), disables extruded 3D bases,
 * spring press animations, tilt gestures, and decorative background orbs for 60fps+ scrolling.
 */
val LocalReduce3DEffects = staticCompositionLocalOf { false }

/**
 * Downsampled, disk/memory cached Coil thumbnail so LazyColumn and BottomSheets scroll smoothly at 60fps+.
 */
@Composable
fun OptimizedThumbnail(
  url: String?,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  widthDp: Dp = 120.dp,
  heightDp: Dp = 90.dp,
  fallbackIcon: ImageVector? = null,
  fallbackTint: Color = MaterialTheme.colorScheme.primary,
) {
  if (!url.isNullOrBlank()) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val widthPx = remember(widthDp, density) { with(density) { widthDp.roundToPx().coerceAtLeast(64) } }
    val heightPx = remember(heightDp, density) { with(density) { heightDp.roundToPx().coerceAtLeast(48) } }
    val request =
      remember(url, widthPx, heightPx) {
        ImageRequest.Builder(context)
          .data(url)
          .size(widthPx, heightPx)
          .precision(Precision.INEXACT)
          .crossfade(false)
          .build()
      }
    AsyncImage(
      model = request,
      contentDescription = contentDescription,
      contentScale = ContentScale.Crop,
      modifier = modifier,
    )
  } else if (fallbackIcon != null) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
      Icon(
        imageVector = fallbackIcon,
        contentDescription = contentDescription,
        tint = fallbackTint,
        modifier = Modifier.size(26.dp),
      )
    }
  }
}

/**
 * Physical 3D keycap button with visible extruded bottom edge, top specular highlight,
 * gradient face, and GPU-accelerated press-down animation (no expensive software shadows or relayout).
 */
@Composable
fun Tactile3DButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  faceColor: Color = MaterialTheme.colorScheme.primary,
  edgeColor: Color = MiqassThemeExtras.colors.primaryEdge,
  contentColor: Color = MaterialTheme.colorScheme.onPrimary,
  depth: Dp = 5.dp,
  cornerRadius: Dp = 16.dp,
  contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
  content: @Composable RowScope.() -> Unit,
) {
  val reduce3D = LocalReduce3DEffects.current
  val interactionSource = remember { MutableInteractionSource() }
  val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
  val effectiveFace = if (enabled) faceColor else MaterialTheme.colorScheme.surfaceVariant
  val effectiveEdge = if (enabled) edgeColor else MaterialTheme.colorScheme.outline
  val effectiveContent = if (enabled) contentColor else MaterialTheme.colorScheme.onSurfaceVariant
  val highlightTop = MiqassThemeExtras.colors.highlightTop

  if (reduce3D) {
    Box(
      modifier =
        modifier
          .defaultMinSize(minHeight = 48.dp)
          .fillMaxWidth()
          .clip(shape)
          .background(effectiveFace)
          .border(width = 1.dp, color = effectiveEdge.copy(alpha = 0.55f), shape = shape)
          .clickable(
            interactionSource = interactionSource,
            indication = ripple(color = effectiveContent),
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
          )
          .padding(contentPadding),
      contentAlignment = Alignment.Center,
    ) {
      CompositionLocalProvider(LocalContentColor provides effectiveContent) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
          content = content,
        )
      }
    }
    return
  }

  val isPressed by interactionSource.collectIsPressedAsState()
  val sinkFraction by
    animateFloatAsState(
      targetValue = if (isPressed && enabled) 1f else 0f,
      animationSpec = spring(stiffness = Spring.StiffnessHigh, dampingRatio = 0.72f),
      label = "3d_btn_sink",
    )

  val faceBrush =
    remember(effectiveFace) {
      Brush.verticalGradient(colors = listOf(effectiveFace.copy(alpha = 0.96f), effectiveFace))
    }

  Box(
    modifier =
      modifier
        .defaultMinSize(minHeight = 48.dp)
        .padding(bottom = depth)
  ) {
    Box(
      modifier =
        Modifier
          .matchParentSize()
          .offset(y = depth)
          .clip(shape)
          .background(effectiveEdge)
    )

    Box(
      modifier =
        Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 48.dp)
          .graphicsLayer {
            translationY = sinkFraction * depth.toPx() * 0.85f
            val s = 1f - (sinkFraction * 0.015f)
            scaleX = s
            scaleY = s
          }
          .clip(shape)
          .background(faceBrush)
          .border(width = 1.dp, color = highlightTop.copy(alpha = 0.65f), shape = shape)
          .clickable(
            interactionSource = interactionSource,
            indication = ripple(color = effectiveContent),
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
          )
          .padding(contentPadding),
      contentAlignment = Alignment.Center,
    ) {
      CompositionLocalProvider(LocalContentColor provides effectiveContent) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
          content = content,
        )
      }
    }
  }
}

@Composable
fun Tactile3DIconButton(
  onClick: () -> Unit,
  icon: ImageVector,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  faceColor: Color = MaterialTheme.colorScheme.surfaceVariant,
  edgeColor: Color = MiqassThemeExtras.colors.surfaceEdge,
  iconTint: Color = MaterialTheme.colorScheme.onSurface,
  depth: Dp = 4.dp,
) {
  val reduce3D = LocalReduce3DEffects.current
  val interactionSource = remember { MutableInteractionSource() }
  val shape = remember { RoundedCornerShape(14.dp) }
  val effectiveFace = if (enabled) faceColor else MaterialTheme.colorScheme.surfaceVariant
  val effectiveEdge = if (enabled) edgeColor else MaterialTheme.colorScheme.outline
  val effectiveTint = if (enabled) iconTint else MaterialTheme.colorScheme.onSurfaceVariant

  if (reduce3D) {
    Box(
      modifier =
        modifier
          .minimumInteractiveComponentSize()
          .size(48.dp)
          .clip(shape)
          .background(effectiveFace)
          .border(1.dp, effectiveEdge.copy(alpha = 0.5f), shape)
          .clickable(
            interactionSource = interactionSource,
            indication = ripple(),
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
          ),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = effectiveTint,
        modifier = Modifier.size(22.dp),
      )
    }
    return
  }

  val isPressed by interactionSource.collectIsPressedAsState()
  val sinkFraction by
    animateFloatAsState(
      targetValue = if (isPressed && enabled) 1f else 0f,
      animationSpec = spring(stiffness = Spring.StiffnessHigh, dampingRatio = 0.72f),
      label = "3d_icon_sink",
    )

  Box(
    modifier =
      modifier
        .minimumInteractiveComponentSize()
        .padding(bottom = depth)
  ) {
    Box(
      modifier =
        Modifier
          .size(48.dp)
          .offset(y = depth)
          .clip(shape)
          .background(effectiveEdge)
    )
    Box(
      modifier =
        Modifier
          .size(48.dp)
          .graphicsLayer {
            translationY = sinkFraction * depth.toPx() * 0.85f
          }
          .clip(shape)
          .background(effectiveFace)
          .border(1.dp, MiqassThemeExtras.colors.highlightTop.copy(alpha = 0.65f), shape)
          .clickable(
            interactionSource = interactionSource,
            indication = ripple(),
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
          ),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = effectiveTint,
        modifier = Modifier.size(22.dp),
      )
    }
  }
}

/**
 * Floating 3D card with crisp extruded bottom edge and top specular rim.
 * Uses GPU layers without per-card software blur shadows for smooth 60fps+ LazyColumn scrolling.
 */
@Composable
fun Floating3DCard(
  modifier: Modifier = Modifier,
  containerColor: Color = MaterialTheme.colorScheme.surface,
  edgeColor: Color = MiqassThemeExtras.colors.surfaceEdge,
  depth: Dp = 5.dp,
  cornerRadius: Dp = 20.dp,
  enableTilt: Boolean = true,
  contentPadding: PaddingValues = PaddingValues(16.dp),
  content: @Composable ColumnScope.() -> Unit,
) {
  val reduce3D = LocalReduce3DEffects.current
  val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
  val outlineColor = MaterialTheme.colorScheme.outline
  val rimColor = remember(outlineColor) { outlineColor.copy(alpha = 0.35f) }

  if (reduce3D) {
    Column(
      modifier =
        modifier
          .fillMaxWidth()
          .clip(shape)
          .background(containerColor)
          .border(width = 1.dp, color = rimColor, shape = shape)
          .padding(contentPadding),
      content = content,
    )
    return
  }

  val containerModifier =
    if (enableTilt) {
      var tiltX by remember { mutableFloatStateOf(0f) }
      var tiltY by remember { mutableFloatStateOf(0f) }
      val animTiltX by animateFloatAsState(
        targetValue = tiltX,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "tiltX",
      )
      val animTiltY by animateFloatAsState(
        targetValue = tiltY,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "tiltY",
      )
      modifier
        .padding(bottom = depth)
        .graphicsLayer {
          rotationX = animTiltX
          rotationY = animTiltY
          cameraDistance = 14f * density
        }
        .pointerInput(Unit) {
          detectTapGestures(
            onPress = { offset ->
              val cx = size.width / 2f
              val cy = size.height / 2f
              if (cx > 0f && cy > 0f) {
                tiltY = ((offset.x - cx) / cx).coerceIn(-1f, 1f) * 2.0f
                tiltX = -((offset.y - cy) / cy).coerceIn(-1f, 1f) * 2.0f
              }
              tryAwaitRelease()
              tiltX = 0f
              tiltY = 0f
            }
          )
        }
    } else {
      modifier.padding(bottom = depth)
    }

  Box(modifier = containerModifier) {
    Box(
      modifier =
        Modifier
          .matchParentSize()
          .offset(y = depth)
          .clip(shape)
          .background(edgeColor)
    )
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .clip(shape)
          .background(containerColor)
          .border(width = 1.dp, color = rimColor, shape = shape)
          .padding(contentPadding),
      content = content,
    )
  }
}

@Composable
fun Tactile3DChip(
  selected: Boolean,
  onClick: () -> Unit,
  label: String,
  modifier: Modifier = Modifier,
  subLabel: String? = null,
  leadingIcon: ImageVector? = null,
  selectedColor: Color = MaterialTheme.colorScheme.secondary,
  selectedEdge: Color = MiqassThemeExtras.colors.secondaryEdge,
  selectedInk: Color = MaterialTheme.colorScheme.onSecondary,
) {
  val reduce3D = LocalReduce3DEffects.current
  val extColors = MiqassThemeExtras.colors
  val faceColor = if (selected) selectedColor else MaterialTheme.colorScheme.surfaceVariant
  val edgeColor = if (selected) selectedEdge else extColors.surfaceEdge
  val inkColor = if (selected) selectedInk else MaterialTheme.colorScheme.onSurface
  val shape = remember { RoundedCornerShape(14.dp) }

  if (reduce3D) {
    Row(
      modifier =
        modifier
          .defaultMinSize(minHeight = 48.dp)
          .clip(shape)
          .background(faceColor)
          .border(1.dp, edgeColor.copy(alpha = if (selected) 0.7f else 0.35f), shape)
          .clickable(role = Role.Tab, onClick = onClick)
          .padding(horizontal = 14.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (leadingIcon != null) {
        Icon(
          imageVector = leadingIcon,
          contentDescription = null,
          tint = inkColor,
          modifier = Modifier.size(18.dp),
        )
      }
      Column {
        Text(
          text = label,
          style = MaterialTheme.typography.labelLarge,
          color = inkColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (!subLabel.isNullOrBlank()) {
          Text(
            text = subLabel,
            style = MaterialTheme.typography.labelSmall,
            color = inkColor.copy(alpha = 0.82f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
    return
  }

  Box(
    modifier =
      modifier
        .defaultMinSize(minHeight = 48.dp)
        .padding(bottom = 4.dp)
  ) {
    Box(
      modifier =
        Modifier
          .matchParentSize()
          .offset(y = 4.dp)
          .clip(shape)
          .background(edgeColor)
    )
    Row(
      modifier =
        Modifier
          .defaultMinSize(minHeight = 48.dp)
          .graphicsLayer {
            translationY = if (selected) 2.dp.toPx() else 0f
          }
          .clip(shape)
          .background(faceColor)
          .border(1.dp, extColors.highlightTop.copy(alpha = 0.5f), shape)
          .clickable(role = Role.Tab, onClick = onClick)
          .padding(horizontal = 14.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (leadingIcon != null) {
        Icon(
          imageVector = leadingIcon,
          contentDescription = null,
          tint = inkColor,
          modifier = Modifier.size(18.dp),
        )
      }
      Column {
        Text(
          text = label,
          style = MaterialTheme.typography.labelLarge,
          color = inkColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (!subLabel.isNullOrBlank()) {
          Text(
            text = subLabel,
            style = MaterialTheme.typography.labelSmall,
            color = inkColor.copy(alpha = 0.82f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

@Composable
fun Tactile3DSwitch(
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  val reduce3D = LocalReduce3DEffects.current
  val extColors = MiqassThemeExtras.colors
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val trackColor = if (checked) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surfaceVariant
  val trackEdge = if (checked) extColors.secondaryEdge else extColors.surfaceEdge
  val outerShape = remember { RoundedCornerShape(17.dp) }
  val innerShape = remember { RoundedCornerShape(14.dp) }

  if (reduce3D) {
    Box(
      modifier =
        modifier
          .minimumInteractiveComponentSize()
          .size(width = 58.dp, height = 34.dp)
          .clip(outerShape)
          .background(trackColor)
          .border(1.dp, trackEdge.copy(alpha = 0.55f), outerShape)
          .clickable(role = Role.Switch) { onCheckedChange(!checked) }
          .padding(3.dp),
      contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
      Box(
        modifier =
          Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(if (checked) extColors.chartreuse else MaterialTheme.colorScheme.surface)
      )
    }
    return
  }

  val thumbFraction by
    animateFloatAsState(
      targetValue = if (checked) 1f else 0f,
      animationSpec = spring(stiffness = Spring.StiffnessHigh, dampingRatio = 0.82f),
      label = "swThumb",
    )

  Box(
    modifier =
      modifier
        .minimumInteractiveComponentSize()
        .size(width = 58.dp, height = 34.dp)
        .clip(outerShape)
        .background(trackEdge)
        .clickable(role = Role.Switch) { onCheckedChange(!checked) }
        .padding(3.dp),
    contentAlignment = Alignment.CenterStart,
  ) {
    Box(
      modifier =
        Modifier
          .fillMaxSize()
          .clip(innerShape)
          .background(trackColor)
    )
    Box(
      modifier =
        Modifier
          .graphicsLayer {
            val dir = if (isRtl) -1f else 1f
            translationX = thumbFraction * 24.dp.toPx() * dir
          }
          .size(28.dp)
          .clip(CircleShape)
          .background(if (checked) extColors.chartreuse else MaterialTheme.colorScheme.surface)
          .border(1.5.dp, extColors.highlightTop, CircleShape)
    )
  }
}

@Composable
fun Tactile3DSegmentedBar(
  options: List<Pair<String, ImageVector?>>,
  selectedIndex: Int,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  val reduce3D = LocalReduce3DEffects.current
  val extColors = MiqassThemeExtras.colors
  val outerShape = remember { RoundedCornerShape(18.dp) }
  val pillShape = remember { RoundedCornerShape(14.dp) }
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .clip(outerShape)
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .border(
          width = if (reduce3D) 1.dp else 1.5.dp,
          color = extColors.surfaceEdge.copy(alpha = if (reduce3D) 0.45f else 0.75f),
          shape = outerShape,
        )
        .padding(4.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    options.forEachIndexed { idx, (title, icon) ->
      val isSelected = idx == selectedIndex
      val face = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent
      val ink = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
      Box(
        modifier =
          Modifier
            .weight(1f)
            .defaultMinSize(minHeight = 48.dp)
            .clip(pillShape)
            .background(face)
            .clickable(role = Role.Tab) { onSelect(idx) }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          if (icon != null) {
            Icon(
              imageVector = icon,
              contentDescription = null,
              tint = ink,
              modifier = Modifier.size(18.dp),
            )
          }
          Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

@Composable
fun Canvas3DBackground(
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit,
) {
  val reduce3D = LocalReduce3DEffects.current
  val ext = MiqassThemeExtras.colors
  val canvasTop = ext.canvasTop

  if (reduce3D) {
    Box(
      modifier = modifier.fillMaxSize().background(canvasTop),
      content = content,
    )
    return
  }

  val orbColor1 = MaterialTheme.colorScheme.primary.copy(alpha = if (ext.isDark) 0.14f else 0.09f)
  val orbColor2 = MaterialTheme.colorScheme.secondary.copy(alpha = if (ext.isDark) 0.12f else 0.09f)
  val accentColor = ext.chartreuse.copy(alpha = if (ext.isDark) 0.06f else 0.10f)
  val canvasBottom = ext.canvasBottom

  Box(
    modifier =
      modifier
        .fillMaxSize()
        .drawWithCache {
          val bgBrush = Brush.verticalGradient(listOf(canvasTop, canvasBottom))
          val orb1Center = Offset(size.width * 0.88f, size.height * 0.08f)
          val orb1Radius = size.width * 0.55f
          val orb2Center = Offset(size.width * 0.12f, size.height * 0.72f)
          val orb2Radius = size.width * 0.48f
          val rectTopLeft = Offset(size.width * 0.65f, size.height * 0.82f)
          val rectSize = Size(size.width * 0.5f, size.width * 0.5f)
          val corner = CornerRadius(48f, 48f)

          onDrawBehind {
            drawRect(brush = bgBrush)
            drawCircle(color = orbColor1, radius = orb1Radius, center = orb1Center)
            drawCircle(color = orbColor2, radius = orb2Radius, center = orb2Center)
            drawRoundRect(
              color = accentColor,
              topLeft = rectTopLeft,
              size = rectSize,
              cornerRadius = corner,
            )
          }
        },
    content = content,
  )
}
