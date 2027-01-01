package com.tailscale.ipn.ui.dashboard

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tailscale.ipn.ui.model.Tailcfg
import kotlin.math.*

internal fun Modifier.glass(base: Color, radius: Int = MeshStyle.cardRadius.value.toInt()): Modifier {
  val shape = RoundedCornerShape(radius.dp)
  return clip(shape).background(base.copy(alpha=.94f))
      .border(1.dp, base.copy(alpha=.25f), shape)
}

internal fun speed(b:Long):String = when {
  b >= 1048576 -> "%.1f MB/s".format(b/1048576.0)
  b >= 1024 -> "%.1f KB/s".format(b/1024.0)
  else -> "$b B/s"
}

internal enum class TopologyPath { Direct, Relay, Unknown }
internal data class TopologyPeer(val id: String, val label: String, val os: String, val online: Boolean,
    val status: String, val rate: FlowRate?, val path: TopologyPath)

@Composable
internal fun NodeField(
    nodes:List<Tailcfg.Node>, rates:Map<String,FlowRate>, topology:Boolean,
    selected:String?, label:(Tailcfg.Node)->String, select:(String?)->Unit,
    center:String, online:String, offline:String, latency:Map<String,String>, counters:Map<String,Counter>
) {
  val peers = nodes.map { n ->
    val activePath = counters[n.StableID]?.takeIf { it.Active }
    val path = when {
      !activePath?.CurAddr.isNullOrBlank() -> TopologyPath.Direct
      !activePath?.Relay.isNullOrBlank() || !activePath?.PeerRelay.isNullOrBlank() -> TopologyPath.Relay
      else -> TopologyPath.Unknown
    }
    TopologyPeer(n.StableID, label(n), n.Hostinfo.OS.orEmpty().lowercase(), n.Online == true,
        if (n.Online == true) latency[n.StableID] ?: online else offline, rates[n.StableID], path)
  }
  MeshTopologyField(peers, selected, select, center)
}

/** Production topology renderer used by the live adapter and the synthetic visual fixtures. */
@Composable
internal fun MeshTopologyField(peers: List<TopologyPeer>, selected: String?, select: (String?) -> Unit, center: String) {
  val pages = peers.chunked(6).ifEmpty { listOf(emptyList()) }
  val pager = rememberPagerState(pageCount = { pages.size })
  val c = MaterialTheme.colorScheme
  val motion = meshMotionEnabled()
  val large = LocalDensity.current.fontScale >= 1.5f
  HorizontalPager(pager, Modifier.fillMaxWidth()) { page ->
    val batch = pages.getOrNull(page).orEmpty()
    val active = batch.any { n -> n.online && n.rate?.let { it.down > 0 || it.up > 0 } == true }
    val phase = if(active && motion) rememberInfiniteTransition(label="measuredActivity").animateFloat(
        0f,1f,infiniteRepeatable(tween(1600,easing=LinearEasing)),label="activityPosition")
        else remember { mutableFloatStateOf(.55f) }
    val positions = batch.indices.map { i ->
      val angle = 2*PI*i/max(1,batch.size)-PI/2
      Offset(.5f + .34f*cos(angle).toFloat(), .5f + .34f*sin(angle).toFloat())
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=MeshStyle.edge).height(if(large) 420.dp else 320.dp)) {
      val w=maxWidth; val h=maxHeight
      Canvas(Modifier.matchParentSize()) {
        val step=12.dp.toPx()
        // A restrained, static lattice is decorative. Only measured paths animate.
        for(row in 1 until (size.height/step).toInt()) for(col in 1 until (size.width/step).toInt()) {
          val q=Offset(col*step,row*step)
          val near=(1f-(q-this.center).getDistance()/size.maxDimension).coerceIn(.15f,1f)
          drawCircle(c.outline.copy(alpha=.12f*near),1.dp.toPx(),q)
        }
        val dots=positions.map { Offset(it.x*size.width,it.y*size.height) }
        val origin=this.center
        val t=phase.value
        dots.forEachIndexed { i,p ->
          val n=batch[i]
          if(n.online) {
            val dash = when(n.path) { TopologyPath.Direct->null; TopologyPath.Relay->floatArrayOf(6f,5f); TopologyPath.Unknown->floatArrayOf(2f,5f) }
            drawLine(c.secondary.copy(alpha=.43f),origin,p,1.25.dp.toPx(),
                pathEffect=dash?.let { PathEffect.dashPathEffect(floatArrayOf(it[0]*density,it[1]*density)) })
            n.rate?.let { r ->
              if(r.down>0L) drawCircle(c.secondary,2.8.dp.toPx(),p+(origin-p)*t)
              if(r.up>0L) drawCircle(c.secondary,2.8.dp.toPx(),origin+(p-origin)*t,style=Stroke(1.2.dp.toPx()))
            }
          }
        }
      }
      Column(Modifier.align(Alignment.Center), horizontalAlignment=Alignment.CenterHorizontally) {
        Box(Modifier.size(46.dp).clip(RoundedCornerShape(13.dp)).background(c.surfaceContainerHigh),
            contentAlignment=Alignment.Center) { BrandMark(Modifier.size(38.dp),framed=false) }
        Text(center, style=MaterialTheme.typography.labelMedium, color=c.onSurface,
            fontWeight=FontWeight.SemiBold, modifier=Modifier.background(c.background))
      }
      batch.forEachIndexed { i,n ->
        val p=positions[i]
        val width=minOf(if(large) 110.dp else 98.dp,w*.31f)
        Column(Modifier.offset(w*p.x-width/2,h*p.y-20.dp).width(width)
            .clip(RoundedCornerShape(10.dp)).clickable { select(if(selected==n.id) null else n.id) },
            horizontalAlignment=Alignment.CenterHorizontally) {
          Box(Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(
              if(selected==n.id) c.secondary.copy(.16f) else c.surfaceContainerLow)
              .then(if(selected==n.id) Modifier.border(1.dp,c.secondary,RoundedCornerShape(11.dp)) else Modifier),
              contentAlignment=Alignment.Center) {
            Icon(glyph(n.os),null,Modifier.size(23.dp),tint=if(n.online)c.onSurface else c.onSurfaceVariant)
          }
          Text(n.label,maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Medium,
              fontSize=12.sp,lineHeight=16.sp, color=if(n.online)c.onSurface else c.onSurfaceVariant,
              modifier=Modifier.background(c.background))
          Text(n.status, fontSize=11.sp,lineHeight=15.sp,color=if(n.online)c.secondary else c.onSurfaceVariant,
              modifier=Modifier.background(c.background))
        }
      }
    }
  }
  if(pages.size>1) Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
    Text("‹  ${pager.currentPage+1} / ${pages.size}  ›",style=MaterialTheme.typography.labelMedium)
  }
}
