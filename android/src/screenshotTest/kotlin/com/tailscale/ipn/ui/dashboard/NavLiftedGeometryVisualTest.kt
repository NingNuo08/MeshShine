package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest

/** Geometry-only fixture uses the same production placement helper, with a solid diagnostic
 * material rather than a real optical shader. Host tests must NOT claim GPU refraction.
 */
@Composable
private fun LiftedNavFixture(pressure: Float, slot: Float, rtl: Boolean) {
  CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
    Box(Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center) {
      Box(Modifier.fillMaxWidth().height(64.dp)) {
        Box(Modifier.matchParentSize().background(Color(0xFF1E1E1E), CircleShape))
        BoxWithConstraints(Modifier.fillMaxSize().padding(5.dp)) {
          val width = maxWidth / 4
          val row = 54.dp
          val k = NavOptics.liftBounds(width.value, row.value, pressure, 0f)
          Box(Modifier.fillMaxSize()) {
            LiftedNavThumbLayout(Modifier.matchParentSize(), 4, width, row,
                position = { slot },
                material = Modifier.graphicsLayer { scaleX = k.scaleX; scaleY = k.scaleY }
                    .background(Color(0xFFB8B8B8), CircleShape))
          }
        }
      }
    }
  }
}

@PreviewTest
@Preview(widthDp = 320, heightDp = 116, showBackground = true)
@Composable fun RaisedLensRestGeometry() { LiftedNavFixture(0f, 1.5f, false) }

@PreviewTest
@Preview(widthDp = 320, heightDp = 116, showBackground = true)
@Composable fun RaisedLensHeldGeometry() { LiftedNavFixture(1f, 1.5f, false) }

@PreviewTest
@Preview(widthDp = 320, heightDp = 116, showBackground = true)
@Composable fun RaisedLensLeadingRtlGeometry() { LiftedNavFixture(1f, 0f, true) }
