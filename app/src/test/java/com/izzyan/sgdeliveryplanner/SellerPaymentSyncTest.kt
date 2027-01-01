package com.izzyan.sgdeliveryplanner

import org.junit.Test
import org.junit.Assert.*
import java.time.LocalDateTime

class SellerPaymentSyncTest {
 private fun plan():Plan {
  val x=readSellerRoute(requireNotNull(javaClass.getResourceAsStream("/b916-demo-seller-route.json")).use{it.readBytes()})
  return createSellerPlan(x,LocalDateTime.parse("2027-01-01T09:00:00"),8,"Normal","3.60").copy(sellerWorkspace="sellerA")
 }
 private fun packet(p:Plan,index:Int=0,received:Long?=null,confirmed:Boolean=true,at:String="2027-01-01T02:00:00.123456789Z",method:String="PAYNOW"):SellerPaymentPacket {
  val s=p.stops[index];val o=s.order!!;val expected=originalCents(o)
  return SellerPaymentPacket("SG-DELIVERY-PAYMENT-1",p.sellerBatchId!!,p.sellerRouteSha!!,listOf(SellerPaymentRow(index+1,s.orderId,o.sellerAwb!!,method,expected,received?:expected,confirmed,at)))
 }
 @Test fun exactIdentityAndPersistence(){
  val p=plan();val x=packet(p);val next=applySellerPayment(p,"sellerA",readSellerPayment(sellerGson.toJson(x).toByteArray()))
  assertTrue(sellerConfirmedPaid(next.stops[0].order));assertEquals("PAYNOW",effectivePayment(next.stops[0].order));assertEquals("PAID · NO COLLECTION",sellerPaymentLabel(next.stops[0].order))
  assertEquals(p.stops.drop(1),next.stops.drop(1));assertEquals(p.geometry,next.geometry);assertEquals(p.stops[0].order!!.originalMessage,next.stops[0].order!!.originalMessage)
  assertEquals(next,PlanJson.decode(PlanJson.encode(next)))
 }
 @Test fun rejectMismatchedIdentityAndWorkspace(){
  val p=plan();val x=packet(p)
  assertTrue(runCatching{applySellerPayment(p,"sellerB",x)}.isFailure)
  assertTrue(runCatching{applySellerPayment(p,"sellerA",x.copy(routeSha256="0".repeat(64)))}.isFailure)
  assertTrue(runCatching{applySellerPayment(p,"sellerA",x.copy(rows=listOf(x.rows[0].copy(awb="OTHER"))))}.isFailure)
  assertTrue(runCatching{applySellerPayment(p,"sellerA",x.copy(rows=listOf(x.rows[0].copy(id="OTHER"))))}.isFailure)
 }
 @Test fun duplicateAndOutOfOrderOrEqualConflict(){
  val p=plan();val x=packet(p);val next=applySellerPayment(p,"sellerA",x)
  assertEquals(next,applySellerPayment(next,"sellerA",x))
  assertEquals(next,applySellerPayment(next,"sellerA",packet(p,received=0,confirmed=false,at="2027-01-01T01:59:59Z")))
  assertTrue(runCatching{applySellerPayment(next,"sellerA",packet(p,received=0,confirmed=false))}.isFailure)
  val correction=applySellerPayment(next,"sellerA",packet(p,received=0,confirmed=false,at="2027-01-01T02:00:01Z"))
  assertEquals("PAYMENT PENDING",sellerPaymentLabel(correction.stops[0].order));assertFalse(sellerConfirmedPaid(correction.stops[0].order))
 }
 @Test fun partialCodAndUnconfirmedNeverBecomePaid(){
  val p=plan();val expected=originalCents(p.stops[0].order!!)
  val partial=applySellerPayment(p,"sellerA",packet(p,received=expected/2,method="COD"))
  assertEquals(expected-expected/2,sellerOutstanding(partial.stops[0].order!!))
  val unconfirmed=applySellerPayment(p,"sellerA",packet(p,confirmed=false))
  assertFalse(sellerConfirmedPaid(unconfirmed.stops[0].order));assertEquals("PAYMENT PENDING",sellerPaymentLabel(unconfirmed.stops[0].order))
 }
 @Test fun preserveDeliveryAndProofAndFreezeCollections(){
  val p=plan();val x=packet(p);val paid=applySellerPayment(p,"sellerA",x)
  val stale=p.copy(stops=p.stops.mapIndexed{i,s->if(i==0)s.copy(status="DELIVERED",completedAt="2027-01-01T10:00:00",order=s.order!!.copy(proofFileId="proof"))else s})
  val merged=mergeSellerPayments(stale,paid);val first=merged.stops[0];assertEquals("DELIVERED",first.status);assertEquals("proof",first.order!!.proofFileId)
  assertEquals(0L,first.order!!.sellerCollection!!.cents);assertEquals(originalCents(first.order!!),sellerCollections(merged).single().sellerReceivedCents)
  val correction=applySellerPayment(merged,"sellerA",packet(p,received=0,at="2027-01-01T02:00:01Z"))
  assertEquals(sellerCollections(merged),sellerCollections(correction));assertEquals("proof",correction.stops[0].order!!.proofFileId)
  val before=applySellerPayment(stale,"sellerA",x)
  assertEquals(originalCents(first.order!!),sellerCollections(before).single().cents)
  assertEquals(0L,sellerCollections(before).single().sellerReceivedCents)
 }
 @Test fun rejectMalformedMissingAndDuplicateRows(){
  val p=plan();val x=packet(p);val raw=sellerGson.toJson(x)
  assertTrue(runCatching{readSellerPayment(raw.replace("\"confirmed\":true,","").toByteArray())}.isFailure)
  assertTrue(runCatching{readSellerPayment(sellerGson.toJson(x.copy(rows=x.rows+x.rows)).toByteArray())}.isFailure)
  assertTrue(runCatching{readSellerPayment(sellerGson.toJson(x.copy(rows=listOf(x.rows[0].copy(receivedCents=Long.MAX_VALUE)))).toByteArray())}.isFailure)
 }
 @Test fun backwardCompatibleEncryptedStateAndUnpair(){
  val old=sellerGson.fromJson("""{"seller":"sellerA","uid":"runnerA","refresh":"old"}""",RunnerLiveState::class.java)
  assertEquals("",old.paymentCursor);assertTrue(old.paymentSeen.isEmpty())
  old.paymentCursor="2027-01-01T02:00:00Z";old.paymentSeen.add("packet")
  val clean=detachedLiveState(old)
  assertTrue(clean.paymentCursor.isEmpty());assertTrue(clean.paymentSeen.isEmpty())
 }
}
