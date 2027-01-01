package com.tailscale.ipn.ui

import android.content.SharedPreferences
import android.os.Bundle
import com.tailscale.ipn.mdm.MDMSetting
import com.tailscale.ipn.mdm.MDMSettings
import com.tailscale.ipn.mdm.SettingState
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class MDMConfiguredPresentationTest {
  @Test fun policyReloadMirrorIsConservativeAndReflectsUnknownKeys() {
    val previous = MDMSettings.isMDMConfigured
    val snapshot = MDMSettings.allSettings.map { it to it.flow.value }
    val prefs = lazy { mock<SharedPreferences>() }
    fun bundle(empty: Boolean): Bundle = mock<Bundle>().also { whenever(it.isEmpty).thenReturn(empty) }
    try {
      MDMSettings.loadFrom(prefs, bundle(true))
      assertFalse(MDMSettings.isMDMConfigured)
      assertFalse(MDMSettings.configuredFlow.value)
      val initialStamp = MDMSettings.unconfiguredPresentationRevision()!!
      // Even a restriction bundle with a future, unknown key turns off optional MeshShine features.
      MDMSettings.loadFrom(prefs, bundle(false))
      assertTrue(MDMSettings.isMDMConfigured)
      assertTrue(MDMSettings.configuredFlow.value)
      assertNull(MDMSettings.unconfiguredPresentationRevision())
      MDMSettings.loadFrom(prefs, bundle(true))
      assertFalse(MDMSettings.configuredFlow.value)
      assertNotEquals(initialStamp,MDMSettings.unconfiguredPresentationRevision())
      val failed = mock<Bundle>()
      whenever(failed.containsKey(org.mockito.kotlin.any())).thenThrow(IllegalStateException("bad fixture"))
      assertTrue(runCatching { MDMSettings.loadFrom(prefs,failed) }.isFailure)
      assertFalse(MDMSettings.isMDMConfigured) // Original policy decision was not changed.
      assertTrue(MDMSettings.configuredFlow.value) // Optional new UI fails closed.
    } finally {
      MDMSettings.loadFrom(prefs, bundle(!previous))
      snapshot.forEach { (setting,value) ->
        @Suppress("UNCHECKED_CAST")
        (setting as MDMSetting<Any?>).flow.value = value as SettingState<Any?>
      }
    }
  }
}
