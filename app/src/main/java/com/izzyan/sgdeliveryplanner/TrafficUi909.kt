package com.izzyan.sgdeliveryplanner

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.*

internal fun time909(epoch:Long,full:Boolean=false):String=if(epoch<=0)"Unavailable" else
    DateTimeFormatter.ofPattern(if(full)"d MMM yyyy, h:mm:ss a 'SGT'" else "h:mm a",Locale.ENGLISH)
        .withZone(ZoneId.of("Asia/Singapore")).format(Instant.ofEpochMilli(epoch))
internal fun status909(live:LiveTraffic909):String {
    val stamp=minOf(live.speeds.time,live.incidents.time)
    return when {
        !live.enabled -> "LIVE TRAFFIC OFF"
        live.registration.state=="required" -> "OPEN TRAFFIC TO ACTIVATE"
        live.registration.state=="revoked" -> "ACCESS REVOKED"
        live.outside -> "OUTSIDE LTA COVERAGE"
        !live.fixAvailable || stamp<=0 -> "TRAFFIC UNAVAILABLE"
        !live.connected || !live.speeds.valid(live.now) || !live.incidents.valid(live.now) -> "TRAFFIC OUTDATED · "+time909(stamp)
        !live.covered -> "OUTSIDE LTA COVERAGE"
        live.layerError -> "TRAFFIC LAYER UNAVAILABLE"
        else -> "LIVE TRAFFIC · Updated "+time909(stamp)
    }
}
@Composable internal fun TrafficBadge909(status:String,warning:String?) {
    Surface(color=PremiumNavy.copy(alpha=.94f),shape=RoundedCornerShape(8.dp)){
        Column(Modifier.padding(horizontal=9.dp,vertical=4.dp)){
            Text(status,color=Color.White,fontSize=11.sp,lineHeight=14.sp)
            if(warning!=null)Text(warning,color=PremiumGold,fontSize=13.sp,lineHeight=16.sp)
        }
    }
}
@Composable internal fun TrafficStatus909(live:LiveTraffic909) {
    TrafficBadge909(status909(live),live.warning)
}
@Composable internal fun TrafficLegend909() {
    Text("Navigation Route Traffic",color=PremiumGold)
    listOf(BLUE910 to "Normal / no current match","#FFC107" to "Slow traffic","#EF4444" to "Heavy congestion","#991B1B" to "Severe congestion").forEach{(rgb,label)->
        Row(Modifier.padding(vertical=2.dp)){
            Box(Modifier.padding(top=5.dp,end=8.dp).size(32.dp,8.dp).background(Color(android.graphics.Color.parseColor(rgb)),RoundedCornerShape(4.dp)))
            Text(label,color=Color.White,fontSize=13.sp)
        }
    }
    Text("Islandwide Road Traffic",color=PremiumGold)
    Flow909.entries.forEach{flow->
        Row(Modifier.padding(vertical=2.dp)){
            Box(Modifier.padding(top=5.dp,end=8.dp).size(15.dp,9.dp)
                .background(Color(android.graphics.Color.parseColor(flow.rgb)),RoundedCornerShape(4.dp)))
            Text(when(flow){
                Flow909.UNKNOWN->"Unavailable or outdated"
                Flow909.SMOOTH->"Smooth traffic"
                Flow909.SLOW->"Slow traffic"
                Flow909.HEAVY->"Heavy congestion"
                Flow909.SEVERE->"Severe congestion"
            },fontSize=13.sp,color=Color.White)
        }
    }
    Kind909.entries.filter{it!=Kind909.CAMERA}.chunked(2).forEach{pair->
        Row(Modifier.fillMaxWidth()){pair.forEach{k->
            Row(Modifier.weight(1f),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                IncidentIcon910(k)
                Text(when(k){Kind909.WORKS->"Roadworks";Kind909.CLOSURE->"Road closure";else->k.name.lowercase().replaceFirstChar{it.uppercase()}},color=Color.White,fontSize=12.sp)
            }
        }}
    }
}
@Composable private fun IncidentIcon910(k:Kind909){
    if(k!=Kind909.CAMERA) Image(androidx.compose.ui.res.painterResource(resource910(k)),null,Modifier.size(32.dp).padding(2.dp))
}
private fun stationary909(s:NavigationSession):Boolean {
    val loc=s.location?:return false
    return s.live.fixAvailable && loc.hasSpeed() && loc.speed in 0f..0.4f && loc.accuracy<=15 &&
        SystemClock.elapsedRealtime()-loc.elapsedRealtimeNanos/1000000 in 0..2000
}
@Composable internal fun TrafficSettings909(s:NavigationSession,close:()->Unit,local:()->Unit) {
    val live=s.live
    val scope=rememberCoroutineScope()
    val uri=LocalUriHandler.current
    AlertDialog(onDismissRequest=close,containerColor=PremiumNavy,title={Text("Traffic",color=PremiumGold)},
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    Text("Live Traffic",color=Color.White,modifier=Modifier.padding(top=10.dp))
                    Switch(checked=live.enabled,onCheckedChange={s.toggleLive909()})
                }
                Text(status909(live),color=PremiumGold,fontSize=12.sp)
                RegistrationPanel911(live)
                TrafficLegend909()
                TextButton(enabled=live.visible && !live.cameras.busy,onClick={
                    live.showCameras=!live.showCameras
                    if(live.showCameras)scope.launch{live.cameras.refresh(live.client)}
                }){Text(if(live.showCameras)"Hide LTA camera locations" else "Show LTA camera locations",color=PremiumGold)}
                if(live.showCameras)Text(if(live.cameras.busy)"Loading camera locations…" else
                    if(live.cameras.data.isNullOrEmpty())"Camera locations unavailable" else
                        "Tap a camera when safely parked.",color=Color.White,fontSize=12.sp)
                TextButton(enabled=!live.enabled,onClick=local){
                    Text(if(s.localTrafficVisible)"Disable local estimates" else "Local estimates only (Live Traffic off)")
                }
                HorizontalDivider()
                Text("Contains information from LTA DataMall",color=PremiumGold,fontSize=14.sp)
                listOf("Traffic Speed Bands V4" to live.speeds,"Traffic Incidents" to live.incidents,
                    "Traffic Images" to live.cameras).forEach{(name,feed)->
                    Text(name+"\nLast accessed and refreshed\n"+time909(feed.time,true),
                        fontSize=12.sp,lineHeight=16.sp,color=Color.White)
                }
                Text("Made available under the Singapore Open Data Licence version 1.0. No government endorsement is implied.",
                    fontSize=12.sp,lineHeight=16.sp,color=Color.White)
                TextButton(onClick={uri.openUri("https://data.gov.sg/open-data-licence")}){Text("Singapore Open Data Licence",color=PremiumGold)}

            }
        },confirmButton={TextButton(onClick=close){Text("Done",color=PremiumGold)}})
}
@Composable internal fun Incident909(site:Site909,metres:Double?,updated:Long,stale:Boolean) {
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        IncidentIcon910(site.kind)
        Text(site.type,color=PremiumGold,fontSize=20.sp)
        site.road?.let{Text(it,color=Color.White,fontSize=17.sp)}
        site.direction?.let{Text("Towards $it",color=Color.White)}
        if(metres!=null)Text(metricDistance(metres)+" away · straight line",color=Color.LightGray,fontSize=13.sp)
        if(site.message.isNotBlank())Text(site.message,color=Color.White,fontSize=14.sp)
        site.reported?.let{Text("Reported $it SGT",color=Color.LightGray,fontSize=12.sp)}
        Text((if(stale)"Outdated · " else "Updated ")+time909(updated,true),color=PremiumGold,fontSize=12.sp)
    }
}
@Composable internal fun TrafficDetail909(session:NavigationSession) {
    val live=session.live
    val key=live.selected?:return
    val site=live.sites.firstOrNull{it.key==key}
    if(site==null){LaunchedEffect(key){live.selected=null};return}
    val metres=session.location?.let{navigationDistance(GpsPoint(it.latitude,it.longitude),site.point)}
    val camera=site.kind==Kind909.CAMERA
    val close:()->Unit={live.selected=null}
    val stopped=stationary909(session)
    var refresh by remember(key){mutableIntStateOf(0)}
    var bmp by remember(key){mutableStateOf<Bitmap?>(null)}
    var hint by remember(key){mutableStateOf("")}
    LaunchedEffect(key,stopped,refresh){
        bmp=null
        if(!camera || !stopped)return@LaunchedEffect
        hint="Loading…"
        delay(2000)
        if(!stationary909(session))return@LaunchedEffect
        try{
            live.cameras.refresh(live.client)
            require(live.cameras.valid(System.currentTimeMillis()))
            val link=live.cameras.data?.find{it.key==key}?.image?:error("Unavailable")
            if(stationary909(session))bmp=live.client.image(link)
            hint=""
        }catch(e:CancellationException){throw e}
        catch(_:Exception){hint="Image unavailable. Try again later."}
    }
    AlertDialog(onDismissRequest=close,containerColor=PremiumNavy,text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
            val feed=if(camera)live.cameras else live.incidents
            Incident909(site,metres,feed.time,!live.connected || !feed.valid(live.now))
            if(camera){
                Text("ID "+site.id+" · "+String.format(Locale.ENGLISH,"%.5f, %.5f",site.point.lat,site.point.lon),color=Color.White)
                if(!stopped)Text("Park safely to view camera images.",color=PremiumGold)
                else{
                    if(hint.isNotEmpty())Text(hint,color=Color.White)
                    bmp?.let{image->Image(image.asImageBitmap(),"Latest traffic image",Modifier.fillMaxWidth())}
                    Regex("""_(\d{8})(\d{6})_""").find(site.image.orEmpty())?.let{match->
                        val d=match.groupValues[1]
                        val t=match.groupValues[2]
                        Text("Image "+d.take(4)+"-"+d.substring(4,6)+"-"+d.takeLast(2)+" "+t.chunked(2).joinToString(":")+" SGT",color=Color.LightGray)
                    }
                    TextButton(onClick={refresh++},enabled=!feed.busy && !feed.valid(live.now)){Text("Refresh image",color=PremiumGold)}
                }
            }
        }
    },confirmButton={TextButton(onClick=close){Text("Close",color=PremiumGold)}})
}
