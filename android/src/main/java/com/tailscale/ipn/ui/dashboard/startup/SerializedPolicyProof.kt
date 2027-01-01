package com.tailscale.ipn.ui.dashboard.startup

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Local policy reads are serialized; announce every queued read before acquiring the load lock.
 * A stale overlapping result cannot reopen private UI and the final successful read always recovers. */
internal class SerializedPolicyProof {
  private val queue = Any()
  private val loadLock = Any()
  private var pending = 0
  private var revision = 0L
  private var previous: Any? = null
  private val scope = AtomicLong(0L)
  val scopeEpoch: Long get() = scope.get()
  private val _ready = MutableStateFlow<Long?>(null)
  val ready: StateFlow<Long?> = _ready

  fun load(applyAndSnapshot: () -> Any) {
    synchronized(queue) { pending++; _ready.value = null }
    synchronized(loadLock) {
      var success = false
      try {
        val snapshot = applyAndSnapshot()
        if(snapshot != previous) { previous = snapshot; scope.incrementAndGet() }
        success = true
      } finally {
        synchronized(queue) {
          val stamp = ++revision
          pending--
          if(pending == 0 && success) _ready.value = stamp
        }
      }
    }
  }
}
