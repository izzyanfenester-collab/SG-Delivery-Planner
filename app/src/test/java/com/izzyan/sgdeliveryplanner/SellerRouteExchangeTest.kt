package com.izzyan.sgdeliveryplanner
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class SellerRouteExchangeTest {
 private fun encode(points:List<Pair<Double,Double>>):String=buildString {
  var a=0L;var b=0L
  fun emit(delta:Long){var n=if(delta<0)(-delta*2-1) else delta*2;while(n>=32){append(((n and 31L) or 32L).toInt().plus(63).toChar());n=n shr 5};append((n.toInt()+63).toChar())}
  points.forEach{(lat,lon)->val x=(lat*1e6).toLong();val y=(lon*1e6).toLong();emit(x-a);emit(y-b);a=x;b=y}
 }
 private fun sample(n:Int=100):SellerRoute {
  val g=encode(listOf(1.443183 to 103.768385,1.44 to 103.76,1.440596 to 103.768208))
  return SellerRoute("B-270101-DEMO","Demo Runner","2027-01-01","Woodlands","Woodlands",n+2.0,g,"20261228",List(n){i->SellerParcel(i+1,"DEMO-$i","S270101"+(i+1).toString().padStart(3,'0'),"Demo $i","+6580000000","Synthetic Address 730120","730120",if(i==1)"PAYLATER" else if(i%2==0)"COD" else "PAYNOW",5500,listOf(1.44,103.76),1.0,"Demo invoice")})
 }
 private fun file(r:SellerRoute):ByteArray {
  val payload=sellerGson.toJson(r)
  return sellerGson.toJson(SellerEnvelope(SELLER_ROUTE_FORMAT,sellerSHA(payload.toByteArray()),payload)).toByteArray()
 }
 @Test fun preserves100DuplicatePostalsAndSequence(){
  val route=sample()
  val x=readSellerRoute(file(route))
  val p=createSellerPlan(x,LocalDateTime.parse("2027-02-01T09:00:00"),8,"Normal","3.60")
  assertEquals("2027-01-01",p.deliveryDate.toString())
  assertEquals(100,p.stops.size)
  assertEquals(route.parcels.map{it.awb},p.stops.map{it.order!!.sellerAwb})
  assertEquals(route.parcels.map{it.id},p.stops.map{it.orderId})
  assertEquals("PAYLATER",p.stops[1].order!!.paymentStatus)
  assertEquals(102.0,p.totalKm,0.0001)
  assertEquals(103.768385,p.geometry[0][0],0.000001)
  val reopened=PlanJson.decode(PlanJson.encode(p))
  assertEquals(x.digest,reopened.sellerRouteSha)
  assertEquals(p.stops.map{it.orderId},reviewStop(reopened,"DELIVERED","2027-01-01T09:10:00").stops.map{it.orderId})
 }
 @Test fun wrongSequenceAndDuplicateAwbRejected(){
  val r=sample(2)
  assertTrue(runCatching{readSellerRoute(file(r.copy(parcels=r.parcels.reversed())))}.isFailure)
  assertTrue(runCatching{readSellerRoute(file(r.copy(parcels=listOf(r.parcels[0],r.parcels[1].copy(awb=r.parcels[0].awb)))))}.isFailure)
 }
 @Test fun checksumAndGeometryRejected(){
  val r=sample(1);val data=file(r)
  val text=data.toString(Charsets.UTF_8).replace("Demo Runner","Other Runner")
  assertTrue(runCatching{readSellerRoute(text.toByteArray())}.isFailure)
  assertTrue(runCatching{readSellerRoute(file(r.copy(geometry="?")))}.isFailure)
 }
}
