package com.tailscale.ipn.ui.dashboard

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tailscale.ipn.BuildConfig
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.view.OpenURLButton
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal const val MESHSHINE_REPO = "NingNuo08/MeshShine"
internal const val RELEASES_PAGE = "https://github.com/$MESHSHINE_REPO/releases"
private const val LATEST_RELEASE_API = "https://api.github.com/repos/$MESHSHINE_REPO/releases/latest"
private val versionPattern = Regex("""[1-9]\d{0,2}\.(0|[1-9]\d?)\.(0|[1-9]\d?)""")
private val digestPattern = Regex("""sha256:[0-9a-fA-F]{64}""")

internal fun isNewerVersion(candidate: String, current: String): Boolean {
  require(versionPattern.matches(candidate) && versionPattern.matches(current))
  val diff = candidate.split(".").zip(current.split(".")).firstOrNull { it.first != it.second }
  return diff != null && diff.first.toInt() > diff.second.toInt()
}

internal fun releasePage(version: String): String {
  require(versionPattern.matches(version))
  return "$RELEASES_PAGE/tag/v$version"
}

/** A commit, draft, prerelease or incomplete APK upload is never an installable update. */
internal fun newerRelease(body: String, current: String): String? {
  val release = Json.parseToJsonElement(body).jsonObject
  require(!release.getValue("draft").jsonPrimitive.boolean &&
      !release.getValue("prerelease").jsonPrimitive.boolean)
  val tag = release.getValue("tag_name").jsonPrimitive.content
  require(tag.startsWith("v"))
  val latest = tag.drop(1)
  if (!isNewerVersion(latest, current)) return null
  val apk = "MeshShine-$latest.apk"
  val url = "$RELEASES_PAGE/download/$tag/$apk"
  require(release["assets"]?.jsonArray?.any { item ->
    val asset = item.jsonObject
    asset["name"]?.jsonPrimitive?.content == apk &&
        asset["state"]?.jsonPrimitive?.content == "uploaded" &&
        (asset["size"]?.jsonPrimitive?.longOrNull ?: 0L) > 0L &&
        asset["browser_download_url"]?.jsonPrimitive?.content == url &&
        asset["digest"]?.jsonPrimitive?.content?.let(digestPattern::matches) == true
  } == true) { "Release APK is not ready" }
  return latest
}

internal fun shouldNotifyRelease(
    current: String,
    candidate: String,
    previous: String?,
    enabled: Boolean,
    permissionGranted: Boolean,
): Boolean = enabled && permissionGranted && isNewerVersion(candidate, current) &&
    (previous == null || !versionPattern.matches(previous) || isNewerVersion(candidate, previous))

/** Both manual and scheduled checks read the same public GitHub endpoint; no account data sent. */
internal fun checkRelease(): String? {
  val connection = URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection
  return try {
    connection.connectTimeout = 8000
    connection.readTimeout = 8000
    connection.instanceFollowRedirects = false
    connection.setRequestProperty("User-Agent", "MeshShine-Android")
    connection.setRequestProperty("Accept", "application/vnd.github+json")
    if (connection.responseCode != 200) throw IOException("Release check failed")
    val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
      val result = StringBuilder()
      val buffer = CharArray(8192)
      while (true) {
        val count = reader.read(buffer)
        if (count < 0) break
        if (result.length + count > 1_000_000) throw IOException("Release response too large")
        result.append(buffer, 0, count)
      }
      result.toString()
    }
    newerRelease(body, BuildConfig.VERSION_NAME)
  } finally {
    connection.disconnect()
  }
}

@Composable
fun ClientUpdates() {
  val context = LocalContext.current
  val preview = LocalInspectionMode.current
  val owner = LocalLifecycleOwner.current
  val scope = rememberCoroutineScope()
  var checking by remember { mutableStateOf(false) }
  var message by remember { mutableIntStateOf(0) }
  var newer by remember { mutableStateOf<String?>(null) }
  var reminders by remember(context) { mutableStateOf(preview || UpdateReminder.enabled(context)) }
  var canNotify by remember(context) { mutableStateOf(preview || UpdateReminder.canNotify(context)) }

  DisposableEffect(owner, context, preview) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME && !preview) {
        reminders = UpdateReminder.enabled(context)
        canNotify = UpdateReminder.canNotify(context)
      }
    }
    if (!preview) owner.lifecycle.addObserver(observer)
    onDispose { if (!preview) owner.lifecycle.removeObserver(observer) }
  }

  TextButton(enabled = !checking,
      colors = ButtonDefaults.textButtonColors(contentColor = dashboardActionColor(MaterialTheme.colorScheme)),
      onClick = {
    checking = true
    message = 0
    newer = null
    scope.launch {
      try {
        newer = withContext(Dispatchers.IO) { checkRelease() }
        if (newer == null) message = R.string.client_current
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        message = R.string.client_error
      } finally {
        checking = false
      }
    }
  }) {
    Text(stringResource(if (checking) R.string.client_checking else R.string.client_check))
  }
  if (message != 0) Text(stringResource(message))
  val version = newer
  if (version != null) {
    OpenURLButton(stringResource(R.string.client_new, version), releasePage(version))
  } else {
    OpenURLButton(stringResource(R.string.client_releases), RELEASES_PAGE)
  }

  val label = stringResource(R.string.mesh_update_reminders)
  Column(
      Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Text(label, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium)
      Switch(
          checked = reminders,
          onCheckedChange = { value ->
            if (!preview) UpdateReminder.setEnabled(context, value)
            reminders = value
            if (!preview) canNotify = UpdateReminder.canNotify(context)
          },
          modifier = Modifier.semantics { contentDescription = label },
      )
    }
    Text(stringResource(R.string.mesh_update_schedule),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center)
    if (reminders && !canNotify) {
      Text(stringResource(R.string.mesh_update_permission),
          style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center)
      TextButton(
          colors = ButtonDefaults.textButtonColors(contentColor = dashboardActionColor(MaterialTheme.colorScheme)),
          onClick = {
        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      }) { Text(stringResource(R.string.mesh_update_notification_settings)) }
    }
  }
}
