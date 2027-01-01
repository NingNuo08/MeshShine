// Copyright (c) Tailscale Inc & AUTHORS
// SPDX-License-Identifier: BSD-3-Clause

package com.tailscale.ipn.ui.view

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tailscale.ipn.ui.dashboard.BrandMark

/** Compatibility name for the upstream loading composable; renders MeshShine's brand.
 * Animation is owned by Compose and stops when removed from composition.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun TailscaleLogoView(
    animated: Boolean = false,
    usesOnBackgroundColors: Boolean = false,
    modifier: Modifier,
) {
  Box(modifier, contentAlignment = Alignment.Center) {
    BrandMark(Modifier.fillMaxSize(if (animated) .72f else 1f))
    if (animated) {
      CircularProgressIndicator(
          modifier = Modifier.fillMaxSize(),
          color = MaterialTheme.colorScheme.tertiary,
          strokeWidth = 2.dp,
      )
    }
  }
}
