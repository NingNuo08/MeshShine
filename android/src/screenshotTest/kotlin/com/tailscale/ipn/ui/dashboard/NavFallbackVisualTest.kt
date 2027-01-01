package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.tailscale.ipn.ui.theme.AppTheme

/** Real production composable in Layoutlib's static tier. No claim about GPU motion/optics. */
@Composable
private fun NavFallbackPreview(dark: Boolean, compact: Boolean, tab: Int) {
  AppTheme(useDarkTheme = dark) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center) {
      LiquidNav(rememberLayerBackdrop(), tab, compact, rememberMeshNavTier(),
          Modifier.padding(horizontal = 12.dp), {})
    }
  }
}

@PreviewTest
@Preview(widthDp = 360, heightDp = 84, locale = "zh-rCN", showBackground = true)
@Composable fun NavFallbackDark() { NavFallbackPreview(true, false, 1) }

@PreviewTest
@Preview(widthDp = 320, heightDp = 130, fontScale = 2f, locale = "en", showBackground = true)
@Composable fun NavFallbackLightLargeFont() { NavFallbackPreview(false, false, 3) }

@PreviewTest
@Preview(widthDp = 320, heightDp = 72, locale = "ar", showBackground = true)
@Composable fun NavFallbackCompactRtl() {
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    NavFallbackPreview(true, true, 0)
  }
}
