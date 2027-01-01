package com.tailscale.ipn.ui.dashboard

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.tailscale.ipn.BuildConfig
import com.tailscale.ipn.R
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Independent of all VPN state, local API calls and the upstream foreground service. */
internal object UpdateReminder {
  private const val PREFS = "meshshine-updates"
  private const val ENABLED = "enabled"
  private const val LAST_NOTIFIED = "last-notified-version"
  private const val WORK = "meshshine-release-check"
  private const val CHANNEL = "meshshine-updates"
  private const val NOTICE_TAG = "meshshine-release"
  private const val NOTICE_ID = 7124
  private val lock = Any()

  private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  fun enabled(context: Context): Boolean = prefs(context).getBoolean(ENABLED, true)

  fun canNotify(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return false
    if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
    val manager = context.getSystemService(NotificationManager::class.java) ?: return false
    val channel = manager.getNotificationChannel(CHANNEL) ?: return false
    return channel.importance != NotificationManager.IMPORTANCE_NONE
  }

  fun setEnabled(context: Context, value: Boolean) {
    synchronized(lock) {
      prefs(context).edit().putBoolean(ENABLED, value).apply()
      syncSchedule(context)
    }
  }

  /** Unique periodic work starts once, keeps its cadence across process recreation, and can be canceled. */
  fun syncSchedule(context: Context) {
    val app = context.applicationContext
    try {
      val manager = app.getSystemService(NotificationManager::class.java)
      manager?.createNotificationChannel(NotificationChannel(
          CHANNEL, app.getString(R.string.mesh_update_channel), NotificationManager.IMPORTANCE_DEFAULT,
      ).apply { description = app.getString(R.string.mesh_update_channel_description) })
      if (!enabled(app)) {
        NotificationManagerCompat.from(app).cancel(NOTICE_TAG, NOTICE_ID)
        WorkManager.getInstance(app).cancelUniqueWork(WORK)
        return
      }
      val workManager = WorkManager.getInstance(app)
      val last = prefs(app).getString(LAST_NOTIFIED, null)
      if (last != null && runCatching { !isNewerVersion(last, BuildConfig.VERSION_NAME) }.getOrDefault(true)) {
        NotificationManagerCompat.from(app).cancel(NOTICE_TAG, NOTICE_ID)
      }
      val request = PeriodicWorkRequestBuilder<UpdateReminderWorker>(
          12, TimeUnit.HOURS, 2, TimeUnit.HOURS,
      ).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
          .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
          .build()
      workManager.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    } catch (_: RuntimeException) {
      // Scheduling failure cannot prevent launching the client or using its VPN.
      Log.w("MeshShineUpdates", "Could not schedule release reminders")
    }
  }

  fun suppressManagedNotice(context:Context) {
    try {
      if(!managedUpdatesAllowed(context)) NotificationManagerCompat.from(context).cancel(NOTICE_TAG,NOTICE_ID)
    } catch(_:RuntimeException) {
      // A denied system notification operation must never affect app or VPN availability.
    }
  }

  @SuppressLint("MissingPermission") // canNotify checks Android 13+ permission and channel state immediately before posting.
  fun notifyIfNew(context: Context, version: String) {
    synchronized(lock) {
      if(!managedUpdatesAllowed(context)) {
        suppressManagedNotice(context)
        return
      }
      val settings = prefs(context)
      if (!shouldNotifyRelease(
          BuildConfig.VERSION_NAME, version, settings.getString(LAST_NOTIFIED, null),
          enabled(context), canNotify(context),
      )) return
      val view = Intent(Intent.ACTION_VIEW, Uri.parse(releasePage(version)))
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      val action = PendingIntent.getActivity(context, NOTICE_ID, view,
          PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
      val notification = NotificationCompat.Builder(context, CHANNEL)
          .setSmallIcon(R.drawable.mesh_notice_connected)
          .setContentTitle(context.getString(R.string.mesh_update_available))
          .setContentText(context.getString(R.string.mesh_update_available_body, version))
          .setAutoCancel(true)
          .setContentIntent(action)
          .build()
      // A tagged ID is separate from all untagged VPN and worker notifications.
      NotificationManagerCompat.from(context).notify(NOTICE_TAG, NOTICE_ID, notification)
      settings.edit().putString(LAST_NOTIFIED, version).apply()
    }
  }
}

class UpdateReminderWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
  override suspend fun doWork(): Result {
    val context = applicationContext
    if (!managedUpdatesAllowed(context)) {
      UpdateReminder.suppressManagedNotice(context)
      return Result.success()
    }
    if (!UpdateReminder.enabled(context) || !UpdateReminder.canNotify(context)) return Result.success()
    val version = try {
      withContext(Dispatchers.IO) { checkRelease() }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // Bounded exponential retries; a persistent failure waits for the next periodic run.
      return if (runAttemptCount < 2) Result.retry() else Result.success()
    }
    if (version != null) {
      try {
        UpdateReminder.notifyIfNew(context, version)
      } catch (_: SecurityException) {
        // The user may revoke notification permission between checking and posting.
      }
    }
    return Result.success()
  }
}
