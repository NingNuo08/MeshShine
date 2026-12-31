package com.tailscale.ipn.ui

import com.tailscale.ipn.ui.dashboard.newerRelease
import org.junit.Assert.*
import org.junit.Test

class UpdateTest {
  private fun checkTag(tag: String, preview: Boolean = false) =
      newerRelease("""{"tag_name":"$tag","draft":false,"prerelease":$preview}""", "1.9.9")

  @Test fun comparesNumbers() {
    assertEquals("1.10.0", checkTag("v1.10.0"))
    assertEquals("2.0.0", checkTag("v2.0.0"))
    assertNull(checkTag("v1.9.9"))
    assertNull(checkTag("v1.8.10"))
  }

  @Test fun rejectsUnexpectedTags() {
    for (tag in listOf("zh-1.106.7-3", "v2.0.0/other", "v2.0.0-rc", "v2.01.0")) {
      assertTrue(runCatching { checkTag(tag) }.isFailure)
    }
    assertTrue(runCatching { checkTag("v2.0.0", true) }.isFailure)
  }
}
