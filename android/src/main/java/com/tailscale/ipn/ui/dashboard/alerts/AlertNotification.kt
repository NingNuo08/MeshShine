package com.tailscale.ipn.ui.dashboard.alerts

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.tailscale.ipn.MainActivity
import com.tailscale.ipn.R

/** Independent from, and never replaces or modifies, the foreground VPN channel. */
internal object AlertNotification {
  private const val CHANNEL = "meshshine-device-alerts-v1"
  private const val TAG = "meshshine-watched-devices"
  private const val ID = 7140

  fun permitted(context: Context): Boolean = try {
    val grant = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    val enabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
    val manager = context.getSystemService(NotificationManager::class.java)
    grant && enabled && manager != null &&
        manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
  } catch (_: RuntimeException) { false }

  fun cancel(context: Context) {
    try { NotificationManagerCompat.from(context).cancel(TAG, ID) } catch (_: RuntimeException) {}
  }

  @SuppressLint("MissingPermission")
  fun publish(context: Context, changes: List<WatchedChange>) {
    if (changes.isEmpty() || !permitted(context)) return
    try {
      val manager = context.getSystemService(NotificationManager::class.java) ?: return
      manager.createNotificationChannel(NotificationChannel(CHANNEL,
          context.getString(R.string.alert_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
        description = context.getString(R.string.alert_channel_description)
        lockscreenVisibility = NotificationCompat.VISIBILITY_SECRET
      })
      if (!permitted(context)) return
      val pending = PendingIntent.getActivity(context, ID,
          Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
          PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
      val title = context.getString(R.string.alert_title)
      val body = context.getString(R.string.alert_notice_body,
          changes.count { it.online }, changes.count { !it.online })
      // Do not put peer IDs, names, IPs, account or access details in text, extras or intent.
      val notice = NotificationCompat.Builder(context, CHANNEL)
          .setSmallIcon(R.drawable.mesh_notice_connected)
          .setVisibility(NotificationCompat.VISIBILITY_SECRET)
          .setCategory(NotificationCompat.CATEGORY_STATUS)
          .setContentTitle(title)
          .setContentText(body)
          .setOnlyAlertOnce(true)
          .setAutoCancel(true)
          .setContentIntent(pending)
          .build()
      NotificationManagerCompat.from(context).notify(TAG, ID, notice)
    } catch (_: RuntimeException) {
      // Application/VPN availability must not depend on a notification operation.
    }
  }

  fun openSettings(context: Context) {
    try {
      context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
          .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: RuntimeException) {}
  }
}
