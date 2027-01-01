package com.tailscale.ipn.ui

import com.tailscale.ipn.ui.dashboard.groups.*
import org.junit.Assert.*
import org.junit.Test

class TagGroupsTest {
  private val scope = GroupScope("p", "https://headscale.example", "local", 5L, "mesh", "self-key")
  private val roster = listOf(
      GroupPeer("local", "self-key", "Phone", emptyList(), local = true),
      GroupPeer("a", "key-a", "NAS", listOf("example.test", "100.64.1.1")),
      GroupPeer("b", "key-b", "Laptop", emptyList()),
      GroupPeer("c", "key-c", "Desktop", emptyList()),
      GroupPeer("d", "key-d", "VM", emptyList()),
  )
  private val tags = VerifiedTags(scope, mapOf(
      "a" to ReportedTags("a", "key-a", listOf("tag:storage", "tag:prod", "tag:prod")),
      "b" to ReportedTags("b", "key-b", null),
      "c" to ReportedTags("c", "stale-key", listOf("tag:other")),
      "d" to ReportedTags("d", "key-d", emptyList()),
      "hidden" to ReportedTags("hidden", "hidden-key", listOf("tag:private")),
  ))
  private fun build(tagData: VerifiedTags? = tags, pinned: Set<String> = emptySet(), query: String = "",
      grouped: Boolean = true, masked: Boolean = false, owner: GroupScope? = scope) =
      buildTagDirectory(owner, roster, tagData, pinned, query, grouped, masked)
  private fun TagDirectory.ids(group: DeviceGroup) = sections.firstOrNull { it.group == group }?.ids.orEmpty()

  @Test fun realMultitagMembershipAndUnavailableAreDistinct() {
    val result = build()
    assertEquals(listOf("a"), result.ids(DeviceGroup.Tag("tag:prod")))
    assertEquals(listOf("a"), result.ids(DeviceGroup.Tag("tag:storage")))
    assertEquals(listOf("b", "d"), result.ids(DeviceGroup.NoTags))
    assertEquals(listOf("c"), result.ids(DeviceGroup.Unavailable))
    assertTrue(result.ids(DeviceGroup.Tag("tag:private")).isEmpty())
    assertEquals(5, result.visibleCount)
    val keys = result.sections.flatMap { group -> group.ids.map { group.rowKey(it) } }
    assertEquals(keys.size, keys.toSet().size)
    assertEquals(result, build())
  }

  @Test fun favoritesUseVisibleRosterAndRemainExclusiveLikeUpstreamPins() {
    val result = build(pinned = setOf("a", "b", "hidden", "local"))
    assertEquals(listOf("a", "b"), result.ids(DeviceGroup.Favorites))
    assertEquals(listOf("local"), result.ids(DeviceGroup.Local))
    assertTrue(result.ids(DeviceGroup.Tag("tag:prod")).isEmpty())
    assertEquals(listOf("d"), result.ids(DeviceGroup.NoTags))
    assertEquals(5, result.visibleCount)
    val flat = build(pinned = setOf("b"), grouped = false)
    assertEquals(listOf("b"), flat.ids(DeviceGroup.Favorites))
    assertEquals(listOf("a", "c", "d"), flat.ids(DeviceGroup.All))
  }

  @Test fun profileControlServerAndSelfIdentityMustMatchExactly() {
    for (other in listOf(scope.copy(profile = "q"), scope.copy(server = "https://other.example"),
        scope.copy(self = "other"), scope.copy(user = 8), scope.copy(tailnet = "else"), scope.copy(selfKey = "new-key"))) {
      assertEquals(listOf("a", "b", "c", "d"),
          build(tagData = tags.copy(scope = other)).ids(DeviceGroup.Unavailable))
    }
    val unknown = build(owner = null, pinned = setOf("a"))
    assertEquals(roster.map { it.id }, unknown.ids(DeviceGroup.All))
    assertTrue(unknown.ids(DeviceGroup.Favorites).isEmpty())
    assertNotEquals(scope.storageId, scope.copy(profile = "q").storageId)
    assertNotEquals(scope.storageId, scope.copy(server = "https://other.example").storageId)
    assertNotEquals(scope.storageId, scope.copy(self = "other").storageId)
    assertNotEquals(hashParts("ab", "c"), hashParts("a", "bc"))
    assertEquals(scope.storageId, scope.copy(selfKey = "rotation").storageId)
  }

  @Test fun maskedQueryCannotLeakTagOrPinNames() {
    val result = build(query = "tag:prod", masked = true, pinned = setOf("a", "c"))
    assertEquals(roster.map { it.id }, result.ids(DeviceGroup.All))
    assertEquals(1, result.sections.size)
  }

  @Test fun queryMatchesNamesAddressesAndVerifiedTags() {
    assertEquals(listOf("a"), build(query = "TAG:PROD").ids(DeviceGroup.Tag("tag:prod")))
    assertEquals(listOf("a"), build(query = "100.64.1").ids(DeviceGroup.Tag("tag:storage")))
    assertEquals(1, build(query = "Laptop").visibleCount)
    assertEquals(0, build(query = "tag:other").visibleCount)
    assertEquals(0, build(tagData = null, query = "tag:prod").visibleCount)
  }

  @Test fun malformedTagNeverBecomesConfirmedNoTags() {
    for (bad in listOf("tag:", "nas", "tag:has spaces", "tag:bad\nvalue")) {
      val altered = tags.copy(peers = tags.peers + ("a" to ReportedTags("a", "key-a", listOf(bad))))
      assertTrue("a" in build(tagData = altered).ids(DeviceGroup.Unavailable))
      assertFalse("a" in build(tagData = altered).ids(DeviceGroup.NoTags))
    }
  }

  @Test fun collapsedKeysAreStableOpaqueAndBounded() {
    val key = DeviceGroup.Tag("tag:private-team")
    val one = toggleCollapsed(emptySet(), key)
    assertEquals(1, one.size)
    assertFalse(one.single().contains("private-team"))
    assertEquals(emptySet<String>(), toggleCollapsed(one, key))
    var many = emptySet<String>()
    repeat(MAX_COLLAPSED_SECTIONS + 10) { i -> many = toggleCollapsed(many, DeviceGroup.Tag("tag:n$i")) }
    assertEquals(MAX_COLLAPSED_SECTIONS, many.size)
    assertEquals(many, toggleCollapsed(many, DeviceGroup.Tag("tag:new")))
  }
}
