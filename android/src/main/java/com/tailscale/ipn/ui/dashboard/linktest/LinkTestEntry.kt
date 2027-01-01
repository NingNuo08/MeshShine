// SPDX-License-Identifier: BSD-3-Clause
package com.tailscale.ipn.ui.dashboard.linktest

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tailscale.ipn.R
import java.text.NumberFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun LinkTestEntry(peerStableId:String,online:Boolean) = key(peerStableId) {
    var opened by remember { mutableStateOf(false) }
    ListItem(
        modifier=Modifier.clickable(enabled=online){opened=true},
        headlineContent={Text(stringResource(R.string.mesh_link_title))},
        supportingContent={Text(stringResource(R.string.mesh_link_open))},
    )
    if(opened && online) LinkTestDialog(peerStableId){opened=false}
}
private fun number(v:Double,digits:Int)=NumberFormat.getNumberInstance().apply { maximumFractionDigits=digits }.format(v)
private fun mib(n:Long)=number(n/1048576.0,2)
private fun message(i:LinkIssue)=when(i){
    LinkIssue.INVALID->R.string.mesh_link_invalid
    LinkIssue.BUSY->R.string.mesh_link_busy
    LinkIssue.UNAVAILABLE->R.string.mesh_link_unavailable
    LinkIssue.ROUTE_CHANGED->R.string.mesh_link_changed
    LinkIssue.REFUSED->R.string.mesh_link_refused
    LinkIssue.PEER_IDENTITY->R.string.mesh_link_identity
    LinkIssue.TIMEOUT->R.string.mesh_link_timeout
    LinkIssue.DISCONNECTED->R.string.mesh_link_disconnected
    LinkIssue.CANCELLED->R.string.mesh_link_cancelled
    LinkIssue.PROTOCOL->R.string.mesh_link_protocol
}
@Composable
private fun SampleRow(direction:Int,s:LinkSample){
    val c=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
        Text(stringResource(direction),color=c.onSurfaceVariant)
        Text(stringResource(R.string.mesh_link_value,number(s.mbps,2)),style=MaterialTheme.typography.titleMedium)
    }
    Text(stringResource(R.string.mesh_link_meta,mib(s.payloadBytes),number(s.elapsedNanos/1e9,3)),style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
    if(s.reachedByteCap || s.shortSample){
        val flags=listOfNotNull(if(s.reachedByteCap)stringResource(R.string.mesh_link_cap)else null,
            if(s.shortSample)stringResource(R.string.mesh_link_short)else null)
        Text(flags.joinToString(" · "),style=MaterialTheme.typography.labelSmall,color=c.primary)
    }
}
@Composable
internal fun LinkTestDialog(stableId:String,onDismiss:()->Unit){
    val compatible=Build.VERSION.SDK_INT>=Build.VERSION_CODES.TIRAMISU
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val owner=LocalLifecycleOwner.current
    var code by remember {mutableStateOf("")} // Credentials are never saved to a Bundle, preferences or a log.
    var active by remember {mutableStateOf(false)}
    var job by remember {mutableStateOf<Job?>(null)}
    var result by remember {mutableStateOf<LinkResult?>(null)}
    var issue by remember {mutableStateOf<LinkIssue?>(null)}
    var state by remember {mutableStateOf<LinkProgress?>(null)}
    val dismiss by rememberUpdatedState(onDismiss)
    DisposableEffect(owner,stableId){
        val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_STOP){job?.cancel();code="";dismiss()}}
        owner.lifecycle.addObserver(observer)
        onDispose{owner.lifecycle.removeObserver(observer);job?.cancel()}
    }
    fun close(){job?.cancel();code="";onDismiss()}
    AlertDialog(onDismissRequest={close()}, title={Text(stringResource(R.string.mesh_link_title))},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            val measured=result
            if(!compatible){ Text(stringResource(R.string.mesh_link_unavailable)) }else if(measured!=null){
                SampleRow(R.string.mesh_link_up,measured.upload)
                HorizontalDivider()
                SampleRow(R.string.mesh_link_down,measured.download)
                Text(stringResource(R.string.mesh_link_result),style=MaterialTheme.typography.bodySmall)
            }else if(active){
                val p=state
                if(p==null)Text(stringResource(R.string.mesh_link_preparing))
                else Text(stringResource(R.string.mesh_link_progress,stringResource(if(p.direction==Direction.UPLOAD)R.string.mesh_link_up else R.string.mesh_link_down),mib(p.payloadBytes),mib(p.byteCap)))
                LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
            }else{
                Text(stringResource(R.string.mesh_link_intro),style=MaterialTheme.typography.bodyMedium)
                OutlinedTextField(value=code,onValueChange={if(it.length<=116)code=it},singleLine=true,
                    label={Text(stringResource(R.string.mesh_link_pair))},visualTransformation=PasswordVisualTransformation(),
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),modifier=Modifier.fillMaxWidth())
                issue?.let{Text(stringResource(message(it)),style=MaterialTheme.typography.bodySmall)}
            }
        }},
        confirmButton={
            if(compatible&&!active&&result==null)TextButton(enabled=code.isNotBlank(),onClick={
                val supplied=code.trim();code="";active=true;state=null;issue=null
                job=scope.launch{
                    try{result=runAndroidLinkTest(ctx,stableId,supplied){p->scope.launch{if(active)state=p}}}
                    catch(e:CancellationException){throw e}
                    catch(e:LinkError){issue=e.issue}
                    catch(_:Exception){issue=LinkIssue.UNAVAILABLE}
                    finally{active=false}
                }
            }){Text(stringResource(R.string.mesh_link_start))}
        },
        dismissButton={TextButton(onClick={close()}){Text(stringResource(if(active)R.string.mesh_link_stop else R.string.mesh_link_close))}}
    )
}
