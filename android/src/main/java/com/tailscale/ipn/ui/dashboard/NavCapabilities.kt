package com.tailscale.ipn.ui.dashboard

import android.animation.ValueAnimator
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat

@Composable
internal fun rememberMeshNavTier(): NavOptics.Tier {
  if (LocalInspectionMode.current) return NavOptics.Tier.Static
  val app = LocalContext.current.applicationContext
  val view = LocalView.current
  val pm = remember(app) { app.getSystemService(PowerManager::class.java) }
  val lowRam = remember(app) { app.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true }
  var saving by remember(pm) { mutableStateOf(pm?.isPowerSaveMode == true) }
  DisposableEffect(app, pm) {
    val receiver = object : BroadcastReceiver() {
      override fun onReceive(context: Context?, intent: Intent?) { saving = pm?.isPowerSaveMode == true }
    }
    ContextCompat.registerReceiver(app, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
        ContextCompat.RECEIVER_NOT_EXPORTED)
    saving = pm?.isPowerSaveMode == true
    onDispose { app.unregisterReceiver(receiver) }
  }
  return NavOptics.tier(Build.VERSION.SDK_INT, view.isHardwareAccelerated, false, lowRam, saving)
}

@Composable
internal fun rememberMeshNavMotion(): Boolean {
  if (LocalInspectionMode.current) return false
  val resolver = LocalContext.current.contentResolver
  var enabled by remember(resolver) { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
  DisposableEffect(resolver) {
    val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
      override fun onChange(selfChange: Boolean) { enabled = ValueAnimator.areAnimatorsEnabled() }
    }
    resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
    enabled = ValueAnimator.areAnimatorsEnabled()
    onDispose { resolver.unregisterContentObserver(observer) }
  }
  return enabled
}
