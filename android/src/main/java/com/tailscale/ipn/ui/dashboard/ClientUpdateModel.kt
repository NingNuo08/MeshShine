package com.tailscale.ipn.ui.dashboard

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.concurrent.atomic.AtomicLong
import com.tailscale.ipn.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class UpdateStage { Idle, Downloading, Verifying, Cancelling, Ready, CheckingForInstall }

internal data class ClientUpdateState(
    val checking: Boolean = false,
    val message: Int? = null,
    val asset: ReleaseAsset? = null,
    val stage: UpdateStage = UpdateStage.Idle,
    val bytes: Long = 0,
    val error: UpdateFailureKind? = null,
) {
  val working get() = checking || stage in setOf(UpdateStage.Downloading, UpdateStage.Verifying,
      UpdateStage.Cancelling, UpdateStage.CheckingForInstall)
}

internal interface ClientUpdateOperations {
  suspend fun check(): ReleaseAsset?
  suspend fun download(asset:ReleaseAsset,onBytes:(Long)->Unit,onVerifying:()->Unit)
  suspend fun prepareInstall(asset:ReleaseAsset):Uri
}

private class AndroidClientUpdateOperations(context:Context):ClientUpdateOperations {
  private val app=context.applicationContext
  override suspend fun check(): ReleaseAsset? {
    pruneUpdateCache(app)
    return withContext(Dispatchers.IO) { checkReleaseAsset() }
  }
  override suspend fun download(asset:ReleaseAsset,onBytes:(Long)->Unit,onVerifying:()->Unit) =
      downloadRelease(app,asset,onBytes,onVerifying)
  override suspend fun prepareInstall(asset:ReleaseAsset):Uri = prepareUpdateInstall(app,asset)
}

/** Route-scoped state survives configuration changes; popping About cancels its download. */
internal class ClientUpdateModel(private val operations: ClientUpdateOperations) : ViewModel() {
  constructor(context:Context):this(AndroidClientUpdateOperations(context))
  private val mutableState=MutableStateFlow(ClientUpdateState())
  val state=mutableState.asStateFlow()
  private var work:Job?=null
  private val generation=AtomicLong(0)
  @Volatile private var policyVisible=true
  private fun active(id:Long):Boolean = policyVisible && generation.get()==id
  private fun occupied():Boolean = work?.isCompleted==false

  fun check() {
    if(!policyVisible || mutableState.value.working || occupied()) return
    val id=generation.incrementAndGet()
    mutableState.value=ClientUpdateState(checking=true)
    work=viewModelScope.launch {
      try {
        val asset=operations.check()
        if(active(id)) mutableState.value=ClientUpdateState(asset=asset,
            message=if(asset==null) R.string.client_current else null)
      } catch(e:CancellationException) {
        if(active(id)) mutableState.value=ClientUpdateState()
        throw e
      } catch(_:Exception) {
        if(active(id)) mutableState.value=ClientUpdateState(message=R.string.client_error)
      } finally { if(generation.get()==id) work=null }
    }
  }

  fun download() {
    val current=mutableState.value
    val asset=current.asset ?: return
    if(!policyVisible || current.working || current.stage==UpdateStage.Ready || occupied()) return
    val id=generation.incrementAndGet()
    mutableState.value=current.copy(stage=UpdateStage.Downloading,bytes=0,error=null,message=null)
    work=viewModelScope.launch {
      try {
        operations.download(asset,
            onBytes={ bytes -> mutableState.update {
              // Cancellation and policy invalidation are visible immediately, before IO returns.
              if(!active(id) || it.stage==UpdateStage.Cancelling) it
              else it.copy(bytes=bytes,stage=UpdateStage.Downloading)
            }},
            onVerifying={ mutableState.update {
              if(!active(id) || it.stage==UpdateStage.Cancelling) it
              else it.copy(stage=UpdateStage.Verifying,bytes=asset.size)
            }})
        if(active(id)) mutableState.value=current.copy(stage=UpdateStage.Ready,bytes=asset.size,error=null,message=null)
      } catch(e:CancellationException) {
        if(active(id)) mutableState.value=current.copy(stage=UpdateStage.Idle,bytes=0,error=null,message=R.string.mesh_update_cancelled)
        throw e
      } catch(e:UpdateFailure) {
        if(active(id)) mutableState.value=current.copy(stage=UpdateStage.Idle,bytes=0,message=null,error=e.kind)
      } catch(_:Exception) {
        if(active(id)) mutableState.value=current.copy(stage=UpdateStage.Idle,bytes=0,message=null,error=UpdateFailureKind.Storage)
      } finally { if(generation.get()==id) work=null }
    }
  }

  /** A changed management policy invalidates both active work and stale callbacks. */
  fun setPolicyVisible(visible:Boolean) {
    if(policyVisible==visible) return
    policyVisible=visible
    generation.incrementAndGet()
    work?.cancel()
    mutableState.value=if(visible) ClientUpdateState() else ClientUpdateState(error=UpdateFailureKind.InstallBlocked)
  }

  fun cancel() {
    val current=mutableState.value
    if(current.stage !in setOf(UpdateStage.Downloading,UpdateStage.Verifying)) return
    mutableState.update { it.copy(stage=UpdateStage.Cancelling) }
    work?.cancel()
  }

  /** Invoked by a visible user click, never by a lifecycle or periodic callback. */
  suspend fun verifiedInstallUri(): Uri? {
    val current=mutableState.value
    val asset=current.asset ?: return null
    if(!policyVisible || current.working || current.stage!=UpdateStage.Ready || occupied()) return null
    val id=generation.incrementAndGet()
    mutableState.value=current.copy(stage=UpdateStage.CheckingForInstall,error=null,message=null)
    return try {
      val uri=operations.prepareInstall(asset)
      if(!active(id)) return null
      mutableState.value=current.copy(error=null,message=null)
      uri
    } catch(e:CancellationException) {
      if(active(id)) mutableState.value=current
      throw e
    } catch(e:UpdateFailure) {
      val lost=e.kind in setOf(UpdateFailureKind.Invalid,UpdateFailureKind.Missing)
      if(active(id)) mutableState.value=current.copy(stage=if(lost) UpdateStage.Idle else UpdateStage.Ready,
          bytes=if(lost) 0 else asset.size,error=e.kind,message=null)
      null
    } catch(_:Exception) {
      if(active(id)) mutableState.value=current.copy(error=UpdateFailureKind.Storage,message=null)
      null
    }
  }

  fun showInstallError(kind:UpdateFailureKind) {
    if(policyVisible) mutableState.update { it.copy(error=kind,message=null) }
  }

  fun showPermissionHint() {
    if(policyVisible) mutableState.update { it.copy(error=null,message=R.string.mesh_update_allow_install) }
  }
}
