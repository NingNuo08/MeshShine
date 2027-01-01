package com.tailscale.ipn.ui.dashboard

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.RestrictionsManager
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.net.Uri
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.tailscale.ipn.BuildConfig
import com.tailscale.ipn.R
import com.tailscale.ipn.mdm.MDMSettings
import com.tailscale.ipn.mdm.ShowHide
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal enum class UpdateFailureKind(val message: Int) {
  Network(R.string.mesh_update_network_error),
  Storage(R.string.mesh_update_storage_error),
  NoSpace(R.string.mesh_update_no_space),
  Invalid(R.string.mesh_update_invalid_apk),
  Missing(R.string.mesh_update_missing_apk),
  Busy(R.string.mesh_update_busy),
  InstallBlocked(R.string.mesh_update_install_blocked),
  InstallerUnavailable(R.string.mesh_update_installer_error),
}

internal class UpdateFailure(val kind: UpdateFailureKind) : IOException(kind.name)

private fun invalid(): Nothing = throw UpdateFailure(UpdateFailureKind.Invalid)
private fun storage(): Nothing = throw UpdateFailure(UpdateFailureKind.Storage)
private fun network(): Nothing = throw UpdateFailure(UpdateFailureKind.Network)

internal const val MAX_ASSET_REDIRECTS = 4

/** Only the exact repository asset and GitHub's release asset CDN are permitted. */
internal fun validateAssetUri(uri: URI, asset: ReleaseAsset): URI {
  if (!uri.scheme.equals("https", true) || uri.host == null || uri.userInfo != null ||
      uri.fragment != null || uri.port !in listOf(-1,443)) invalid()
  when(uri.host.lowercase(Locale.ROOT)) {
    "github.com" -> if(uri.toASCIIString() != asset.url) invalid()
    "release-assets.githubusercontent.com" -> if(uri.rawPath.isNullOrBlank() || uri.rawPath == "/") invalid()
    else -> invalid()
  }
  return uri
}

internal fun nextAssetRedirect(current: URI, location: String?, asset: ReleaseAsset, used: Int): URI {
  if(used !in 0 until MAX_ASSET_REDIRECTS || location.isNullOrBlank() || location.length > 16384) invalid()
  return try {
    validateAssetUri(current.resolve(URI(location)), asset)
  } catch(e: UpdateFailure) {
    throw e
  } catch(_: IllegalArgumentException) {
    invalid()
  } catch(_: java.net.URISyntaxException) {
    invalid()
  }
}

private fun hexBytes(hex: String): ByteArray =
    hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

private fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
      "%02x".format(Locale.ROOT, it.toInt() and 255)
    }

/** Stream exactly the advertised number of bytes, reject both truncation and appended bytes. */
internal suspend fun copyVerifiedUpdate(
    input: InputStream,
    output: OutputStream?,
    asset: ReleaseAsset,
    readFailure: UpdateFailureKind = UpdateFailureKind.Network,
    onBytes: (Long) -> Unit = {},
) {
  val digest = MessageDigest.getInstance("SHA-256")
  val buffer = ByteArray(64 * 1024)
  var received = 0L
  var emptyReads = 0
  while(true) {
    currentCoroutineContext().ensureActive()
    val count = try { input.read(buffer) }
        catch(_: IOException) { throw UpdateFailure(readFailure) }
    currentCoroutineContext().ensureActive()
    if(count < 0) break
    if(count == 0) {
      if(++emptyReads > 3) throw UpdateFailure(readFailure)
      continue
    }
    emptyReads=0
    if(count.toLong() > asset.size - received) invalid()
    try { output?.write(buffer,0,count) } catch(_: IOException) { storage() }
    digest.update(buffer,0,count)
    received += count
    onBytes(received)
  }
  if(received != asset.size || !MessageDigest.isEqual(digest.digest(), hexBytes(asset.sha256))) invalid()
  try { output?.flush() } catch(_: IOException) { storage() }
}

internal data class UpdatePackageIdentity(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val signingCerts: Set<String>,
)

