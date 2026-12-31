package com.tailscale.ipn.ui.dashboard

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import com.tailscale.ipn.BuildConfig
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.view.OpenURLButton
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private const val repo = "NingNuo08/tailscale-android-zh"
private const val releases = "https://github.com/$repo/releases"

internal fun newerRelease(body: String, current: String): String? {
  val release = Json.parseToJsonElement(body).jsonObject
  require(!release.getValue("draft").jsonPrimitive.boolean &&
      !release.getValue("prerelease").jsonPrimitive.boolean)
  val tag = release.getValue("tag_name").jsonPrimitive.content
  require(tag.matches(Regex("""v[1-9]\d{0,2}\.(0|[1-9]\d?)\.(0|[1-9]\d?)""")))
  val latest = tag.drop(1)
  val diff = latest.split(".").zip(current.split(".")).firstOrNull { it.first != it.second }
  return latest.takeIf { diff != null && diff.first.toInt() > diff.second.toInt() }
}

private fun checkRelease(): String? {
  val connection = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
  return try {
    connection.connectTimeout = 8000
    connection.readTimeout = 8000
    connection.instanceFollowRedirects = false
    connection.setRequestProperty("User-Agent", "Tailscale-ZH-Android")
    check(connection.responseCode == 200)
    val body = connection.inputStream.bufferedReader().use { it.readText() }
    newerRelease(body, BuildConfig.VERSION_NAME)
  } finally {
    connection.disconnect()
  }
}

@Composable
fun ClientUpdates() {
  val scope = rememberCoroutineScope()
  var checking by remember { mutableStateOf(false) }
  var message by remember { mutableIntStateOf(0) }
  var newer by remember { mutableStateOf<String?>(null) }
  TextButton(enabled = !checking, onClick = {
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
    OpenURLButton(stringResource(R.string.client_new, version), "$releases/tag/v$version")
  } else {
    OpenURLButton(stringResource(R.string.client_releases), releases)
  }
}
