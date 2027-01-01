package com.tailscale.ipn.ui

import com.tailscale.ipn.ui.dashboard.groups.*
import com.tailscale.ipn.ui.dashboard.StatusSample
import com.tailscale.ipn.ui.dashboard.TagStatusSample
import com.tailscale.ipn.ui.dashboard.TagStatusPeer
import com.tailscale.ipn.ui.model.IpnLocal
import com.tailscale.ipn.ui.model.IpnState
import com.tailscale.ipn.ui.model.Netmap
import com.tailscale.ipn.ui.model.Tailcfg
import com.tailscale.ipn.ui.util.PeerSet
import org.junit.Assert.*
import org.junit.Test

class TagGroupSourceTest {
  private val self = Tailcfg.Node(StableID = "self", Key = "nodekey:self", User = 13)
  private val device = Tailcfg.Node(StableID = "peer", Key = "nodekey:peer")
  private val hidden = Tailcfg.Node(StableID = "hidden", Key = "nodekey:hidden")
  private val netmap = Netmap.NetworkMap(SelfNode = self, Peers = listOf(device, hidden),
      Domain = "example.ts.net", UserProfiles = emptyMap(), TKAEnabled = false)
  private val profile = IpnLocal.LoginProfile("p", "display", "profilekey", Tailcfg.UserProfile(),
      LocalUserID = "local-user", ControlURL = "https://example.invalid")
  private val scope = groupScope(profile, netmap)!!
  private val own = IpnState.PeerStatus(ID = self.StableID, UserID = self.User, PublicKey = self.Key)
  private val row = IpnState.PeerStatus(ID = device.StableID, PublicKey = device.Key, Tags = listOf("tag:real"))
  private val status = IpnState.Status(BackendState = "Running", Self = own,
      Peer = mapOf(device.Key to row))

  @Test fun realStatusTagsMustMatchSelfAndEveryPeerIdentity() {
    val observed = verifiedGroupTags(scope, status)!!
    assertEquals(listOf("tag:real"), observed.peers["peer"]!!.tags)
    assertNull(verifiedGroupTags(scope, status.copy(BackendState = "Starting")))
    assertNull(verifiedGroupTags(scope, status.copy(Self = null)))
    assertNull(verifiedGroupTags(scope, status.copy(Self = own.copy(UserID = 99))))
    assertNull(verifiedGroupTags(scope, status.copy(Self = own.copy(PublicKey = "different-key"))))
    assertTrue(verifiedGroupTags(scope, status.copy(Peer = mapOf("other" to row)))!!.peers.isEmpty())
    val ambiguous = status.copy(Peer = status.Peer!! + ("key2" to row.copy(PublicKey = "key2")))
    assertTrue(verifiedGroupTags(scope, ambiguous)!!.peers.isEmpty())
  }

  @Test fun tagEvidenceMustBeFromNewForegroundSampleAndMatchingIdentity() {
    val tags = TagStatusSample("Running", TagStatusPeer(self.StableID,self.Key,self.User),
        mapOf(device.Key to TagStatusPeer(device.StableID,device.Key,Tags=listOf("tag:real"))))
    val observed = StatusSample(120L,self.StableID,emptyMap(),110L,tags)
    assertTrue(eligibleTagSnapshot(observed,100L))
    assertFalse(eligibleTagSnapshot(observed,110L))
    assertFalse(eligibleTagSnapshot(observed,111L))
    assertFalse(eligibleTagSnapshot(observed.copy(requestedAt=121L),110L))
    assertFalse(eligibleTagSnapshot(observed.copy(tagStatus=null),100L))
    assertEquals(listOf("tag:real"),verifiedGroupTagSample(scope,tags)!!.peers["peer"]!!.tags)
    assertNull(verifiedGroupTagSample(scope,tags.copy(Self=tags.Self!!.copy(PublicKey="stale"))))
  }

  @Test fun newStatusNeverAddsHiddenOrStalePeerToCategorizedRoster() {
    val group = PeerSet(13L, null, listOf(self, device, device.copy(Key = "older-key")))
    assertEquals(setOf("self", "peer"), visibleGroupNodes(netmap, listOf(group)).map { it.StableID }.toSet())
    val stale = group.copy(nodes = listOf(device.copy(Key = "older-key")))
    assertTrue(visibleGroupNodes(netmap, listOf(stale)).isEmpty())
    assertNull(groupScope(profile.copy(ID = ""), netmap))
    assertNull(groupScope(profile, netmap.copy(SelfNode = self.copy(Key = ""))))
    assertNull(groupScope(null, netmap))
  }
}
