package com.tailscale.ipn.ui

import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.dashboard.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ClientUpdateModelTest {
  private val asset=ReleaseAsset("1.3.3",256L,"a".repeat(64))

  private inner class Fake:ClientUpdateOperations {
    var checks=0
    var downloads=0
    var prepares=0
    var waitForCancel=false
    var nextError:UpdateFailureKind?=null
    override suspend fun check():ReleaseAsset? { checks++; return asset }
    override suspend fun download(asset:ReleaseAsset,onBytes:(Long)->Unit,onVerifying:()->Unit) {
      downloads++
      onBytes(asset.size/2)
      if(waitForCancel) awaitCancellation()
      nextError?.let { throw UpdateFailure(it) }
      onBytes(asset.size)
      onVerifying()
    }
    override suspend fun prepareInstall(asset:ReleaseAsset):Uri {
      prepares++
      throw UpdateFailure(UpdateFailureKind.Invalid)
    }
  }

  @Test fun repeatedClicksNeverStartDuplicateChecksOrDownloadsAndCancellationClearsState()=runTest {
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
    val fake=Fake().apply { waitForCancel=true }
    val model=ClientUpdateModel(fake)
    try {
      model.check(); model.check()
      runCurrent()
      assertEquals(1,fake.checks)
      assertEquals(asset,model.state.value.asset)
      model.download(); model.download()
      runCurrent()
      assertEquals(1,fake.downloads)
      assertEquals(UpdateStage.Downloading,model.state.value.stage)
      assertEquals(asset.size/2,model.state.value.bytes)
      model.cancel()
      assertEquals(UpdateStage.Cancelling,model.state.value.stage)
      // The same route-scoped model's state remains available through a new observer.
      assertEquals(UpdateStage.Cancelling,model.state.value.stage)
      runCurrent()
      assertEquals(UpdateStage.Idle,model.state.value.stage)
      assertEquals(0L,model.state.value.bytes)
      assertEquals(R.string.mesh_update_cancelled,model.state.value.message)
      fake.waitForCancel=false
      model.download(); runCurrent()
      assertEquals(UpdateStage.Ready,model.state.value.stage)
      assertEquals(asset.size,model.state.value.bytes)
      assertEquals(0,fake.prepares) // Ready never implies install.
    } finally {
      model.viewModelScope.cancel()
      Dispatchers.resetMain()
    }
  }

  @Test fun policyHideInvalidatesInFlightStateAndPreventsNewWorkUntilRestored()=runTest {
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
    val fake=Fake().apply { waitForCancel=true }
    val model=ClientUpdateModel(fake)
    try {
      model.check(); runCurrent(); model.download(); runCurrent()
      assertEquals(UpdateStage.Downloading,model.state.value.stage)
      model.setPolicyVisible(false)
      runCurrent()
      assertNull(model.state.value.asset)
      assertEquals(UpdateFailureKind.InstallBlocked,model.state.value.error)
      model.check(); model.download(); runCurrent()
      assertEquals(1,fake.checks)
      assertEquals(1,fake.downloads)
      model.setPolicyVisible(true)
      model.check(); runCurrent()
      assertEquals(2,fake.checks)
      assertEquals(asset,model.state.value.asset)
      assertNull(model.state.value.error)
    } finally {
      model.viewModelScope.cancel()
      Dispatchers.resetMain()
    }
  }

  @Test fun failedDownloadCanBeRetriedAndReadyRequiresAnotherExplicitInstallAction()=runTest {
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
    val fake=Fake().apply { nextError=UpdateFailureKind.Network }
    val model=ClientUpdateModel(fake)
    try {
      model.check(); runCurrent(); model.download(); runCurrent()
      assertEquals(UpdateStage.Idle,model.state.value.stage)
      assertEquals(UpdateFailureKind.Network,model.state.value.error)
      fake.nextError=null
      model.download(); runCurrent()
      assertEquals(UpdateStage.Ready,model.state.value.stage)
      assertEquals(0,fake.prepares)
      model.showPermissionHint()
      assertEquals(R.string.mesh_update_allow_install,model.state.value.message)
      assertEquals(0,fake.prepares)
      assertNull(model.verifiedInstallUri())
      assertEquals(1,fake.prepares)
      assertEquals(UpdateStage.Idle,model.state.value.stage)
      assertEquals(UpdateFailureKind.Invalid,model.state.value.error)
    } finally {
      model.viewModelScope.cancel()
      Dispatchers.resetMain()
    }
  }
}
