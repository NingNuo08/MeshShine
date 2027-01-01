package com.tailscale.ipn.ui.dashboard

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tailscale.ipn.BuildConfig
import com.tailscale.ipn.R
import com.tailscale.ipn.mdm.MDMSettings
import com.tailscale.ipn.mdm.ShowHide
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

internal const val MAX_UPDATE_BYTES = 512L * 1024 * 1024

internal data class ReleaseAsset(val version: String, val size: Long, val sha256: String) {
  init {
    require(versionPattern.matches(version))
    require(size in 1..MAX_UPDATE_BYTES)
    require(sha256.matches(Regex("[0-9a-f]{64}")))
  }
  val name get() = "MeshShine-$version.apk"
  // The destination is constructed locally, never taken from arbitrary JSON or a deep link.
  val url get() = "$RELEASES_PAGE/download/v$version/$name"
}

/** A commit, draft, prerelease or incomplete/ambiguous APK is never an installable update. */
internal fun newerReleaseAsset(body: String, current: String): ReleaseAsset? {
  val release = Json.parseToJsonElement(body).jsonObject
  require(!release.getValue("draft").jsonPrimitive.boolean &&
      !release.getValue("prerelease").jsonPrimitive.boolean)
  val tag = release.getValue("tag_name").jsonPrimitive.content
  require(tag.startsWith("v"))
  val latest = tag.drop(1)
  if (!isNewerVersion(latest, current)) return null
  val name = "MeshShine-$latest.apk"
  val asset = release.getValue("assets").jsonArray.map { it.jsonObject }
      .single { it["name"]?.jsonPrimitive?.content == name }
  require(asset["state"]?.jsonPrimitive?.content == "uploaded")
  val digest = asset.getValue("digest").jsonPrimitive.content
  require(digestPattern.matches(digest))
  val size = asset.getValue("size").jsonPrimitive
  require(!size.isString)
  val result = ReleaseAsset(latest, size.long, digest.removePrefix("sha256:").lowercase(java.util.Locale.ROOT))
  require(asset.getValue("browser_download_url").jsonPrimitive.content == result.url)
  return result
}

// Existing periodic reminders continue to check and notify only. They never download an APK.
internal fun newerRelease(body: String, current: String): String? = newerReleaseAsset(body, current)?.version

internal fun shouldNotifyRelease(
    current: String,
    candidate: String,
    previous: String?,
    enabled: Boolean,
    permissionGranted: Boolean,
): Boolean = enabled && permissionGranted && isNewerVersion(candidate, current) &&
    (previous == null || !versionPattern.matches(previous) || isNewerVersion(candidate, previous))

/** Both manual and scheduled checks read the same public GitHub endpoint; no account data sent. */
internal fun checkReleaseAsset(): ReleaseAsset? {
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
    newerReleaseAsset(body, BuildConfig.VERSION_NAME)
  } finally {
    connection.disconnect()
  }
}

internal fun checkRelease(): String? = checkReleaseAsset()?.version

