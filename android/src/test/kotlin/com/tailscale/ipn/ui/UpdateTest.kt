package com.tailscale.ipn.ui

import com.tailscale.ipn.ui.dashboard.newerRelease
import com.tailscale.ipn.ui.dashboard.newerReleaseAsset
import com.tailscale.ipn.ui.dashboard.MAX_UPDATE_BYTES
import com.tailscale.ipn.ui.dashboard.releasePage
import com.tailscale.ipn.ui.dashboard.shouldNotifyRelease
import org.junit.Assert.*
import org.junit.Test

class UpdateTest {
  private fun apk(
      version: String,
      name: String = "MeshShine-$version.apk",
      state: String = "uploaded",
      size: Long = 108084663,
      url: String = "https://github.com/NingNuo08/MeshShine/releases/download/v$version/$name",
      digest: String = "sha256:" + "a".repeat(64),
  ): String = """{"name":"$name","state":"$state","size":$size,"browser_download_url":"$url","digest":"$digest"}"""

  private fun checkTag(
      tag: String,
      preview: Boolean = false,
      draft: Boolean = false,
      asset: String = apk(tag.removePrefix("v")),
  ) = newerRelease("""{"tag_name":"$tag","draft":$draft,"prerelease":$preview,"assets":[$asset]}""", "1.9.9")

  @Test fun comparesNumbers() {
    assertEquals("1.10.0", checkTag("v1.10.0"))
    assertEquals("2.0.0", checkTag("v2.0.0"))
    assertNull(checkTag("v1.9.9"))
    assertNull(checkTag("v1.8.10"))
  }

  @Test fun rejectsUnexpectedTags() {
    for (tag in listOf("zh-1.106.7-3", "v2.0.0/other", "v2.0.0-rc", "v2.01.0", "2.0.0")) {
      assertTrue(runCatching { checkTag(tag) }.isFailure)
    }
    assertTrue(runCatching { checkTag("v2.0.0", preview = true) }.isFailure)
    assertTrue(runCatching { checkTag("v2.0.0", draft = true) }.isFailure)
  }

  @Test fun doesNotOfferAReleaseUntilItsMatchingApkIsUploaded() {
    assertTrue(runCatching { checkTag("v2.0.0", asset = "") }.isFailure)
    for (asset in listOf(
        apk("2.0.0", state = "starter"),
        apk("2.0.0", size = 0),
        apk("2.0.0", name = "Tailscale-ZH-2.0.0.apk"),
        apk("1.9.9"),
        apk("2.0.0", digest = "sha256:invalid"),
        apk("2.0.0", url = "https://example.invalid/meshshine.apk"),
        apk("2.0.0", url = "https://github.com/NingNuo08/tailscale-android-zh/releases/download/v2.0.0/MeshShine-2.0.0.apk"),
    )) assertTrue(runCatching { checkTag("v2.0.0", asset = asset) }.isFailure)
    assertEquals("2.0.0", checkTag("v2.0.0", asset = apk("2.0.0")))
  }

  @Test fun extractsImmutableAssetAndRejectsAmbiguousOrOversizedRelease() {
    val candidate=apk("2.0.0",digest="sha256:"+"A".repeat(64),size=123456)
    fun read(list:String)=newerReleaseAsset(
        """{"tag_name":"v2.0.0","draft":false,"prerelease":false,"assets":[$list]}""","1.9.9")
    val found=read(candidate)!!
    assertEquals("2.0.0",found.version)
    assertEquals(123456L,found.size)
    assertEquals("a".repeat(64),found.sha256)
    assertEquals("https://github.com/NingNuo08/MeshShine/releases/download/v2.0.0/MeshShine-2.0.0.apk",found.url)
    assertTrue(runCatching { read("$candidate,$candidate") }.isFailure)
    assertTrue(runCatching { read(apk("2.0.0",size=MAX_UPDATE_BYTES+1)) }.isFailure)
  }

  @Test fun allowsOnlyStrictlyNewVersionsToNotifyOnce() {
    assertTrue(shouldNotifyRelease("1.2.4", "1.2.5", null, true, true))
    assertFalse(shouldNotifyRelease("1.2.4", "1.2.5", "1.2.5", true, true))
    assertFalse(shouldNotifyRelease("1.2.4", "1.2.5", "1.2.6", true, true))
    assertTrue(shouldNotifyRelease("1.2.4", "1.2.6", "1.2.5", true, true))
    assertFalse(shouldNotifyRelease("1.2.6", "1.2.6", "1.2.5", true, true))
    assertFalse(shouldNotifyRelease("1.2.6", "1.2.5", null, true, true))
    assertTrue(shouldNotifyRelease("1.2.4", "1.2.5", "invalid-preference", true, true))
  }

  @Test fun disabledOrDeniedNotificationPermissionsSuppressReminder() {
    assertFalse(shouldNotifyRelease("1.2.4", "1.2.5", null, false, true))
    assertFalse(shouldNotifyRelease("1.2.4", "1.2.5", null, true, false))
    assertFalse(shouldNotifyRelease("1.2.4", "1.2.5", null, false, false))
  }

  @Test fun releaseLinksAlwaysUseRenamedRepositoryAndCanonicalTag() {
    assertEquals("https://github.com/NingNuo08/MeshShine/releases/tag/v1.2.5", releasePage("1.2.5"))
    assertTrue(runCatching { releasePage("1.2.5/other") }.isFailure)
  }
}
