package com.izzyan.sgdeliveryplanner

import android.graphics.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.*
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.*

internal fun resource910(kind:Kind909)=when(kind){
    Kind909.ACCIDENT->R.drawable.traffic_accident
    Kind909.BREAKDOWN->R.drawable.traffic_breakdown
    Kind909.CLOSURE->R.drawable.traffic_road_closure
    Kind909.DIVERSION->R.drawable.traffic_diversion
    Kind909.WORKS->R.drawable.traffic_roadworks
    Kind909.OTHER->R.drawable.traffic_other
    Kind909.CAMERA->0
}
internal fun icon909(kind:Kind909,scale:Float,res:android.content.res.Resources):Bitmap {
    if(kind!=Kind909.CAMERA)return BitmapFactory.decodeResource(res,resource910(kind))
    val w=(30*scale).toInt().coerceAtLeast(1)
    val bitmap=Bitmap.createBitmap(w,w,Bitmap.Config.ARGB_8888)
    val c=Canvas(bitmap)
    c.scale(scale,scale)
    val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color=Color.WHITE
    c.drawCircle(15f,15f,14f,paint)
    paint.color=Color.parseColor(when(kind){
        Kind909.CLOSURE,Kind909.ACCIDENT -> "#B71928"
        Kind909.CAMERA -> "#114F7A"
        Kind909.WORKS,Kind909.DIVERSION -> "#AC5400"
        else -> "#493678"
    })
    c.drawCircle(15f,15f,12f,paint)
    paint.color=Color.WHITE
    if(kind==Kind909.CAMERA){
        c.drawRoundRect(7f,10f,19f,20f,2f,2f,paint)
        c.drawPath(Path().apply{moveTo(20f,13f);lineTo(24f,10f);lineTo(24f,20f);lineTo(20f,17f);close()},paint)
    }
    return bitmap
}
private const val SPEED909="sg-lta-speed909"
private const val SITES909="sg-lta-sites909"
private fun point909(p:GpsPoint)=org.maplibre.geojson.Point.fromLngLat(p.lon,p.lat)
internal fun lines909(net:Network909?,stale:Boolean)=FeatureCollection.fromFeatures(
    net?.links.orEmpty().mapNotNull{link->
        // A two-point speed record cannot describe a long curved road.
        if(navigationDistance(link.start,link.end) !in 2.0..500.0)null else
        Feature.fromGeometry(LineString.fromLngLats(listOf(point909(link.start),point909(link.end)))).apply{
            addStringProperty("colour",if(stale)Flow909.UNKNOWN.rgb else link.level.rgb)
        }
    })
internal fun markers909(sites:List<Site909>)=FeatureCollection.fromFeatures(sites.map{site->
    Feature.fromGeometry(point909(site.point)).apply {
        addStringProperty("key",site.key)
        addStringProperty("icon","lta-icon-"+site.kind.name)
    }
})
@Composable
internal fun TrafficLayer909(map:MapLibreMap?,ready:Boolean,live:LiveTraffic909) {
    val style=if(ready)map?.style else null
    val resources910=LocalContext.current.resources
    val scale909=resources910.displayMetrics.density
    val network=live.displayNetwork
    val stale=!live.connected || !live.speeds.valid(live.now)
    val sites=live.sites
    LaunchedEffect(style,network,stale) {
        if(style==null)return@LaunchedEffect
        try{
            val source=style.getSourceAs<GeoJsonSource>(SPEED909)
            if(source==null && network==null)return@LaunchedEffect
            val data=withContext(Dispatchers.Default){lines909(network,stale)}
            if(source==null)style.addSource(GeoJsonSource(SPEED909,data)) else source.setGeoJson(data)
            if(style.getLayer(SPEED909)==null){
                val layer=LineLayer(SPEED909,SPEED909).withProperties(
                    lineColor(Expression.toColor(Expression.get("colour"))),lineOpacity(.92f),
                    lineWidth(Expression.interpolate(Expression.linear(),Expression.zoom(),
                        Expression.stop(11,1.5f),Expression.stop(17,4.5f))),
                    lineOffset(Expression.interpolate(Expression.linear(),Expression.zoom(),
                        Expression.stop(11,-1f),Expression.stop(17,-10f))),
                    lineCap(Property.LINE_CAP_ROUND))
                layer.minZoom=11f
                val below=style.layers.firstOrNull{ErpLayerOrder878.nativeAnnotationLine(it.id,it is LineLayer) ||
                    it.id.contains("location-foreground") || (it is SymbolLayer && it.id.contains("road"))}
                if(below==null)style.addLayer(layer) else style.addLayerBelow(layer,below.id)
            }
        } catch(e:CancellationException){throw e}
        catch(_:Exception){live.layerError=true}
    }
    LaunchedEffect(style,sites) {
        if(style==null)return@LaunchedEffect
        try {
            val source=style.getSourceAs<GeoJsonSource>(SITES909)
            if(source==null && sites.isEmpty())return@LaunchedEffect
            val data=withContext(Dispatchers.Default){markers909(sites)}
            if(source==null)style.addSource(GeoJsonSource(SITES909,data)) else source.setGeoJson(data)
            if(style.getLayer(SITES909)==null) {
                Kind909.entries.forEach {kind->
                    val icon=icon909(kind,scale909,resources910).apply{this.density=(160f*maxOf(width,height)/30f).toInt()}
                    style.addImage("lta-icon-"+kind.name,icon,false)
                }
                val layer=SymbolLayer(SITES909,SITES909).withProperties(iconImage(Expression.get("icon")),
                    iconSize(Expression.interpolate(Expression.linear(),Expression.zoom(),Expression.stop(10,.75f),Expression.stop(17,1.15f))), iconPadding(2f),iconAllowOverlap(false),iconIgnorePlacement(false),
                    iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
                    iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT))
                layer.minZoom=10f
                val arrow=style.layers.firstOrNull{it.id.contains("location-foreground")}
                if(arrow==null)style.addLayer(layer) else style.addLayerBelow(layer,arrow.id)
            }
        }catch(e:CancellationException){throw e}
        catch(_:Exception){live.layerError=true}
    }
    DisposableEffect(map,style,live) {
        val listener=MapLibreMap.OnMapClickListener{point->
            if(map==null || !live.visible || style?.getLayer(SITES909)==null)false else runCatching {
                val screen=map.projection.toScreenLocation(point)
                val key=map.queryRenderedFeatures(screen,SITES909).firstOrNull()?.getStringProperty("key")
                if(key==null)false else {live.selected=key;true}
            }.getOrDefault(false)
        }
        map?.addOnMapClickListener(listener)
        onDispose{map?.removeOnMapClickListener(listener)}
    }
}
