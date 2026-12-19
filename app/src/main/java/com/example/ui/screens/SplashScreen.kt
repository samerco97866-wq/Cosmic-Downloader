package com.example.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.components.Canvas3DBackground
import com.example.ui.theme.MiqassThemeExtras
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(
  onFinished: () -> Unit,
) {
  val ext = MiqassThemeExtras.colors
  var entered by remember { mutableStateOf(false) }

  val scale by
    animateFloatAsState(
      targetValue = if (entered) 1f else 0.72f,
      animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow),
      label = "splashScale",
    )
  val alpha by
    animateFloatAsState(
      targetValue = if (entered) 1f else 0f,
      animationSpec = tween(550),
      label = "splashAlpha",
    )

  val infinite = rememberInfiniteTransition(label = "splashTilt")
  val tiltY by
    infinite.animateFloat(
      initialValue = -7f,
      targetValue = 7f,
      animationSpec = infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse),
      label = "tiltY",
    )
  val floatY by
    infinite.animateFloat(
      initialValue = -6f,
      targetValue = 6f,
      animationSpec = infiniteRepeatable(tween(1300, easing = FastOutSlowInEasing), RepeatMode.Reverse),
      label = "floatY",
    )

  LaunchedEffect(Unit) {
    entered = true
    delay(550L)
    onFinished()
  }

  Canvas3DBackground {
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onFinished,
          )
          .padding(horizontal = 24.dp)
          .graphicsLayer {
            this.alpha = alpha
            scaleX = scale
            scaleY = scale
          },
      verticalArrangement = Arrangement.Center,
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      // 3D Floating Emblem Block
      Box(
        modifier =
          Modifier
            .graphicsLayer {
              translationY = floatY
              rotationY = tiltY
              rotationX = 8f
              cameraDistance = 12f * density
            }
            .padding(bottom = 10.dp),
      ) {
        val badgeShape = RoundedCornerShape(30.dp)
        Box(
          modifier =
            Modifier
              .size(104.dp)
              .offset(y = 9.dp)
              .clip(badgeShape)
              .background(ext.primaryEdge)
        )
        Box(
          modifier =
            Modifier
              .size(104.dp)
              .clip(badgeShape)
              .background(
                Brush.linearGradient(
                  listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)
                )
              )
              .border(2.dp, ext.highlightTop, badgeShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.RocketLaunch,
            contentDescription = stringResource(R.string.app_name),
            tint = ext.chartreuse,
            modifier = Modifier.size(54.dp),
          )
        }
      }

      Spacer(Modifier.height(22.dp))

      Text(
        text = stringResource(R.string.app_name),
        style = MaterialTheme.typography.displayLarge.copy(fontSize = 42.sp),
        color = MaterialTheme.colorScheme.onBackground,
        textAlign = TextAlign.Center,
      )

      Spacer(Modifier.height(6.dp))

      Text(
        text = stringResource(R.string.splash_tagline),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )

      Spacer(Modifier.height(34.dp))

      // 3D Extruded Developer Name Plaque: Samer Mohamed Zakaria
      Box(
        modifier =
          Modifier.graphicsLayer {
            rotationX = 6f
            rotationY = -tiltY * 0.6f
            cameraDistance = 14f * density
          }
      ) {
        val plaqueShape = RoundedCornerShape(22.dp)
        Box(
          modifier =
            Modifier
              .matchParentSize()
              .offset(y = 7.dp)
              .clip(plaqueShape)
              .background(ext.secondaryEdge)
        )
        Column(
          modifier =
            Modifier
              .clip(plaqueShape)
              .background(
                Brush.horizontalGradient(
                  listOf(
                    MaterialTheme.colorScheme.secondary,
                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.88f),
                  )
                )
              )
              .border(1.5.dp, ext.highlightTop, plaqueShape)
              .padding(horizontal = 28.dp, vertical = 16.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Text(
            text = stringResource(R.string.splash_by),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondary.copy(alpha = 0.82f),
          )
          Spacer(Modifier.height(4.dp))
          Box {
            // 3D text extrusion shadow layer
            Text(
              text = stringResource(R.string.developer_name),
              style = MaterialTheme.typography.titleLarge.copy(fontSize = 23.sp, fontWeight = FontWeight.Bold),
              color = Color(0x66000000),
              textAlign = TextAlign.Center,
              modifier = Modifier.offset(x = 2.dp, y = 3.dp),
            )
            Text(
              text = stringResource(R.string.developer_name),
              style = MaterialTheme.typography.titleLarge.copy(fontSize = 23.sp, fontWeight = FontWeight.Bold),
              color = ext.chartreuse,
              textAlign = TextAlign.Center,
            )
          }
        }
      }
    }
  }
}
