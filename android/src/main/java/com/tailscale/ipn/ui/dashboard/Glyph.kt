package com.tailscale.ipn.ui.dashboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.*

@Composable
internal fun glyph(id:String): ImageVector = remember(id) {
  val lines=when(id) {
    "overview"->"M3 18 A10 10 0 1 1 21 18 M12 14 L17 8 M11 14 A1 1 0 1 0 13 14 A1 1 0 1 0 11 14"
    "devices"->"M11 16 H4 Q2 16 2 14 V6 Q2 4 4 4 H17 Q19 4 19 6 V7 M8 16 V20 M5 20 H11 M15 10 H21 Q22 10 22 11 V20 Q22 21 21 21 H15 Q14 21 14 20 V11 Q14 10 15 10"
    "map"->"M4 10 A2.5 2.5 0 1 0 4 15 A2.5 2.5 0 1 0 4 10 M12 2 A2.5 2.5 0 1 0 12 7 A2.5 2.5 0 1 0 12 2 M20 9 A2.5 2.5 0 1 0 20 14 A2.5 2.5 0 1 0 20 9 M12 17 A2.5 2.5 0 1 0 12 22 A2.5 2.5 0 1 0 12 17 M6 10 L10 6 M7 12 L17 12 M18 14 L14 18"
    "settings"->"M3 5 H7 M10 5 H21 M8 3 V7 M3 12 H14 M17 12 H21 M16 10 V14 M3 19 H9 M12 19 H21 M10 17 V21"
    "events"->"M4 3 H17 Q20 3 20 6 V18 M17 21 H8 Q5 21 5 18 V6 Q5 3 3 3 M10 8 H16 M10 12 H14 M11 17 H22 Q22 21 19 21 H17 Q13 21 11 17"
    "eye","hidden"->"M2 12 Q12 -3 22 12 Q12 27 2 12 M9 12 A3 3 0 1 1 15 12 A3 3 0 1 1 9 12"+if(id=="hidden") " M3 3 L21 21" else ""
    "windows"->"M3 3 H10 V10 H3 Z M14 3 H21 V10 H14 Z M3 14 H10 V21 H3 Z M14 14 H21 V21 H14 Z"
    "linux"->"M3 3 H21 V10 H3 Z M3 14 H21 V21 H3 Z M7 6.5 H8 M7 17.5 H8"
    "ios"->"M8 2 H16 Q19 2 19 5 V19 Q19 22 16 22 H8 Q5 22 5 19 V5 Q5 2 8 2 M11 18 H13"
    "android"->"M4 12 A8 8 0 0 1 20 12 Z M7 6 L5 3 M17 6 L19 3 M9 9 H9.1 M15 9 H15.1 M4 15 H20 V19 H4 Z M8 19 V22 M16 19 V22"
    else->"M2 4 H22 V17 H2 Z M8 21 H16 M12 17 V21"
  }
  ImageVector.Builder(defaultWidth=androidx.compose.ui.unit.Dp(24f),defaultHeight=androidx.compose.ui.unit.Dp(24f),
    viewportWidth=24f,viewportHeight=24f).apply {
      addPath(PathParser().parsePathString(lines).toNodes(),stroke=SolidColor(Color.Black),
        strokeLineWidth=1.65f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round)
  }.build()
}