/** Same public version-code scheme as the universal APK in android/build.gradle.kts. */
internal fun releaseVersionCode(version: String): Long {
  // releasePage applies the canonical, bounded version syntax.
  releasePage(version)
  val (major,minor,patch)=version.split(".").map { it.toLong() }
  return 300_000_000L + major*100_000L + minor*1000L + patch*10L
}

internal fun acceptsUpdatePackage(
    installed: UpdatePackageIdentity,
    archive: UpdatePackageIdentity,
    asset: ReleaseAsset,
    expectedPackage: String,
): Boolean = runCatching {
  installed.packageName == expectedPackage &&
      archive.packageName == expectedPackage &&
      isNewerVersion(asset.version, installed.versionName) &&
      archive.versionName == asset.version &&
      archive.versionCode == releaseVersionCode(asset.version) &&
      archive.versionCode > installed.versionCode &&
      installed.signingCerts.isNotEmpty() && archive.signingCerts == installed.signingCerts
}.getOrDefault(false)

@Suppress("DEPRECATION")
private fun packageIdentity(info: PackageInfo, verified: Array<Signature>? = null): UpdatePackageIdentity {
  val signatures = verified ?: if(Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners
      else info.signatures
  return UpdatePackageIdentity(info.packageName.orEmpty(), info.versionName.orEmpty(),
      PackageInfoCompat.getLongVersionCode(info), signatures.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet())
}

@Suppress("DEPRECATION")
private fun verifyAndroidPackage(context: Context, apk: File, asset: ReleaseAsset) {
  try {
    val pm = context.packageManager
    val flags = if(Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES
    val installed = pm.getPackageInfo(context.packageName, flags)
    val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: invalid()
    // New Android versions expose explicit archive signature verification. Older versions
    // provide archive signers via PackageManager; the OS installer independently verifies.
    val verified = if(Build.VERSION.SDK_INT >= 36) {
      PackageManager.getVerifiedSigningInfo(apk.absolutePath, SigningInfo.VERSION_SIGNING_BLOCK_V2)
          .apkContentsSigners?.takeIf { it.isNotEmpty() } ?: invalid()
    } else null
    if(!acceptsUpdatePackage(packageIdentity(installed), packageIdentity(archive, verified),
        asset, BuildConfig.APPLICATION_ID) || context.packageName != BuildConfig.APPLICATION_ID) invalid()
  } catch(e: UpdateFailure) {
    throw e
  } catch(_: Exception) {
    invalid()
  }
}

private suspend fun openAssetResponse(asset: ReleaseAsset): HttpsURLConnection {
  var current = validateAssetUri(URI(asset.url),asset)
  var redirects = 0
  while(true) {
    currentCoroutineContext().ensureActive()
    val connection = try { current.toURL().openConnection() as HttpsURLConnection }
        catch(_: Exception) { network() }
    try {
      connection.connectTimeout=10000
      connection.readTimeout=12000
      connection.instanceFollowRedirects=false
      connection.useCaches=false
      connection.requestMethod="GET"
      connection.setRequestProperty("User-Agent","MeshShine-Android")
      connection.setRequestProperty("Accept","application/octet-stream")
      connection.setRequestProperty("Accept-Encoding","identity")
      val code=connection.responseCode
      currentCoroutineContext().ensureActive()
      if(code == 200) {
        val length=connection.contentLengthLong
        val encoding=connection.contentEncoding
        if((length >= 0 && length != asset.size) ||
            (encoding != null && !encoding.equals("identity",true))) invalid()
        return connection
      }
      if(code !in listOf(301,302,303,307,308)) network()
      current=nextAssetRedirect(current,connection.getHeaderField("Location"),asset,redirects++)
    } catch(e: CancellationException) {
      connection.disconnect(); throw e
    } catch(e: UpdateFailure) {
      connection.disconnect(); throw e
    } catch(_: IOException) {
      connection.disconnect(); network()
    } catch(_: RuntimeException) {
      connection.disconnect(); network()
    }
    connection.disconnect()
  }
}

internal fun hasUpdateSpace(available: Long, asset: ReleaseAsset): Boolean =
    available >= asset.size + 16L*1024*1024

internal fun hasUpdateCacheBudget(used:Long,asset:ReleaseAsset):Boolean =
    used in 0L..(MAX_UPDATE_BYTES*2-asset.size)

internal class UpdateCache(cacheDir: File, private val now: ()->Long = System::currentTimeMillis) {
  private val base = cacheDir.canonicalFile
  private fun directDirectory(parent: File, name: String): File {
    val requested=File(parent,name).absoluteFile
    val dir=requested.canonicalFile
    if(dir != requested || dir.parentFile != parent || (!dir.isDirectory && !dir.mkdirs())) storage()
    return dir
  }
  private val root=directDirectory(base,"mesh-updates")
  val staging=directDirectory(root,"staging")
  val ready=directDirectory(root,"ready")
  private val readyPattern=Regex("""MeshShine-[1-9]\d{0,2}\.(0|[1-9]\d?)\.(0|[1-9]\d?)-[0-9a-f]{64}\.apk""")

  fun packageFile(asset: ReleaseAsset): File {
    val name="MeshShine-${asset.version}-${asset.sha256}.apk"
    val apk=File(ready,name)
    if(apk.canonicalFile != apk.absoluteFile || apk.canonicalFile.parentFile != ready) storage()
    return apk
  }

  fun prune() {
    // Only our own cache subdirectories, never the app's other private files.
    // Ready packages may still be open in the system installer, so retain recent ones.
    staging.listFiles()?.filter {
      it.isFile && it.name.matches(Regex("""mesh-[0-9A-Za-z._-]+\.(part|apk)""")) &&
          it.canonicalFile.parentFile == staging
    }?.forEach { it.delete() }
    val cutoff=now()-24L*60*60*1000
    ready.listFiles()?.filter {
      it.isFile && readyPattern.matches(it.name) && it.canonicalFile.parentFile == ready &&
          it.lastModified() in 1 until cutoff
    }?.forEach { it.delete() }
  }

  fun permitsNewPackage(asset: ReleaseAsset): Boolean {
    // Do not evict a recently handed-off APK under the system installer.
    // Bound retained ready files (including multiple manually checked releases) to 1GiB.
    val used=ready.listFiles()?.filter { it.isFile && readyPattern.matches(it.name) }
        ?.fold(0L) { total,file ->
          (total + file.length().coerceIn(0L,MAX_UPDATE_BYTES*2)).coerceAtMost(MAX_UPDATE_BYTES*2)
        } ?: 0L
    return hasUpdateCacheBudget(used,asset) && hasUpdateSpace(staging.usableSpace,asset)
  }
}

/** A partially downloaded or unverified APK is never placed in the FileProvider directory. */
internal class UpdateFileTransaction(cache: UpdateCache, asset: ReleaseAsset) : AutoCloseable {
  private val ready=cache.packageFile(asset)
  val partial: File=try { File.createTempFile("mesh-",".part",cache.staging) }
      catch(_: IOException) { storage() }
  private val stagingApk=File(cache.staging,partial.name.removeSuffix(".part")+".apk")

  fun stageForVerification(): File {
    if(stagingApk.exists() || !partial.renameTo(stagingApk)) storage()
    return stagingApk
  }

  /** Call only after both streaming and Android-package verification succeed. */
  fun publishVerified() {
    if(ready.exists() || !stagingApk.renameTo(ready)) storage()
    ready.setLastModified(System.currentTimeMillis())
  }

  override fun close() {
    partial.delete()
    stagingApk.delete()
  }
}

/** FileProvider exposes only the verified-package directory; the staging directory is excluded. */
class MeshUpdateFileProvider : FileProvider()

internal class UpdateWorkGate {
  private val lock=Mutex()
  suspend fun <T> run(block: suspend ()->T): T {
    if(!lock.tryLock()) throw UpdateFailure(UpdateFailureKind.Busy)
    try { return block() } finally { lock.unlock() }
  }
}
private val updateGate=UpdateWorkGate()

private suspend fun validateCached(context: Context, apk: File, asset: ReleaseAsset) {
  currentCoroutineContext().ensureActive()
  if(!apk.isFile) throw UpdateFailure(UpdateFailureKind.Missing)
  if(apk.length() != asset.size) invalid()
  try {
    FileInputStream(apk).use { copyVerifiedUpdate(it,null,asset,UpdateFailureKind.Storage) }
  } catch(e: UpdateFailure) { throw e }
    catch(_: IOException) { storage() }
  verifyAndroidPackage(context,apk,asset)
  currentCoroutineContext().ensureActive()
}

internal suspend fun pruneUpdateCache(context: Context) {
  try { updateGate.run { withContext(Dispatchers.IO) { UpdateCache(context.cacheDir).prune() } } }
  catch(e: CancellationException) { throw e }
  catch(_: Exception) { /* Cleanup cannot prevent a manual release check. */ }
}

/** Respect the existing UpdateMenu policy without initializing the VPN/core from a worker. */
internal fun permitsManagedUpdates(effective:ShowHide,configured:String?):Boolean =
    effective != ShowHide.Hide && configured != ShowHide.Hide.value

internal fun managedUpdatesAllowed(context:Context):Boolean = try {
  val restrictions=context.getSystemService(RestrictionsManager::class.java)
  val configured=MDMSettings.resolveRestrictions(context,restrictions)?.getString(MDMSettings.updateMenu.key)
  permitsManagedUpdates(MDMSettings.updateMenu.flow.value.value,configured)
} catch(_:RuntimeException) { false }

/** A manually requested download; never invoked by periodic reminders or app startup. */
internal suspend fun downloadRelease(
    context: Context,
    asset: ReleaseAsset,
    onBytes: (Long)->Unit,
    onVerifying: ()->Unit,
): Unit = updateGate.run {
  withContext(Dispatchers.IO) {
    if(installPermission(context)==InstallPermission.Blocked) throw UpdateFailure(UpdateFailureKind.InstallBlocked)
    if(!isNewerVersion(asset.version,BuildConfig.VERSION_NAME)) invalid()
    val cache=try { UpdateCache(context.cacheDir) } catch(e: UpdateFailure) { throw e }
        catch(_: IOException) { storage() }
    cache.prune()
    val apk=cache.packageFile(asset)
    if(apk.exists()) {
      // A previous verified file may be reused, but only after a fresh verification against
      // the exact metadata from the current release check.
      onVerifying()
      try {
        validateCached(context,apk,asset)
        if(installPermission(context)==InstallPermission.Blocked) throw UpdateFailure(UpdateFailureKind.InstallBlocked)
        apk.setLastModified(System.currentTimeMillis())
        return@withContext
      } catch(e: CancellationException) { throw e }
        catch(e: UpdateFailure) {
          if(e.kind != UpdateFailureKind.Invalid && e.kind != UpdateFailureKind.Missing) throw e
          if(apk.exists() && !apk.delete()) storage()
        }
    }
    if(!cache.permitsNewPackage(asset)) throw UpdateFailure(UpdateFailureKind.NoSpace)
    UpdateFileTransaction(cache,asset).use { transaction ->
      val partial=transaction.partial
      onBytes(0)
      try {
        withTimeout(30L*60*1000) {
          val connection=openAssetResponse(asset)
          try {
            val input=try { connection.inputStream } catch(_: IOException) { network() }
            input.use {
              val output=try { FileOutputStream(partial) } catch(_: IOException) { storage() }
              output.use { sink ->
                var last=0L
                copyVerifiedUpdate(it,sink,asset) { bytes ->
                  val now=System.nanoTime()
                  if(bytes == asset.size || now-last >= 200_000_000L) {
                    if(!managedUpdatesAllowed(context)) throw UpdateFailure(UpdateFailureKind.InstallBlocked)
                    onBytes(bytes); last=now
                  }
                }
                try { sink.fd.sync() } catch(_: IOException) { storage() }
              }
            }
          } finally { connection.disconnect() }
        }
      } catch(e: TimeoutCancellationException) {
        // Preserve caller cancellation instead of converting it into a network failure.
        currentCoroutineContext().ensureActive()
        network()
      }
      currentCoroutineContext().ensureActive()
      onVerifying()
      if(installPermission(context)==InstallPermission.Blocked) throw UpdateFailure(UpdateFailureKind.InstallBlocked)
      val staged=transaction.stageForVerification()
      // The Android parser receives a .apk name, but it is still in an unshared directory.
      verifyAndroidPackage(context,staged,asset)
      currentCoroutineContext().ensureActive()
      if(installPermission(context)==InstallPermission.Blocked) throw UpdateFailure(UpdateFailureKind.InstallBlocked)
      transaction.publishVerified()
    }
  }
}

internal suspend fun prepareUpdateInstall(context: Context, asset: ReleaseAsset): Uri = updateGate.run {
  withContext(Dispatchers.IO) {
    if(installPermission(context)==InstallPermission.Blocked) throw UpdateFailure(UpdateFailureKind.InstallBlocked)
    if(!isNewerVersion(asset.version,BuildConfig.VERSION_NAME)) invalid()
    val apk=UpdateCache(context.cacheDir).packageFile(asset)
    try {
      validateCached(context,apk,asset)
    } catch(e: UpdateFailure) {
      if(e.kind==UpdateFailureKind.Invalid) apk.delete()
      throw e
    }
    if(installPermission(context)==InstallPermission.Blocked) throw UpdateFailure(UpdateFailureKind.InstallBlocked)
    // Extend the retention window before handing this exact path to the installer.
    apk.setLastModified(System.currentTimeMillis())
    FileProvider.getUriForFile(context, context.packageName+".updates",apk)
  }
}

internal enum class InstallPermission { Allowed, NeedsUserPermission, Blocked }

internal fun installPermission(context: Context): InstallPermission = try {
  val user=context.getSystemService(UserManager::class.java)
  val blocked=!managedUpdatesAllowed(context) || user == null || user.hasUserRestriction(UserManager.DISALLOW_INSTALL_APPS) ||
      user.hasUserRestriction(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES) ||
      (Build.VERSION.SDK_INT >= 29 && user.hasUserRestriction(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY))
  if(blocked) InstallPermission.Blocked
  else if(context.packageManager.canRequestPackageInstalls()) InstallPermission.Allowed
  else InstallPermission.NeedsUserPermission
} catch(_: RuntimeException) { InstallPermission.Blocked }

internal fun openUnknownSourceSettings(context: Context): Boolean = try {
  context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
      Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  true
} catch(_: RuntimeException) { false }

/** Only a user click launches a system installer; no silent session, install flags or bypass. */
@Suppress("DEPRECATION")
internal fun launchUpdateInstaller(context: Context, uri: Uri): Boolean {
  if(uri.scheme!="content" || uri.authority!=context.packageName+".updates" ||
      installPermission(context)!=InstallPermission.Allowed) return false
  return try {
    val pm=context.packageManager
    for(action in listOf(Intent.ACTION_INSTALL_PACKAGE,Intent.ACTION_VIEW)) {
      val intent=Intent(action).setDataAndType(uri,"application/vnd.android.package-archive")
          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
      intent.clipData=ClipData.newRawUri("MeshShine APK",uri)
      val system=pm.queryIntentActivities(intent,PackageManager.MATCH_DEFAULT_ONLY).filter {
        val flags=it.activityInfo.applicationInfo.flags
        flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
      }
      val preferred=pm.resolveActivity(intent,PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
      val target=system.singleOrNull()?.activityInfo ?: preferred?.let { resolved ->
        system.firstOrNull { it.activityInfo.packageName==resolved.packageName &&
            it.activityInfo.name==resolved.name }?.activityInfo
      }
      if(target!=null) {
        intent.component=ComponentName(target.packageName,target.name)
        context.startActivity(intent)
        return true
      }
    }
    false
  } catch(_: RuntimeException) { false }
}
