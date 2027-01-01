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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tailscale.ipn.ui.model.Tailcfg
import kotlin.math.*

internal fun Modifier.glass(base: Color, radius: Int = MeshStyle.cardRadius.value.toInt()): Modifier {
  val shape = RoundedCornerShape(radius.dp)
  return clip(shape).background(base.copy(alpha=.94f))
      .background(Brush.verticalGradient(listOf(Color.White.copy(.085f), Color.Transparent,Color.White.copy(.018f))))
      .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(.29f), Color.Gray.copy(.09f),Color.White.copy(.17f))),shape)
}

internal fun speed(b:Long):String = when {
  b >= 1048576 -> "%.1f MB/s".format(b/1048576.0)
  b >= 1024 -> "%.1f KB/s".format(b/1024.0)
  else -> "$b B/s"
}

@Composable
internal fun NodeField(
    nodes:List<Tailcfg.Node>, rates:Map<String,FlowRate>, topology:Boolean,
    selected:String?, label:(Tailcfg.Node)->String, select:(String?)->Unit,
    center:String, online:String, offline:String, latency:Map<String,String>, counters:Map<String,Counter>
) {
  val pages = nodes.chunked(6).ifEmpty { listOf(emptyList()) }
  val pager = rememberPagerState(pageCount={pages.size})
  val c = MaterialTheme.colorScheme
  HorizontalPager(pager,Modifier.fillMaxWidth()) { page ->
    val batch = pages.getOrNull(page).orEmpty()
    val active = batch.any { n -> rates[n.StableID]?.let { it.down>0 || it.up>0 } == true }
    val phase = if (active) rememberInfiniteTransition(label="traffic").animateFloat(
        0f,1f,infiniteRepeatable(tween(1600,easing=LinearEasing)),label="ripple")
        else remember { mutableFloatStateOf(0f) }
    val positions = batch.indices.map { i ->
      if (topology) {
        val angle = 2*PI*i/max(1,batch.size) - PI/2
        Offset(.5f + .35f*cos(angle).toFloat(), .5f + .35f*sin(angle).toFloat())
      } else {
        val count = if(batch.size<=3) batch.size else if(i<3) 3 else batch.size-3
        Offset((i%3+.5f)/count, if(batch.size<=3) .48f else if(i<3) .25f else .73f)
      }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(if(topology) 356.dp else if(batch.size<=3) 144.dp else 212.dp)) {
      val w=maxWidth
      val h=maxHeight
      Canvas(Modifier.matchParentSize()) {
        val step=9.dp.toPx()
        val dots=positions.map { Offset(it.x*size.width,it.y*size.height-10.dp.toPx()) }
        val t=phase.value
        val waves = dots.mapIndexedNotNull { i,p ->
          val r=rates[batch[i].StableID] ?: return@mapIndexedNotNull null
          if (r.down+r.up==0L) null else Triple(p,r, (ln(1.0+r.down+r.up)/16).toFloat().coerceIn(.26f,1f))
        }
        for (row in 0..(size.height/step).toInt()) for (col in 0..(size.width/step).toInt()) {
          val q=Offset(col*step,row*step)
          val fade=min(1f,min(q.y,size.height-q.y)/(step*3))
          var strength=0f
          var tint=c.onSurface
          for ((p,r,gain) in waves) {
            val d=(q-p).getDistance()/step
            val incoming=q.y<=p.y
            val amount=if(incoming) r.down else r.up
            if(amount==0L) continue
            val a=(1f-abs(d-11*t)/2.2f).coerceAtLeast(0f)*(1f-t)*gain
            if(a>strength) { strength=a; tint=if(incoming) c.tertiary else c.secondary }
          }
          drawCircle(tint.copy(alpha=fade*(.13f+strength*.85f)),step*(.105f+strength*.20f),q)
        }
        dots.forEachIndexed { i,p ->
          val node=batch[i]
          val color=if(node.Online==true) c.secondary else c.onSurfaceVariant
          if (topology && node.Online==true) {
            val origin=this.center.copy(y=this.center.y-10.dp.toPx())
            val path = counters[node.StableID]?.takeIf { it.Active }
            val dash = when {
              !path?.CurAddr.isNullOrBlank() -> null
              !path?.PeerRelay.isNullOrBlank() || !path?.Relay.isNullOrBlank() -> floatArrayOf(8f,5f)
              else -> floatArrayOf(2f,5f)
            }
            drawLine(color.copy(.60f),origin,p,1.4.dp.toPx(),
                pathEffect=dash?.let { PathEffect.dashPathEffect(floatArrayOf(it[0]*density,it[1]*density)) })
            rates[node.StableID]?.let { r ->
              if (r.down>0) drawCircle(c.tertiary,3.dp.toPx(),p+(origin-p)*t)
              if (r.up>0) drawCircle(c.secondary,3.dp.toPx(),origin+(p-origin)*t)
            }
          }
          drawCircle(color.copy(.14f),14.dp.toPx(),p)
          drawCircle(color,5.dp.toPx(),p)
          if(node.StableID==selected) drawCircle(color,12.dp.toPx(),p,style=androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
        }
      }
      if(topology) Column(Modifier.align(Alignment.Center).width(78.dp).glass(c.surface,16).padding(9.dp),
          horizontalAlignment=Alignment.CenterHorizontally) {
        Text("●",color=c.tertiary)
        Text(center,fontSize=12.sp,maxLines=1)
      }
      batch.forEachIndexed { i,n ->
        val p=positions[i]
        val width=minOf(100.dp,w*.29f)
        Column(Modifier.offset(w*p.x-width/2,h*p.y-34.dp).width(width).height(80.dp)
            .clip(RoundedCornerShape(12.dp)).clickable { select(if(selected==n.StableID) null else n.StableID) },
            horizontalAlignment=Alignment.CenterHorizontally) {
          Spacer(Modifier.height(39.dp))
          Text(label(n),maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold,
              fontSize=12.sp,lineHeight=17.sp, color=c.onSurface, modifier=Modifier.background(c.background.copy(.85f)))
          if(topology) Text(if(n.Online==true) latency[n.StableID] ?: online else offline,
              fontSize=11.sp,lineHeight=15.sp,color=if(n.Online==true)c.secondary else c.onSurfaceVariant)
        }
      }
    }
  }
  if(pages.size>1) Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
    Text("‹   ${pager.currentPage+1} / ${pages.size}   ›",style=MaterialTheme.typography.labelMedium)
  }
}