@Composable
internal fun ClientUpdates(previewState: ClientUpdateState? = null) {
  val context = LocalContext.current
  val preview = LocalInspectionMode.current
  val owner = LocalLifecycleOwner.current
  val scope = rememberCoroutineScope()
  val model = if (preview) null else {
    val factory = remember(context.applicationContext) {
      object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ClientUpdateModel(context.applicationContext) as T
      }
    }
    viewModel<ClientUpdateModel>(factory = factory)
  }
  val state = if(model==null) previewState ?: ClientUpdateState() else model.state.collectAsStateWithLifecycle().value
  val policyVisible=if(preview) true else
      MDMSettings.updateMenu.flow.collectAsStateWithLifecycle().value.value==ShowHide.Show &&
          managedUpdatesAllowed(context)
  LaunchedEffect(policyVisible) {
    model?.setPolicyVisible(policyVisible)
    if(!policyVisible) UpdateReminder.suppressManagedNotice(context)
  }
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

  if(!policyVisible) {
    Text(stringResource(R.string.mesh_update_install_blocked),style=MaterialTheme.typography.bodySmall,
        color=MaterialTheme.colorScheme.onSurfaceVariant,textAlign=TextAlign.Center)
    return
  }

  UpdateDownloadPanel(state,
      onCheck = { model?.check() },
      onDownload = { model?.download() },
      onCancel = { model?.cancel() },
      onInstall = install@ {
        val update = model ?: return@install
        if(installPermission(context)==InstallPermission.Blocked) {
          update.showInstallError(UpdateFailureKind.InstallBlocked)
          return@install
        }
        scope.launch {
          val uri=update.verifiedInstallUri() ?: return@launch
          if(!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
          when(installPermission(context)) {
            InstallPermission.Blocked -> update.showInstallError(UpdateFailureKind.InstallBlocked)
            InstallPermission.NeedsUserPermission -> {
              update.showPermissionHint()
              // Only this explicit Install tap, after verification, may open the OS setting.
              // Returning never resumes or automatically launches the installation.
              if(!openUnknownSourceSettings(context))
                update.showInstallError(UpdateFailureKind.InstallerUnavailable)
            }
            InstallPermission.Allowed -> if(!launchUpdateInstaller(context,uri))
              update.showInstallError(UpdateFailureKind.InstallerUnavailable)
          }
        }
      })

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

/** Same production UI used by the host screenshots; no network or Android installer in preview. */
@Composable
internal fun UpdateDownloadPanel(
    state: ClientUpdateState,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
) {
  val context=LocalContext.current
  val c=MaterialTheme.colorScheme
  Column(Modifier.widthIn(max=480.dp).fillMaxWidth().padding(vertical=4.dp),
      horizontalAlignment=Alignment.CenterHorizontally,
      verticalArrangement=Arrangement.spacedBy(6.dp)) {
    TextButton(enabled=!state.working,
        colors=ButtonDefaults.textButtonColors(contentColor=dashboardActionColor(c)),onClick=onCheck) {
      Text(stringResource(if(state.checking) R.string.client_checking else R.string.client_check))
    }
    state.message?.let { Text(stringResource(it),style=MaterialTheme.typography.bodySmall,
        textAlign=TextAlign.Center,color=c.onSurfaceVariant) }
    state.error?.let { Text(stringResource(it.message),style=MaterialTheme.typography.bodyMedium,
        textAlign=TextAlign.Center,color=c.onErrorContainer) }
    val asset=state.asset
    if(asset == null) {
      OpenURLButton(stringResource(R.string.client_releases),RELEASES_PAGE)
    } else {
      val size=android.text.format.Formatter.formatShortFileSize(context,asset.size)
      Text(stringResource(R.string.mesh_update_version,asset.version),
          style=MaterialTheme.typography.titleMedium,textAlign=TextAlign.Center)
      when(state.stage) {
        UpdateStage.Idle -> Button(onClick=onDownload,
            colors=ButtonDefaults.buttonColors(containerColor=c.secondary,contentColor=c.onSecondary)) {
          Text(stringResource(R.string.mesh_update_download,size),textAlign=TextAlign.Center)
        }
        UpdateStage.Downloading,UpdateStage.Verifying,UpdateStage.Cancelling,UpdateStage.CheckingForInstall -> {
          val progress=(state.bytes.toDouble()/asset.size).coerceIn(0.0,1.0).toFloat()
          LinearProgressIndicator(progress={progress}, modifier=Modifier.fillMaxWidth().padding(horizontal=8.dp),
              color=c.secondary,trackColor=c.surfaceContainerHigh)
          val status=when(state.stage) {
            UpdateStage.Downloading -> stringResource(R.string.mesh_update_progress,
                android.text.format.Formatter.formatShortFileSize(context,state.bytes),size)
            UpdateStage.Cancelling -> stringResource(R.string.mesh_update_cancelling)
            else -> stringResource(R.string.mesh_update_verifying_apk)
          }
          Text(status,style=MaterialTheme.typography.bodySmall,textAlign=TextAlign.Center,color=c.onSurface)
          if(state.stage in setOf(UpdateStage.Downloading,UpdateStage.Verifying))
            TextButton(onClick=onCancel) { Text(stringResource(R.string.mesh_update_cancel_download)) }
        }
        UpdateStage.Ready -> {
          Text(stringResource(R.string.mesh_update_verified),style=MaterialTheme.typography.bodyMedium,
              color=c.onSurface,textAlign=TextAlign.Center)
          Button(onClick=onInstall,
              colors=ButtonDefaults.buttonColors(containerColor=c.secondary,contentColor=c.onSecondary)) {
            Text(stringResource(R.string.mesh_update_install),textAlign=TextAlign.Center)
          }
        }
      }
      Text(stringResource(R.string.mesh_update_verify_hint),style=MaterialTheme.typography.bodySmall,
          color=c.onSurfaceVariant,textAlign=TextAlign.Center)
      if(!state.working) OpenURLButton(stringResource(R.string.mesh_update_release_fallback),releasePage(asset.version))
    }
  }
}
