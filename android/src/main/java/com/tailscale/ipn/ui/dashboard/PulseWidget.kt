package com.tailscale.ipn.ui.dashboard

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.tailscale.ipn.App
import com.tailscale.ipn.MainActivity
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.model.Ipn
import com.tailscale.ipn.ui.model.Tailcfg
import com.tailscale.ipn.ui.notifier.Notifier
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class PulseWidget : AppWidgetProvider() {
  override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
    refresh(context)
  }

  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != TEST) return super.onReceive(context, intent)
    if (busy || devices.isEmpty()) return refresh(context)
    val pending = goAsync()
    val selfId = account
    val snapshot = devices
    val batch = snapshot.filter { it.Online == true && it.primaryIPv4Address != null }
    if (batch.isEmpty()) { pending.finish(); return }
    busy = true
    refresh(context)
    CoroutineScope(Dispatchers.Main).launch {
      try {
        val results = batch.map { n ->
          async { n.StableID to measure(n) }
        }.awaitAll().toMap()
        if (devices.map { it.StableID to it.Online } == snapshot.map { it.StableID to it.Online } && selfId == account) {
          values = results
          time = SimpleDateFormat("HH:mm", Locale.ROOT).format(Date())
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        values = emptyMap()
        time = ""
      } finally {
        busy = false
        try { refresh(context) } finally { pending.finish() }
      }
    }
  }

  companion object {
    private const val TEST = "com.tailscale.ipn.zh.PING_WIDGET"
    private var devices = emptyList<Tailcfg.Node>()
    private var values = emptyMap<String, Double?>()
    private var time = ""
    private var busy = false
    private var connected = false
    private var exit: String? = null
    private var account: String? = null
    private var masked = false

    fun privacy(context: Context, hide: Boolean) {
      masked = hide
      context.getSharedPreferences("pulse", Context.MODE_PRIVATE).edit().putBoolean("hide", hide).apply()
      refresh(context)
    }

    fun observe(app: App) {
      masked = app.getSharedPreferences("pulse", Context.MODE_PRIVATE).getBoolean("hide", false)
      app.applicationScope.launch(Dispatchers.Main) {
        combine(Notifier.state, Notifier.netmap, Notifier.prefs, app.favoritesManager.favorites) {
            state, map, prefs, fav ->
          val id = prefs?.activeExitNodeID
          val running = state == Ipn.State.Running && map != null
          val peers = if (!running) emptyList() else map?.Peers.orEmpty()
              .filter { it.StableID == id || fav?.isFavoriteDevice(it.StableID) == true }
              .sortedByDescending { it.StableID == id }.take(2)
          Triple(map?.SelfNode?.StableID, id, running to peers)
        }.distinctUntilChanged().collect { (self, id, pair) ->
          val (running, peers) = pair
          if (self != account || id != exit || devices.map { it.StableID to it.Online } != peers.map { it.StableID to it.Online }) {
            time = ""
            values = emptyMap()
            account = self
          }
          devices = peers
          connected = running
          exit = id
          refresh(app)
        }
      }
    }

    private fun refresh(context: Context) {
      val manager = AppWidgetManager.getInstance(context) ?: return
      val ids = manager.getAppWidgetIds(ComponentName(context, PulseWidget::class.java)) ?: return
      if (ids.isEmpty()) return
      val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
      val views = RemoteViews(context.packageName, R.layout.pulse_widget)
      fun str(id: Int) = context.getString(id)
      views.setOnClickPendingIntent(R.id.pulse_root, PendingIntent.getActivity(context, 0,
          Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP), flags))
      views.setTextViewText(R.id.pulse_state, "●  " + str(if (connected) R.string.connected else R.string.pulse_off) + "   " + time)
      views.setTextViewText(R.id.pulse_test, str(if (busy) R.string.pulse_busy else R.string.pulse_ping))
      val canTest = devices.any { it.Online == true && it.primaryIPv4Address != null }
      views.setViewVisibility(R.id.pulse_test, if (canTest) android.view.View.VISIBLE else android.view.View.GONE)
      if (canTest) views.setOnClickPendingIntent(R.id.pulse_test,
          PendingIntent.getBroadcast(context, 1, Intent(context, PulseWidget::class.java).setAction(TEST), flags))
      fun row(index: Int, label: Int, detail: Int) {
        val peer = devices.getOrNull(index)
        val title = when {
          peer == null -> if(index == 0 && connected) str(R.string.pulse_pin) else if(index == 0) str(R.string.mesh_brand_name) else ""
          masked -> str(R.string.pulse_hidden) + " " + (index + 1)
          else -> (if(peer.StableID == exit) str(R.string.pulse_exit) + " · " else "") + peer.displayName
        }
        views.setTextViewText(label, title)
        views.setTextViewText(detail, when {
          peer == null -> ""
          peer.Online != true -> str(R.string.offline)
          peer.StableID !in values -> str(R.string.zh_online)
          else -> values[peer.StableID]?.let(::msLabel) ?: str(R.string.dash_failed)
        })
      }
      row(0, R.id.pulse_first, R.id.pulse_a)
      row(1, R.id.pulse_second, R.id.pulse_b)
      manager.updateAppWidget(ids, views)
    }
  }
}
