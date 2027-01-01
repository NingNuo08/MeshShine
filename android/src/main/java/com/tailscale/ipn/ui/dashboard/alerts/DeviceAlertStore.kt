package com.tailscale.ipn.ui.dashboard.alerts

import android.content.Context

/** Single active scope, private app data, no raw peer labels/addresses or recorded observations.
 * MeshShine already disables platform backup. No notification history is persisted. */
internal class DeviceAlertStore(context: Context) {
  private val prefs = context.getSharedPreferences("meshshine-device-alerts", Context.MODE_PRIVATE)

  fun load(): AlertConfig? = try {
    val account = prefs.getString("account", null)
    val network = prefs.getString("network", null)
    if (account == null || network == null || !account.isAlertDigest() || !network.isAlertDigest()) null
    else AlertConfig(AlertScope(account, network), prefs.getBoolean("enabled", false),
        prefs.getBoolean("system", false),
        prefs.getStringSet("watch", emptySet()).orEmpty().filter { it.isAlertDigest() }
            .sorted().take(ALERT_LIMIT).toSet())
  } catch (_: RuntimeException) { null }

  fun save(value: AlertConfig?) {
    // Keep all fields in a single transaction, including account clearing.
    try {
      val transaction = prefs.edit().clear()
      if (value != null && (value.enabled || value.systemNotices || value.watched.isNotEmpty())) transaction.putString("account", value.scope.account)
          .putString("network", value.scope.network)
          .putBoolean("enabled", value.enabled)
          .putBoolean("system", value.systemNotices)
          .putStringSet("watch", value.watched.toSet())
      if (value == null) transaction.commit() else transaction.apply()
    } catch (_: RuntimeException) {
      // Failed persistence is fail-closed on rebind; it must not crash the app.
    }
  }
}
