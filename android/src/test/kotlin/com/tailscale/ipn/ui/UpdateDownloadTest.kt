package com.tailscale.ipn.ui

import com.tailscale.ipn.ui.dashboard.*
import com.tailscale.ipn.mdm.ShowHide
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateDownloadTest {
  @get:Rule val temporary=TemporaryFolder()
  private val payload="test bytes, not an APK".encodeToByteArray()
  private fun digest(data:ByteArray)=MessageDigest.getInstance("SHA-256").digest(data)
      .joinToString("") { "%02x".format(it.toInt() and 255) }
  private fun asset(data:ByteArray=payload)=ReleaseAsset("1.3.3", data.size.toLong(),digest(data))
  private fun failure(kind:UpdateFailureKind, block:()->Unit) {
    val e=runCatching(block).exceptionOrNull()
    assertTrue("Expected $kind, got $e",e is UpdateFailure)
    assertEquals(kind,(e as UpdateFailure).kind)
  }
  private suspend fun suspendFailure(kind:UpdateFailureKind, block:suspend ()->Unit) {
    val e=try { block(); null } catch(e:UpdateFailure) { e }
    assertNotNull("Expected $kind",e)
    assertEquals(kind,e!!.kind)
  }

  @Test fun canonicalUrlAndOnlyGithubAssetCdnAreAllowed() {
    val a=asset()
    val start=URI(a.url)
    assertEquals(start,validateAssetUri(start,a))
    val cdn=nextAssetRedirect(start,
        "https://release-assets.githubusercontent.com/github-production-release-asset-12345/abc?signature=test",
        a,0)
    assertEquals("release-assets.githubusercontent.com",cdn.host)
    assertEquals("next",nextAssetRedirect(cdn,"next",a,1).path.substringAfterLast('/'))
    assertEquals(start,nextAssetRedirect(cdn,a.url,a,2))
    for(url in listOf(
        "http://github.com/NingNuo08/MeshShine/releases/download/v1.3.3/MeshShine-1.3.3.apk",
        "https://github.com/other/repo/releases/download/v1.3.3/MeshShine-1.3.3.apk",
        a.url+"?unexpected=true", a.url+"#fragment",
        "https://release-assets.githubusercontent.com.evil.example/x",
        "https://release-assets.githubusercontent.com@evil.example/x",
        "https://user@release-assets.githubusercontent.com/x",
        "https://release-assets.githubusercontent.com:444/x",
        "https://release-assets.githubusercontent.com/",
        "//evil.example/file", "file:///sdcard/test.apk",
        "https://127.0.0.1/local", "https://[::1]/x",
        "https://evil.example/\r\nLocation:new",
    )) failure(UpdateFailureKind.Invalid) { nextAssetRedirect(start,url,a,0) }
    failure(UpdateFailureKind.Invalid) { nextAssetRedirect(start,null,a,0) }
    failure(UpdateFailureKind.Invalid) { nextAssetRedirect(start,cdn.toASCIIString(),a,MAX_ASSET_REDIRECTS) }
    failure(UpdateFailureKind.Invalid) { nextAssetRedirect(start,"x".repeat(17000),a,0) }
  }

  @Test fun exactBytesAndDigestRequiredBeforeFileIsReady() = runTest {
    val output=ByteArrayOutputStream()
    val progress=mutableListOf<Long>()
    copyVerifiedUpdate(ByteArrayInputStream(payload),output,asset(),onBytes={progress.add(it)})
    assertArrayEquals(payload,output.toByteArray())
    assertEquals(payload.size.toLong(),progress.last())
    suspendFailure(UpdateFailureKind.Invalid) {
      copyVerifiedUpdate(ByteArrayInputStream(payload.copyOf(payload.size-1)),null,asset())
    }
    suspendFailure(UpdateFailureKind.Invalid) {
      copyVerifiedUpdate(ByteArrayInputStream(payload+byteArrayOf(7)),null,asset())
    }
    val wrong=payload.copyOf().apply { this[0]=42 }
    suspendFailure(UpdateFailureKind.Invalid) {
      copyVerifiedUpdate(ByteArrayInputStream(wrong),null,asset())
    }
    assertTrue(runCatching { ReleaseAsset("1.3.3",MAX_UPDATE_BYTES+1,"a".repeat(64)) }.isFailure)
    assertTrue(runCatching { ReleaseAsset("1.3.3",0,"a".repeat(64)) }.isFailure)
  }

  @Test fun brokenReadWriteAndZeroLengthLoopsFailClosed() = runTest {
    val broken=object:InputStream() { override fun read():Int=throw IOException("offline") }
    suspendFailure(UpdateFailureKind.Network) { copyVerifiedUpdate(broken,null,asset()) }
    suspendFailure(UpdateFailureKind.Storage) {
      copyVerifiedUpdate(broken,null,asset(),UpdateFailureKind.Storage)
    }
    val zero=object:InputStream() {
      override fun read():Int=0
      override fun read(b:ByteArray,off:Int,len:Int):Int=0
    }
    suspendFailure(UpdateFailureKind.Network) { copyVerifiedUpdate(zero,null,asset()) }
    val disk=object:OutputStream() { override fun write(b:Int) { throw IOException("full") } }
    suspendFailure(UpdateFailureKind.Storage) {
      copyVerifiedUpdate(ByteArrayInputStream(payload),disk,asset())
    }
  }

  @Test fun cancelDuringStreamingDoesNotContinueReadingOrPublishAnApk() = runTest {
    val bytes=ByteArray(200_000) { (it%37).toByte() }
    val a=asset(bytes)
    val cache=UpdateCache(temporary.newFolder())
    val first=CompletableDeferred<Unit>()
    val job=launch {
      UpdateFileTransaction(cache,a).use { transaction ->
        transaction.partial.outputStream().use { output ->
          copyVerifiedUpdate(ByteArrayInputStream(bytes),output,a) {
            first.complete(Unit)
            // Cancel the owning coroutine after the first actual chunk.
            throw CancellationException("test cancel")
          }
        }
        fail("cancelled download reached publish")
      }
    }
    first.await()
    job.join()
    assertTrue(job.isCancelled)
    assertFalse(cache.packageFile(a).exists())
    assertEquals(0,cache.staging.listFiles()!!.size)
  }

  @Test fun stagedApkOnlyAppearsInReadyAfterExplicitVerifiedPublish() {
    val a=asset()
    val cache=UpdateCache(temporary.newFolder())
    val unsafe=UpdateFileTransaction(cache,a)
    unsafe.use {
      it.partial.writeBytes(payload)
      val staged=it.stageForVerification()
      assertTrue(staged.exists())
      assertEquals(cache.staging,staged.parentFile)
      assertFalse(cache.packageFile(a).exists())
      // Simulate metadata/signature failure: close without committing.
    }
    assertEquals(0,cache.staging.listFiles()!!.size)
    assertFalse(cache.packageFile(a).exists())
    UpdateFileTransaction(cache,a).use {
      it.partial.writeBytes(payload)
      it.stageForVerification()
      it.publishVerified()
    }
    assertArrayEquals(payload,cache.packageFile(a).readBytes())
    assertEquals(0,cache.staging.listFiles()!!.size)
    assertEquals(cache.ready,cache.packageFile(a).parentFile)
  }

  @Test fun cachePruneRecoversKilledProcessWithoutRemovingRecentInstallerOrOtherFiles() {
    val root=temporary.newFolder()
    val now=System.currentTimeMillis()
    val cache=UpdateCache(root) { now }
    val orphan=File(cache.staging,"mesh-interrupted.part").apply { writeText("partial") }
    val unverified=File(cache.staging,"mesh-unverified.apk").apply { writeText("bad") }
    val recent=cache.packageFile(asset()).apply { writeText("recent"); setLastModified(now-1000) }
    val old=cache.packageFile(ReleaseAsset("1.3.4",1,"f".repeat(64))).apply {
      writeText("old"); setLastModified(now-25L*60*60*1000)
    }
    val unrelated=File(root,"do-not-delete.txt").apply { writeText("outside cache") }
    val unrelatedInDir=File(cache.ready,"unrelated.dat").apply { writeText("not an update") }
    cache.prune()
    assertFalse(orphan.exists())
    assertFalse(unverified.exists())
    assertFalse(old.exists())
    assertTrue(recent.exists())
    assertTrue(unrelated.exists())
    assertTrue(unrelatedInDir.exists())
  }

  @Test fun explicitlyHiddenManagedUpdateMenuIsNeverBypassed() {
    assertTrue(permitsManagedUpdates(ShowHide.Show,null))
    assertTrue(permitsManagedUpdates(ShowHide.Show,"show"))
    assertFalse(permitsManagedUpdates(ShowHide.Show,"hide"))
    assertFalse(permitsManagedUpdates(ShowHide.Hide,null))
    assertFalse(permitsManagedUpdates(ShowHide.Hide,"show"))
  }

  @Test fun noSpaceAndReservedHeadroom() {
    val a=asset()
    assertFalse(hasUpdateSpace(a.size,a))
    assertFalse(hasUpdateSpace(-1,a))
    assertFalse(hasUpdateSpace(a.size+16L*1024*1024-1,a))
    assertTrue(hasUpdateSpace(a.size+16L*1024*1024,a))
    assertTrue(hasUpdateCacheBudget(0,a))
    assertTrue(hasUpdateCacheBudget(MAX_UPDATE_BYTES*2-a.size,a))
    assertFalse(hasUpdateCacheBudget(MAX_UPDATE_BYTES*2-a.size+1,a))
    assertFalse(hasUpdateCacheBudget(-1,a))
  }

  @Test fun concurrentDownloadOrInstallRejectedAndCancellationReleasesGate() = runTest {
    val gate=UpdateWorkGate()
    val active=CompletableDeferred<Unit>()
    val job=launch { gate.run { active.complete(Unit); awaitCancellation() } }
    active.await()
    suspendFailure(UpdateFailureKind.Busy) { gate.run { fail("second request started") } }
    job.cancelAndJoin()
    assertEquals(123,gate.run { 123 })
    suspendFailure(UpdateFailureKind.Invalid) { gate.run { throw UpdateFailure(UpdateFailureKind.Invalid) } }
    assertEquals("ready",gate.run { "ready" })
  }

  @Test fun samePackageNewVersionCodeAndExactInstalledSignerAreMandatory() {
    val a=asset()
    val installed=UpdatePackageIdentity("com.tailscale.ipn.zh","1.3.2",300103020,setOf("trusted"))
    val good=installed.copy(versionName=a.version,versionCode=releaseVersionCode(a.version))
    fun accepted(x:UpdatePackageIdentity)=acceptsUpdatePackage(installed,x,a,installed.packageName)
    assertEquals(300103030L,releaseVersionCode("1.3.3"))
    assertTrue(accepted(good))
    for(bad in listOf(
        good.copy(packageName="com.other"),
        good.copy(versionName="1.3.4"),
        good.copy(versionCode=300103020),
        good.copy(versionCode=300103031),
        good.copy(versionCode=999999999),
        good.copy(signingCerts=emptySet()),
        good.copy(signingCerts=setOf("different")),
        good.copy(signingCerts=setOf("trusted","extra")),
    )) assertFalse("must refuse $bad",accepted(bad))
    assertFalse(acceptsUpdatePackage(installed.copy(versionName="1.3.3"),good,a,installed.packageName))
    assertFalse(acceptsUpdatePackage(installed.copy(versionCode=good.versionCode),good,a,installed.packageName))
    assertFalse(acceptsUpdatePackage(installed.copy(signingCerts=emptySet()),good.copy(signingCerts=emptySet()),a,installed.packageName))
    assertFalse(acceptsUpdatePackage(installed,good,a,"com.other"))
  }
}
