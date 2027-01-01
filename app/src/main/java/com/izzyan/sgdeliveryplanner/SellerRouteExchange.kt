package com.izzyan.sgdeliveryplanner

import com.google.gson.Gson
import android.content.Context
import kotlinx.coroutines.CancellationException
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val SELLER_ROUTE_FORMAT = "SG-DELIVERY-ROUTE-1"
internal const val MAX_SELLER_ROUTE = 8 * 1024 * 1024
internal const val MAX_SELLER_RESULTS = 128L * 1024 * 1024
internal data class SellerEnvelope(val format: String, val sha256: String, val payload: String)
internal data class SellerParcel(val seq:Int,val id:String,val awb:String,val customer:String,val phone:String,
 val address:String,val postal:String,val payment:String,val amountCents:Long,val coord:List<Double>,val legKm:Double,val orderText:String)
internal data class SellerRoute(val batchId:String,val runner:String,val date:String,val start:String,val end:String,
 val km:Double,val geometry:String,val mapVersion:String,val parcels:List<SellerParcel>)
internal data class SellerImport(val route:SellerRoute,val digest:String)
internal val sellerGson=Gson()
internal fun sellerSHA(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b).joinToString(""){"%02x".format(Locale.ROOT,it.toInt() and 255)}
private val sellerID=Regex("[A-Za-z0-9_-]{1,128}")
private val sellerAWB=Regex("[A-Z0-9. -]{1,32}")
private val sellerDigest=Regex("[0-9a-f]{64}")
private fun validSellerCoord(lat:Double,lon:Double)=lat.isFinite()&&lon.isFinite()&&lat in 1.0..1.7&&lon in 103.4..104.3

/** Seller's polyline6 is latitude then longitude. Runner Plan uses GeoJSON lon, lat. */
internal fun decodeSellerGeometry(s:String):List<List<Double>>{
 require(s.isNotBlank()&&s.length<=2_400_000){"Invalid seller route geometry"}
 var i=0;var lat=0L;var lon=0L
 fun value():Long{
  var n=0L;var shift=0
  while(true){
   require(i<s.length&&shift<=35){"Truncated seller route geometry"}
   val c=s[i++].code-63;require(c in 0..63){"Invalid route geometry"}
   n=n or ((c and 31).toLong() shl shift)
   if(c<32)break
   shift+=5
  }
  return if(n and 1L != 0L) -(n shr 1)-1 else n shr 1
 }
 val result=mutableListOf<List<Double>>()
 while(i<s.length){
  lat+=value();lon+=value()
  val a=lat/1e6;val b=lon/1e6
  require(validSellerCoord(a,b)&&result.size<200_000){"Invalid Singapore map coordinates"}
  result.add(listOf(b,a))
 }
 require(result.size>=2){"Missing actual road geometry"}
 return result
}
internal fun readSellerRoute(bytes:ByteArray):SellerImport{
 require(bytes.isNotEmpty()&&bytes.size<=MAX_SELLER_ROUTE){"Route file too large or empty"}
 val env=runCatching{sellerGson.fromJson(bytes.toString(Charsets.UTF_8),SellerEnvelope::class.java)}.getOrNull()?:error("Invalid seller route file")
 require(env.format==SELLER_ROUTE_FORMAT&&sellerDigest.matches(env.sha256)&&sellerSHA(env.payload.toByteArray(Charsets.UTF_8))==env.sha256){"Seller route checksum mismatch"}
 val r=sellerGson.fromJson(env.payload,SellerRoute::class.java)?:error("Missing seller route")
 require(sellerID.matches(r.batchId)&&r.runner.isNotBlank()&&r.runner.length<=300&&r.mapVersion.isNotBlank()){"Invalid seller batch"}
 LocalDate.parse(r.date)
 require(r.start in setOf("Woodlands","Tuas")&&r.end in setOf("Woodlands","Tuas","Last delivery")){"Invalid seller checkpoints"}
 require(r.parcels.size in 1..100&&r.parcels.map{it.id}.distinct().size==r.parcels.size&&r.parcels.map{it.awb}.distinct().size==r.parcels.size){"Duplicate or invalid parcel count"}
 r.parcels.forEachIndexed{i,p->
  require(p.seq==i+1&&sellerID.matches(p.id)&&sellerAWB.matches(p.awb)&&p.postal.matches(Regex("[0-9]{6}"))&&p.customer.isNotBlank()&&p.customer.length<=1024&&p.address.isNotBlank()&&p.address.length<=8192&&p.orderText.isNotBlank()&&p.orderText.length<=65536&&p.phone.matches(Regex("\\+65[0-9]{8}"))){"Invalid parcel at stop ${i+1}"}
  require(p.payment in setOf("COD","PAYNOW","PAYLATER")&&p.amountCents in 0..9_999_999_999L&&p.coord.size==2&&validSellerCoord(p.coord[0],p.coord[1])&&p.legKm.isFinite()&&p.legKm>=0){"Invalid payment or coordinates at stop ${i+1}"}
 }
 require(r.km.isFinite()&&r.km>=0&&r.km+0.001>=r.parcels.sumOf{it.legKm}){"Invalid seller route distance"}
 decodeSellerGeometry(r.geometry)
 return SellerImport(r,env.sha256)
}
/** Seller provenance is not an area. Use the same offline road name as normal route optimization. */
internal const val SELLER_AREA_UNAVAILABLE = "Area unavailable"
internal fun missingSellerArea(area: String) = area.isBlank() || area.equals("Seller route", true) ||
    area.equals(SELLER_AREA_UNAVAILABLE, true)
