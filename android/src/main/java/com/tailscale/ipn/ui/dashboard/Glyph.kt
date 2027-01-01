package com.tailscale.ipn.ui.dashboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.*
import java.util.Locale

/** OS is an upstream field, not a hostname or an inferred form factor. */
internal fun deviceGlyphId(os: String?): String = when (os?.trim()?.lowercase(Locale.ROOT)) {
  "android" -> "android"
  "ios", "iphoneos", "ipados", "ipad" -> "ios"
  "windows", "win32" -> "windows"
  "macos", "darwin", "mac os", "mac os x", "osx" -> "computer"
  "chromeos", "chromiumos", "chrome os" -> "computer"
  "linux", "freebsd", "openbsd", "netbsd" -> "linux"
  "tvos", "androidtv", "android tv", "tv" -> "tv"
  else -> "unknown"
}

/** Only the current device has authoritative Android feature data. */
internal fun currentAndroidGlyph(isTv: Boolean, isPc: Boolean): String =
    if (isTv) "tv" else if (isPc) "computer" else "android"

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
    "android"->"M7 2 H17 Q20 2 20 5 V19 Q20 22 17 22 H7 Q4 22 4 19 V5 Q4 2 7 2 M10 4.5 H14 M10 19 H14"
    "computer"->"M2 4 H22 V17 H2 Z M8 21 H16 M12 17 V21"
    "tv"->"M3 5 H21 Q22 5 22 6 V17 Q22 18 21 18 H3 Q2 18 2 17 V6 Q2 5 3 5 M7 21 L9 18 M17 21 L15 18"
    // Generic connected endpoint, not a monitor or inferred device type.
    else->"M7 3 H17 L21 7 V17 L17 21 H7 L3 17 V7 Z M12 8 A4 4 0 1 1 12 16 A4 4 0 1 1 12 8"
  }
  ImageVector.Builder(defaultWidth=androidx.compose.ui.unit.Dp(24f),defaultHeight=androidx.compose.ui.unit.Dp(24f),
    viewportWidth=24f,viewportHeight=24f).apply {
      addPath(PathParser().parsePathString(lines).toNodes(),stroke=SolidColor(Color.Black),
        strokeLineWidth=1.65f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round)
  }.build()
}
