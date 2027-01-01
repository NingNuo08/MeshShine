// Copyright (c) Tailscale Inc & AUTHORS
// SPDX-License-Identifier: BSD-3-Clause

package com.tailscale.ipn.ui.view

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.tailscale.ipn.BuildConfig
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.Links
import com.tailscale.ipn.ui.components.Header
import com.tailscale.ipn.ui.util.AndroidTVUtil
import com.tailscale.ipn.ui.dashboard.ClientUpdates
import com.tailscale.ipn.ui.dashboard.BrandMark

@Composable
fun AboutView(backToSettings: () -> Unit) {
  AboutContent(backToSettings) { ClientUpdates() }
}

/** Same About surface for live client and deterministic update-state host previews. */
@Composable
internal fun AboutContent(backToSettings: () -> Unit, updates: @Composable () -> Unit) {
  val localClipboardManager = LocalClipboardManager.current

  Scaffold(
      topBar = {
        Header(
            R.string.about_view_header,
            onBack = backToSettings,
            isTv = if(LocalInspectionMode.current) false else AndroidTVUtil.isAndroidTV(),
        )
      }
  ) { innerPadding ->
    Column(
        verticalArrangement =
            Arrangement.spacedBy(space = 20.dp, alignment = Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier =
            Modifier.fillMaxWidth()
                .fillMaxHeight()
                .padding(innerPadding)
                .padding(horizontal=24.dp)
                .verticalScroll(rememberScrollState()),
    ) {
      BrandMark(Modifier.width(76.dp).height(76.dp), framed=false)

      Column(
          verticalArrangement =
              Arrangement.spacedBy(space = 2.dp, alignment = Alignment.CenterVertically),
          horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Text(
            stringResource(R.string.client_title),
            fontWeight = FontWeight.SemiBold,
            fontSize = MaterialTheme.typography.titleLarge.fontSize,
            textAlign = TextAlign.Center,
        )
        val versions = stringResource(R.string.client_versions, BuildConfig.VERSION_NAME, BuildConfig.CORE_VERSION)
        Text(
            versions,
            modifier = Modifier.clickable { localClipboardManager.setText(AnnotatedString(versions)) },
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        updates()
      }

      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        OpenURLButton(stringResource(R.string.acknowledgements), Links.LICENSES_URL)
        OpenURLButton(stringResource(R.string.privacy_policy), Links.PRIVACY_POLICY_URL)
        OpenURLButton(stringResource(R.string.terms_of_service), Links.TERMS_URL)
      }

      Text(
          stringResource(R.string.about_view_footnotes),
          fontWeight = FontWeight.Normal,
          fontSize = MaterialTheme.typography.labelMedium.fontSize,
          textAlign = TextAlign.Center,
      )
    }
  }
}

@Preview
@Composable
fun AboutPreview() {
  AboutView({})
}
