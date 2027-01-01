package com.izzyan.sgdeliveryplanner
import org.junit.Test
import org.junit.Assert.*
import java.time.LocalDateTime
class RunnerUnpairTest {
 @Test fun disconnectClearsCredentialsAndOutboxButRetainsLegacyOwnership(){
  val old=sellerGson.fromJson("""{"seller":"sellerA","uid":"runnerA","refresh":"old","routes":{"seller-B-QA":"digest"},"sent":{"seller-B-QA/summary":"done"}}""",RunnerLiveState::class.java)
  assertTrue(old.owners.isEmpty());assertFalse(old.unpairPending)
  val clean=detachedLiveState(old)
  assertEquals("sellerA",clean.owners["seller-B-QA"]);assertTrue(clean.seller.isEmpty())
  assertTrue(clean.uid.isEmpty());assertTrue(clean.refresh.isEmpty());assertNull(clean.config)
  assertTrue(clean.routes.isEmpty());assertTrue(clean.sent.isEmpty());assertTrue(clean.cursor.isEmpty())
  assertEquals("runnerA",old.uid);assertEquals("digest",old.routes["seller-B-QA"])
 }
 @Test fun sameBatchAcrossSellersIsIsolatedAndStable(){
  val a=liveScopedRouteId("sellerA","B-QA");val b=liveScopedRouteId("sellerB","B-QA")
  assertNotEquals(a,b);assertEquals(a,liveScopedRouteId("sellerA","B-QA"));assertTrue(liveId.matches(a))
 }
 @Test fun pendingRouteBlocksDisconnectAndCompletedProofIsPreserved(){
  val x=readSellerRoute(requireNotNull(javaClass.getResourceAsStream("/b916-demo-seller-route.json")).use{it.readBytes()})
  val p=createSellerPlan(x,LocalDateTime.parse("2027-01-01T09:00:00"),8,"Normal","3.60").copy(sellerWorkspace="sellerA")
  assertTrue(runCatching{verifyCompletedForUnpair(listOf(p))}.isFailure)
  val done=p.copy(reviewedFinishedAt="2027-01-01T11:00:00",summarySavedAt="2027-01-01T11:00:00",cashOnHand="70.00")
  verifyCompletedForUnpair(listOf(done))
  val restored=PlanJson.decode(PlanJson.encode(done))
  assertEquals("sellerA",restored.sellerWorkspace);assertEquals("70.00",restored.cashOnHand);assertEquals(done.stops,restored.stops)
 }
}