internal suspend fun sellerAreaIndex(context: Context, codes: Collection<String>): Map<String,String> {
    if (codes.isEmpty()) return emptyMap()
    return try {
        OfflinePostalIndex(context).findMany(codes).mapValues { it.value.area.trim() }
            .filterValues { !missingSellerArea(it) }
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { emptyMap() } // Metadata failure must not prevent delivery.
}
internal fun enrichSellerAreas(plan: Plan, areas: Map<String,String>): Plan {
    if (plan.sellerBatchId == null) return plan
    return plan.copy(stops = plan.stops.map { stop ->
        if (!missingSellerArea(stop.place.area)) stop
        else stop.copy(place = stop.place.copy(area =
            areas[stop.place.postal]?.takeUnless(::missingSellerArea) ?: SELLER_AREA_UNAVAILABLE))
    })
}

/** Never call Optimizer, OneMap or an online table: order, exact positions and road geometry are supplied by seller. ETA is only an estimate. */
internal fun createSellerPlan(imported:SellerImport,selectedStart:LocalDateTime,service:Int,mode:String,rate:String,areas:Map<String,String> = emptyMap()):Plan{
 val r=imported.route
 val start=LocalDate.parse(r.date).atTime(selectedStart.toLocalTime())
 val location=if(r.start=="Tuas")tuasStartLocation else woodlandsStartLocation
 val end=when(r.end){"Tuas"->tuasEndLocation;"Woodlands"->woodlandsEndLocation;else->null}
 val places=r.parcels.map{p->Place(p.postal,p.coord[0],p.coord[1],p.address.substringBefore(" ").take(80),areas[p.postal]?.takeUnless(::missingSellerArea) ?: SELLER_AREA_UNAVAILABLE,p.address)}
 fun leg(km:Double):Leg {val sec=km/35*3600;return Leg(km,sec,trafficBuffer(km,sec,mode))}
 val legs=r.parcels.map{leg(it.legKm)}+leg(if(end==null)0.0 else (r.km-r.parcels.sumOf{it.legKm}).coerceAtLeast(0.0))
 val planned=schedule(places,legs,start,service,mode,decodeSellerGeometry(r.geometry),location,end,end==null)
 val stops=planned.stops.mapIndexed{i,s->val p=r.parcels[i];s.copy(orderId=p.id,order=CustomerOrder(orderId=p.id,postalCode=p.postal,customerName=p.customer,phoneNumber=p.phone,fullAddress=p.address,parcelPrice=BigDecimal.valueOf(p.amountCents,2),paymentStatus=p.payment,originalMessage=p.orderText,sellerAwb=p.awb,sellerSequence=p.seq))}
 return planned.copy(id="seller-"+r.batchId,stops=stops,routingSource="Seller",sellerBatchId=r.batchId,sellerRouteSha=imported.digest,sellerRunner=r.runner,exchangeRate=rate)
}
internal data class SellerProofResult(val hash:String,val kind:String,val at:String)
internal data class SellerResultRow(val seq:Int,val id:String,val awb:String,val status:String,val at:String,val reason:String,val proofs:List<SellerProofResult>)
internal data class SellerResultManifest(val format:String,val batchId:String,val routeSha256:String,val rows:List<SellerResultRow>)
internal fun sellerResultTime(raw:String?):String=raw?.let{runCatching{LocalDateTime.parse(it).atZone(ZoneId.of("Asia/Singapore")).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)}.getOrNull()}.orEmpty()
