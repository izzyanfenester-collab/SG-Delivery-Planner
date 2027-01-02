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
  assertTrue(sellerConfirmedPaid(next.stops[0].order));assertEquals("PAYNOW",effectivePayment(next.stops[0].order));assertNull(sellerPaymentLabel(next.stops[0].order))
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
 @Test fun newUnconfirmedPayNowIsNotRunnerCollection(){
   val p=plan();val o=p.stops[0].order!!.copy(paymentStatus="PAYNOW")
   assertEquals(0L,collectionSnapshot(o).cents)
   assertEquals(originalCents(o),collectionSnapshot(o,legacy=true).cents)
 }
 @Test fun actualGoSellerBytesImportConfirmCorrectAndPreserveDelivery(){
  fun fixture(name:String)=requireNotNull(javaClass.getResourceAsStream("/b922-go-fixtures/$name.json")).use{it.readBytes()}
  val x=readSellerRoute(fixture("route"))
  val p=createSellerPlan(x,LocalDateTime.parse("2027-01-01T10:00:00"),8,"Normal","3.60").copy(sellerWorkspace="sellerA")
  val initial=readSellerPayment(fixture("payment-initial"))
  val loaded=applySellerPayment(p,"sellerA",initial)
  assertEquals("PAYMENT PENDING",sellerPaymentLabel(loaded.stops[2].order))
  val confirm=readSellerPayment(fixture("payment-confirmed"))
  val paid=applySellerPayment(loaded,"sellerA",confirm)
  assertEquals("PAYNOW",effectivePayment(paid.stops[0].order));assertTrue(sellerConfirmedPaid(paid.stops[0].order))
  val delivered=paid.copy(stops=paid.stops.mapIndexed{i,s->if(i==0)s.copy(status="DELIVERED",completedAt="2027-01-01T11:00:00",reviewedAt="2027-01-01T11:00:00",order=s.order!!.copy(proofFileId="test-proof"))else s})
  val saved=mergeSellerPayments(delivered,paid)
  val correction=readSellerPayment(fixture("payment-correction"))
  val corrected=applySellerPayment(saved,"sellerA",correction)
  assertEquals("PAYMENT PENDING",sellerPaymentLabel(corrected.stops[0].order))
  assertEquals(701L,sellerOutstanding(corrected.stops[0].order!!))
  assertTrue(sellerPaymentChangedAfterDelivery(corrected.stops[0].order))
  assertEquals("test-proof",corrected.stops[0].order!!.proofFileId)
  assertEquals("DELIVERED",corrected.stops[0].status)
  assertEquals(saved.stops.map{it.orderId},corrected.stops.map{it.orderId})
  assertEquals(saved.geometry,corrected.geometry)
  assertEquals(saved.stops.drop(1),corrected.stops.drop(1))
  assertEquals(saved.stops[0].order!!.originalMessage,corrected.stops[0].order!!.originalMessage)
  assertEquals(sellerCollections(saved),sellerCollections(corrected))
  assertEquals(1001L,sellerCollections(corrected).single().sellerReceivedCents)
  assertEquals(0L,sellerCollections(corrected).single().cents)
  assertEquals(corrected,applySellerPayment(corrected,"sellerA",confirm))
 }
 @Test fun testPackageCannotPairWithProductionProject(){
  for(pkg in listOf("com.izzyan.sgdeliveryplanner.testing.b922","com.izzyan.sgdeliveryplanner.testing.b923","com.izzyan.sgdeliveryplanner.testing.b924","com.izzyan.sgdeliveryplanner.testing.b925","com.izzyan.sgdeliveryplanner.testing.b926","com.izzyan.sgdeliveryplanner.testing.b927")){
   requireRunnerPaymentProject(pkg,RUNNER_PAYMENT_STAGING_PROJECT)
   assertTrue(runCatching{requireRunnerPaymentProject(pkg,"production-project")}.isFailure)
  }
  requireRunnerPaymentProject("com.izzyan.sgdeliveryplanner","production-project")
 }
 private fun goFixturePlan():Plan{
   val x=readSellerRoute(requireNotNull(javaClass.getResourceAsStream("/b922-go-fixtures/route.json")).use{it.readBytes()})
   return createSellerPlan(x,LocalDateTime.parse("2027-01-01T09:00:00"),8,"Normal","3.60").copy(sellerWorkspace="sellerA")
 }
 private fun finished(p:Plan):Plan{
   val t="2027-01-01T11:00:00"
   return p.copy(current=p.stops.size,reviewedFinishedAt=t,summarySavedAt=t,stops=p.stops.map{it.copy(status="DELIVERED",completedAt=t,reviewedAt=t)})
 }
 @Test fun seller21ReceivesExactLegacyTotalsAndNoV1FieldsForOldRoutes(){
   val p=goFixturePlan()
   val done=mergeSellerPayments(finished(p),p)
   val x=requireNotNull(liveSummary(done))
   assertNull(x.paymentSyncVersion);assertNull(x.sellerDirectCents);assertNull(x.collections)
   assertEquals(1001L,x.codCents);assertEquals(1001L,x.payNowCents);assertEquals(1001L,x.payLaterCents)
   val raw=requireNotNull(liveSummaryPayload(done,null))
   val json=com.google.gson.JsonParser.parseString(raw.toString(Charsets.UTF_8)).asJsonObject
   assertEquals(setOf("batchId","routeSha256","at","delivered","onHold","pending","total","codCents","payNowCents","payLaterCents","cashOnHand","remark","report"),json.keySet())
   assertFalse(x.report.contains("Seller receipts at delivery"))
   assertEquals(x.report,buildSummaryReport(done))
   assertFalse(buildSummaryReport(done).contains("Seller receipts at delivery"))
   assertNull(liveSummaryPayload(done,sellerSHA(raw)))
 }
 @Test fun compactSummaryPreservesStructuredSettlementAndPriorModernDigest(){
   val plan=goFixturePlan()
   val paid=applySellerPayment(plan,"sellerA",packet(plan))
   val done=mergeSellerPayments(finished(paid),paid).copy(cashOnHand="210",remark="Sample seller PayNow: SGD 325")
   val summary=requireNotNull(liveSummary(done))
   assertEquals(buildSummaryReport(done),summary.report)
   assertTrue(summary.report.endsWith("Remark: Sample seller PayNow: SGD 325"))
   assertFalse(summary.report.contains("Runner COD (expected)"))
   assertFalse(summary.report.contains("Runner PayNow (legacy estimate)"))
   assertFalse(summary.report.contains("Seller receipts at delivery"))
   assertFalse(summary.report.contains("Payment note:"))
   assertEquals(1,summary.paymentSyncVersion)
   assertEquals(1001L,summary.sellerDirectCents)
   assertEquals(sellerCollections(done),summary.collections)
   val prior=summary.copy(report=buildSummaryReport(done,true).take(4096))
   assertTrue(prior.report.contains("Seller receipts at delivery"))
   assertEquals(summary,prior.copy(report=summary.report))
   val beforeHash=sellerSHA(sellerGson.toJson(prior).toByteArray(Charsets.UTF_8))
   assertNull(liveSummaryPayload(done,beforeHash))
   val updated=done.copy(summarySavedAt="2027-01-01T11:01:00",remark="New summary")
   assertNotNull(liveSummaryPayload(updated,beforeHash))
   val current=liveSummaryPayload(done,null)!!
   assertNull(liveSummaryPayload(done,sellerSHA(current)))
 }
 @Test fun latePaymentDoesNotRewriteAlreadySentLegacySummaryAndNewBatchesUseV1(){
   val p=goFixturePlan();val legacy=finished(p)
   val raw=requireNotNull(liveSummaryPayload(legacy,null))
   val packet=packet(p)
   val late=applySellerPayment(legacy,"sellerA",packet)
   assertNull(liveSummaryPayload(late,sellerSHA(raw)))
   val changed=late.copy(summarySavedAt="2027-01-01T11:01:00",remark="Reviewed")
   val revised=requireNotNull(liveSummary(changed))
   assertEquals(1,revised.paymentSyncVersion);assertEquals(1001L,revised.codCents)
   assertNotNull(liveSummaryPayload(changed,sellerSHA(raw)))
   val before=applySellerPayment(p,"sellerA",packet)
   val delivered=mergeSellerPayments(finished(before),before)
   val newSummary=requireNotNull(liveSummary(delivered))
   assertEquals(1,newSummary.paymentSyncVersion);assertEquals(1001L,newSummary.sellerDirectCents)
   assertEquals(0L,newSummary.codCents);assertEquals(0L,newSummary.payNowCents)
   assertEquals(0L,newSummary.collections!!.first().cents)
 }
}
