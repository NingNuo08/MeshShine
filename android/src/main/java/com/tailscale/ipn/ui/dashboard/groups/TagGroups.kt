package com.tailscale.ipn.ui.dashboard.groups

import java.security.MessageDigest

/** Profile and control-server scoped display metadata; no IP, DNS name or tag is inferred. */
internal data class GroupScope(
    val profile: String, val server: String, val self: String, val user: Long,
    val tailnet: String, val selfKey: String,
) {
  val ready: Boolean get() = profile.isNotBlank() && self.isNotBlank() && selfKey.isNotBlank()
  // Include the local profile and server; stable node IDs alone are not a cross-tailnet namespace.
  val storageId: String get() = hashParts(profile, server, self, user.toString(), tailnet)
}

internal data class GroupPeer(val id: String, val key: String, val name: String, val search: List<String>,
    val local: Boolean = false)
internal data class ReportedTags(val id: String, val key: String, val tags: List<String>?)
internal data class VerifiedTags(val scope: GroupScope, val peers: Map<String, ReportedTags>)

internal sealed interface DeviceGroup {
  data object Local : DeviceGroup
  data object Favorites : DeviceGroup
  data object All : DeviceGroup
  data object NoTags : DeviceGroup
  data object Unavailable : DeviceGroup
  data class Tag(val value: String) : DeviceGroup
}

internal fun DeviceGroup.stableKey(): String = when (this) {
  DeviceGroup.Local -> "local"
  DeviceGroup.Favorites -> "favorites"
  DeviceGroup.All -> "all"
  DeviceGroup.NoTags -> "untagged"
  DeviceGroup.Unavailable -> "unavailable"
  is DeviceGroup.Tag -> "tag:" + hashParts(value)
}

internal data class DeviceSection(val group: DeviceGroup, val ids: List<String>) {
  fun rowKey(id: String) = "groups:" + group.stableKey() + ":" + hashParts(id)
}

internal data class TagDirectory(
    val sections: List<DeviceSection>, val visibleCount: Int,
)

internal fun hashParts(vararg values: String): String {
  val md = MessageDigest.getInstance("SHA-256")
  values.forEach { value ->
    val bytes = value.toByteArray(Charsets.UTF_8)
    val size = bytes.size
    md.update(byteArrayOf((size ushr 24).toByte(), (size ushr 16).toByte(),
        (size ushr 8).toByte(), size.toByte()))
    md.update(bytes)
  }
  val hex = "0123456789abcdef"
  return md.digest().joinToString("") { b ->
    val v = b.toInt() and 255
    "${hex[v ushr 4]}${hex[v and 15]}"
  }
}

private fun tagsFor(scope: GroupScope?, tags: VerifiedTags?, peer: GroupPeer): List<String>? {
  if (scope?.ready != true || tags?.scope != scope || peer.key.isBlank()) return null
  val row = tags.peers[peer.id] ?: return null
  if (row.id != peer.id || row.key != peer.key) return null
  // A successfully matched LocalAPI status row can omit the nullable Tags field when empty.
  // Invalid non-null tag values are not silently converted to a confirmed empty group.
  val values = row.tags.orEmpty()
  if (values.any { !it.startsWith("tag:") || it.length <= 4 ||
          it.any { c -> c.isWhitespace() || c.isISOControl() } }) return null
  return values.distinct().sorted()
}

/** This function only receives the CURRENT, already policy-filtered roster. Status never creates rows.
 * A real multi-tag device is included in each matching group; favorites are pinned once, removed
 * from the lower sections (as the existing upstream peerSets.withPinnedSection does).
 * Counts refer to distinct visible devices, never sum the number of displayed memberships.
 */
internal fun buildTagDirectory(
    scope: GroupScope?, roster: List<GroupPeer>, tags: VerifiedTags?, favorites: Set<String>,
    query: String, byTag: Boolean, masked: Boolean,
): TagDirectory {
  val usable = scope?.ready == true && !masked
  val peerTags = roster.filter { it.id.isNotBlank() }.distinctBy { it.id }.map { peer ->
    peer to if (usable) tagsFor(scope, tags, peer) else null
  }
  val search = if (masked) "" else query.trim()
  val visible = peerTags.filter { (peer, labels) -> search.isEmpty() ||
      peer.name.contains(search, true) || peer.search.any { it.contains(search, true) } ||
      labels.orEmpty().any { it.contains(search, true) } }
  if (!usable) return TagDirectory(
      visible.takeIf { it.isNotEmpty() }?.let {
        listOf(DeviceSection(DeviceGroup.All, it.map { (peer, _) -> peer.id }))
      }.orEmpty(), visible.size)
  val sections = mutableListOf<DeviceSection>()
  fun add(group: DeviceGroup, ids: List<String>) {
    if (ids.isNotEmpty()) sections += DeviceSection(group, ids)
  }
  add(DeviceGroup.Local, visible.filter { it.first.local }.map { it.first.id })
  val peers = visible.filterNot { it.first.local }
  add(DeviceGroup.Favorites, peers.filter { it.first.id in favorites }.map { it.first.id })
  val remaining = peers.filterNot { it.first.id in favorites }
  if (!byTag) add(DeviceGroup.All, remaining.map { it.first.id })
  else {
    val named = sortedMapOf<String, MutableList<String>>()
    val noTags = mutableListOf<String>()
    val unconfirmed = mutableListOf<String>()
    remaining.forEach { (peer, labels) ->
      when {
        labels == null -> unconfirmed += peer.id
        labels.isEmpty() -> noTags += peer.id
        else -> labels.forEach { tag -> named.getOrPut(tag) { mutableListOf() } += peer.id }
      }
    }
    named.forEach { (tag, ids) -> add(DeviceGroup.Tag(tag), ids) }
    add(DeviceGroup.NoTags, noTags)
    add(DeviceGroup.Unavailable, unconfirmed)
  }
  return TagDirectory(sections, visible.size)
}

internal const val MAX_COLLAPSED_SECTIONS = 256
internal fun toggleCollapsed(collapsed: Set<String>, group: DeviceGroup): Set<String> {
  val key = group.stableKey()
  return if (key in collapsed) collapsed - key
  else if (collapsed.size < MAX_COLLAPSED_SECTIONS) collapsed + key
  else collapsed // Never evict a different section's explicit user choice.
}
