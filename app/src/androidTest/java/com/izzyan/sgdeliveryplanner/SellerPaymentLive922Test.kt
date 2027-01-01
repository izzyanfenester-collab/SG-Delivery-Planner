package com.izzyan.sgdeliveryplanner

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDateTime

/** Exercises actual screen + durable Room update through the same endpoint as mailbox receipt.
 * No production account or data, no simulated delivery to real customers. */
class SellerPaymentLive922Test {
 @get:Rule val ui=createAndroidComposeRule<MainActivity>()
 @Test fun activeDeliveryCardChangesAfterSellerPaymentWithoutReplacingRoute(){
  lateinit var vm:PlannerViewModel
  ui.runOnIdle{vm=ViewModelProvider(ui.activity)[PlannerViewModel::class.java]}
  ui.waitUntil(15000){!vm.busy}
  val place=Place("460011",1.323,103.935,"11","TEST ONLY","Block 11, Singapore 460011")
  val baseline=schedule(listOf(place,place),List(3){Leg(1.0,120.0,0.0)},LocalDateTime.parse("2027-01-01T10:00:00"),8,"Normal",emptyList())
  val route=baseline.copy(sellerBatchId="B-QA922",sellerRouteSha="a".repeat(64),sellerWorkspace="sellerQA",stops=baseline.stops.mapIndexed{i,s->
   s.copy(orderId="QA-${i+1}",order=CustomerOrder(orderId="QA-${i+1}",postalCode=place.postal,customerName="TEST ONLY ${i+1}",parcelPrice=BigDecimal("55.00"),paymentStatus="COD",sellerAwb="S27010100${i+1}",sellerSequence=i+1))
  })
  runBlocking{vm.repo.save(route)}
  ui.runOnIdle{vm.route=route;vm.screen="Delivery"}
  ui.onNodeWithText("COD TO COLLECT: S$55.00").assertExists()
  val packet=SellerPaymentPacket("SG-DELIVERY-PAYMENT-1","B-QA922","a".repeat(64),listOf(SellerPaymentRow(1,"QA-1","S270101001","PAYNOW",5500,5500,true,"2027-01-01T02:01:00Z")))
  val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
  // Different Repository, same Room DB as actual RunnerLiveWorker.
  runBlocking{
   val worker=Repository(app)
   assertTrue(worker.dao.applyPaymentPacket(route.id,"sellerQA",sellerGson.toJson(packet).toByteArray()))
   assertTrue(sellerConfirmedPaid(vm.repo.decode(vm.repo.dao.route(route.id)!!).stops[0].order))
  }
  ui.waitUntil(20000){ui.onAllNodesWithContentDescription("PayNow",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
  ui.onNodeWithContentDescription("PayNow",useUnmergedTree=true).assertExists()
  ui.onNodeWithText("PAID · NO COLLECTION").assertDoesNotExist()
  ui.onNodeWithText("PAID",useUnmergedTree=true).assertDoesNotExist()
  ui.onNodeWithText("COD TO COLLECT: S$55.00").assertDoesNotExist()
  ui.onNodeWithText("PAYMENT PENDING").assertDoesNotExist()
  ui.runOnIdle{
   assertEquals(route.id,vm.route!!.id);assertEquals(route.stops[1],vm.route!!.stops[1])
   assertEquals(route.geometry,vm.route!!.geometry)
  }
  val saved=runBlocking{vm.repo.decode(vm.repo.dao.route(route.id)!!)}
  assertTrue(sellerConfirmedPaid(saved.stops[0].order))
  assertEquals(0L,sellerOutstanding(saved.stops[0].order!!))
  val correction=packet.copy(rows=listOf(packet.rows[0].copy(receivedCents=300,confirmed=false,changedAt="2027-01-01T02:02:00Z")))
  runBlocking{assertTrue(Repository(app).dao.applyPaymentPacket(route.id,"sellerQA",sellerGson.toJson(correction).toByteArray()))}
  ui.waitUntil(20000){ui.onAllNodesWithText("PAYMENT PENDING").fetchSemanticsNodes().isNotEmpty()}
  ui.onNodeWithText("PAYMENT PENDING").assertExists()
  ui.onNodeWithText("Outstanding: S$52.00").assertExists()
  ui.onNodeWithText("PAID",useUnmergedTree=true).assertDoesNotExist()
  ui.onNodeWithContentDescription("PayNow",useUnmergedTree=true).assertExists()
  ui.runOnIdle{assertEquals(route.stops[1],vm.route!!.stops[1])}
 }
}
