package com.tailscale.ipn.ui.dashboard

import android.app.Notification
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import com.tailscale.ipn.R

/**
 * Presentation metadata only. Increment when replacing notification artwork. A version marker is
 * necessary even when integer resource IDs are incidentally unchanged across an APK upgrade.
 */
internal object NotificationBrand {
  private const val KEY = "com.tailscale.ipn.zh.NOTICE_ARTWORK"
  private const val VERSION = "meshshine-m-badge-resource-v2"

  private fun extras() = Bundle().apply { putString(KEY, VERSION) }
  private fun badge(context: Context) = Icon.createWithResource(context, R.drawable.mesh_notice_badge)

  fun apply(context: Context, builder: NotificationCompat.Builder, connected: Boolean): NotificationCompat.Builder =
      builder.setSmallIcon(statusNoticeIcon(connected))
          .setLargeIcon(badge(context))
          .addExtras(extras())

  fun apply(context: Context, builder: Notification.Builder, connected: Boolean): Notification.Builder =
      builder.setSmallIcon(statusNoticeIcon(connected))
          .setLargeIcon(badge(context))
          .addExtras(extras())

  private fun resourceId(context: Context, icon: Icon?): Int? {
    // IconCompat exposes compatible resource inspection on the application's API 26+ range.
    if (icon == null) return null
    return try {
      val compat = IconCompat.createFromIcon(context, icon)
      if (compat.type == IconCompat.TYPE_RESOURCE && compat.resPackage == context.packageName)
        compat.resId else null
    } catch (_: RuntimeException) {
      null
    }
  }

  private fun hasResource(context: Context, icon: Icon?, id: Int): Boolean =
      resourceId(context, icon) == id

  fun isCurrent(context: Context, notification: Notification, connected: Boolean): Boolean =
      notification.extras.getString(KEY) == VERSION &&
          hasResource(context, notification.smallIcon, statusNoticeIcon(connected)) &&
          hasResource(context, notification.getLargeIcon(), R.drawable.mesh_notice_badge)

  /** Legacy notices may not have a tracked style. Preserve the disconnected title/mask when known. */
  fun connectedStyle(context: Context, notification: Notification): Boolean {
    val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    if (title == context.getString(R.string.not_connected)) return false
    if (title == context.getString(R.string.connected)) return true
    val id = resourceId(context, notification.smallIcon)
    if (id == R.drawable.mesh_notice_disconnected) return false
    // Detect an inherited legacy mask by its existing entry name; never publish that resource.
    val oldName = id?.let { runCatching { context.resources.getResourceEntryName(it) }.getOrNull() }
    return oldName != "ic_notification_disabled"
  }
}
