package com.tailscale.ipn.ui.dashboard

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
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
  private const val VERSION = "meshshine-splice-single-icon-v4"

  private fun extras() = Bundle().apply { putString(KEY, VERSION) }
  // Android supplies its own app icon. A notification large icon would add an unnecessary
  // second M on OEM notification templates. Also clear inherited extras on recovered builders.
  private fun removeLegacyLargeIconExtras(extras: Bundle) {
    extras.remove(Notification.EXTRA_LARGE_ICON)
    extras.remove(Notification.EXTRA_LARGE_ICON_BIG)
  }

  @Suppress("UNUSED_PARAMETER")
  fun apply(context: Context, builder: NotificationCompat.Builder, connected: Boolean): NotificationCompat.Builder =
      builder.setSmallIcon(statusNoticeIcon(connected))
          .setLargeIcon(null as Bitmap?)
          .addExtras(extras())
          .also { removeLegacyLargeIconExtras(it.extras) }

  @Suppress("UNUSED_PARAMETER")
  fun apply(context: Context, builder: Notification.Builder, connected: Boolean): Notification.Builder =
      builder.setSmallIcon(statusNoticeIcon(connected))
          .setLargeIcon(null as Bitmap?)
          .addExtras(extras())
          .also { removeLegacyLargeIconExtras(it.extras) }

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

  // Native recoverBuilder can carry the pre-Icon bitmap field across OS upgrades. Clear the
  // public legacy fields on the newly built notification, not on a live notification or worker.
  @Suppress("DEPRECATION")
  fun clearInheritedLargeIcon(notification: Notification): Notification = notification.apply {
    largeIcon = null
    removeLegacyLargeIconExtras(extras)
  }

  internal fun currentArtwork(marker: String?, smallIconMatches: Boolean, hasLargeIcon: Boolean): Boolean =
      marker == VERSION && smallIconMatches && !hasLargeIcon

  @Suppress("DEPRECATION") // Legacy extras may contain either a bitmap or an Icon; inspect presence only.
  fun isCurrent(context: Context, notification: Notification, connected: Boolean): Boolean =
      currentArtwork(
          notification.extras.getString(KEY),
          hasResource(context, notification.smallIcon, statusNoticeIcon(connected)),
          notification.getLargeIcon() != null || notification.largeIcon != null ||
              notification.extras.get(Notification.EXTRA_LARGE_ICON) != null ||
              notification.extras.get(Notification.EXTRA_LARGE_ICON_BIG) != null,
      )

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
