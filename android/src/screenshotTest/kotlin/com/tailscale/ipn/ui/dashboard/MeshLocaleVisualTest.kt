package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.theme.AppTheme

// Use the production permission panel, not hand-drawn sample text. Checking a distinctive
// translation prevents a blank/English fallback screenshot from silently becoming a golden.
@Composable
private fun LocalePanel(expected: String) {
    val label = stringResource(R.string.mesh_update_install)
    val tags = androidx.compose.ui.platform.LocalConfiguration.current.locales.toLanguageTags()
    check(label == expected) { "Incorrect resource selection for [$tags]: expected [$expected], got [$label]" }
    val asset = ReleaseAsset("1.4.1", 1024L, "a".repeat(64))
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
                UpdateDownloadPanel(
                    ClientUpdateState(asset = asset, stage = UpdateStage.Ready, bytes = 1024,
                        message = R.string.mesh_update_allow_install), {}, {}, {}, {})
            }
        }
    }
}

@PreviewTest @Preview(widthDp=320, heightDp=820, locale="de", fontScale=2f)
@Composable fun LocaleGermanNarrow() = LocalePanel("Update installieren")
@PreviewTest @Preview(widthDp=320, heightDp=820, locale="es", fontScale=1.5f)
@Composable fun LocaleSpanishNarrow() = LocalePanel("Instalar actualización")
@PreviewTest @Preview(widthDp=320, heightDp=820, locale="pt-rBR", fontScale=1.5f)
@Composable fun LocaleBrazilianNarrow() = LocalePanel("Instalar atualização")
@PreviewTest @Preview(widthDp=320, heightDp=820, locale="ja", fontScale=1.5f)
@Composable fun LocaleJapaneseNarrow() = LocalePanel("更新をインストール")
@PreviewTest @Preview(widthDp=320, heightDp=820, locale="ko", fontScale=1.5f)
@Composable fun LocaleKoreanNarrow() = LocalePanel("업데이트 설치")
@PreviewTest @Preview(widthDp=320, heightDp=820, locale="zh-rTW", fontScale=1.5f)
@Composable fun LocaleTraditionalTaiwan() = LocalePanel("安裝更新")
@PreviewTest @Preview(widthDp=320, heightDp=820, locale="zh-rHK", fontScale=1.5f)
@Composable fun LocaleTraditionalHongKong() = LocalePanel("安裝更新")
