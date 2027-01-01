package com.tailscale.ipn.ui.dashboard

import android.content.Context
import com.tailscale.ipn.R

/** The existing preference is shared by the dashboard, widget and notification presentation. */
internal object DetailPrivacy {
  private fun preferences(context: Context) = context.getSharedPreferences("pulse", Context.MODE_PRIVATE)

  fun isHidden(context: Context): Boolean = preferences(context).getBoolean("hide", false)

  fun setHidden(context: Context, hide: Boolean) {
    preferences(context).edit().putBoolean("hide", hide).apply()
  }
}

/** Full text stays in process memory; only the selected variant is sent to Android. */
internal data class StatusNoticeText(val normal: String?, val hidden: String?) {
  fun render(masked: Boolean): String? = if (masked) hidden else normal
}

internal fun connectionNoticeText(
    running: Boolean,
    exitNodeName: String?,
    hiddenName: String,
    formatExitName: (String) -> String,
): StatusNoticeText {
  if (!running || exitNodeName == null) return StatusNoticeText(null, null)
  return StatusNoticeText(formatExitName(exitNodeName), formatExitName(hiddenName))
}

internal fun exitFailureNoticeText(error: String, generic: String): StatusNoticeText =
    StatusNoticeText(error, generic)

/** A marker identifies the publication, not the VPN, account, or hostname. */
internal data class PublishedStatusText(
    val marker: String, val text: StatusNoticeText, val connectedStyle: Boolean = true,
)

internal fun statusNoticeIcon(connectedStyle: Boolean): Int =
    if (connectedStyle) R.drawable.mesh_notice_connected else R.drawable.mesh_notice_disconnected

/**
 * Never replace a newer same-ID notice with an older one. An untracked notice surviving an
 * upgrade/process restart may be masked in place, but do not invent its original hidden text.
 */
internal fun statusTextForRefresh(
    activeMarker: String?,
    latest: PublishedStatusText?,
    activeText: String?,
    masked: Boolean,
    hiddenText: String,
    legacyConnectedStyle: Boolean = true,
    newMarker: () -> String,
): PublishedStatusText? {
  if (latest != null) return latest.takeIf { it.marker == activeMarker }
  if (!masked || activeText == null || activeText == hiddenText) return null
  return PublishedStatusText(newMarker(), StatusNoticeText(activeText, hiddenText), legacyConnectedStyle)
}

/** Brand migration has its own change trigger but never overrides a newer publication. */
internal fun statusNoticeRefreshNeeded(
    activeMarker: String?,
    latest: PublishedStatusText?,
    currentText: String?,
    targetText: String?,
    artworkCurrent: Boolean,
): Boolean =
    (latest == null || latest.marker == activeMarker) &&
        (currentText != targetText || !artworkCurrent)
