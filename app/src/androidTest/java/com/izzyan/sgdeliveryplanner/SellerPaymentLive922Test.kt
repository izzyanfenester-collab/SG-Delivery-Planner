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
   s.copy(orderId="QA-${i+1}",order=CustomerOrder(orderId="QA-${i+1}",postalCode=place.postal,customerName="TEST ONLY ${i+1}",phoneNumber=if(i==0) "+6580000001" else null,originalMessage="ORDER TEST ONLY\nName: TEST ONLY ${i+1}\nTotal: $55 (COD)",parcelPrice=BigDecimal("55.00"),paymentStatus="COD",sellerAwb="S27010100${i+1}",sellerSequence=i+1))
  })
  runBlocking{vm.repo.save(route)}
  ui.runOnIdle{vm.route=route;vm.screen="Delivery"}
  fun assertCompactCard(expectedLogo:String){
   ui.waitUntil(20000){ui.onAllNodesWithText("AWB : S270101001",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
   ui.onNodeWithText("AWB : S270101001",useUnmergedTree=true).assertExists()
   ui.onNodeWithText("Customer : TEST ONLY 1",useUnmergedTree=true).assertExists()
   ui.onAllNodesWithText("Parcel Price : $55.00",useUnmergedTree=true).onFirst().assertExists()
   ui.onAllNodesWithContentDescription(expectedLogo,useUnmergedTree=true).onFirst().assertExists()
   for(text in listOf("COD TO COLLECT","PAYMENT PENDING","PENDING PAYMENT","Outstanding:","Seller payment is as last synced","Seller payment sync unavailable or waiting")){
    ui.onNodeWithText(text,substring=true,useUnmergedTree=true).assertDoesNotExist()
   }
  }
  fun assertBothPages(expectedLogo:String){
   for(page in listOf("Route","Delivery")){
    ui.runOnIdle{vm.screen=page}
    assertCompactCard(expectedLogo)
   }
  }
  assertBothPages("Cash on Delivery")
  val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
  val initialCod=SellerPaymentPacket("SG-DELIVERY-PAYMENT-1","B-QA922","a".repeat(64),
   listOf(SellerPaymentRow(1,"QA-1","S270101001","COD",5500,0,false,"2027-01-01T02:00:00Z")))
  runBlocking { assertTrue(Repository(app).dao.applyPaymentPacket(route.id,"sellerQA",sellerGson.toJson(initialCod).toByteArray())) }
  ui.waitUntil(20000){vm.route?.stops?.firstOrNull()?.order?.sellerPayment?.payment=="COD"}
  for(page in listOf("Route","Delivery")){
   ui.runOnIdle{vm.screen=page}
   ui.waitUntil(20000){ui.onAllNodesWithText("Send message").fetchSemanticsNodes().isNotEmpty()}
   ui.onNodeWithText("Send message").performClick()
   ui.onNodeWithText("Choose WhatsApp").assertExists()
   val latest=vm.route!!.stops.first()
   val draft=deliveryWhatsAppMessageDraft(latest)!!
   assertTrue(draft.contains("COD Amount: S$55.00"))
   assertFalse(draft.contains("Original Order Details"))
   assertFalse(draft.contains("dispatch snapshot"))
   assertTrue(draft.contains("=================================\n" + latest.order!!.originalMessage))
   for(choice in WhatsAppChoice.entries){
    assertEquals(draft,customerWhatsAppIntent(latest.order!!.phoneNumber!!,choice,draft).data!!.getQueryParameter("text"))
   }
   ui.onNodeWithText("Cancel").performClick()
  }
  fun assertReportPreview(mode:String){
   val stop=vm.route!!.stops.first()
   assertEquals(mode,effectivePayment(stop.order))
   val text=singleDeliveryReportText(stop,0,"TEST ONLY")
   assertTrue(text.contains("Parcel Price : $55.00"))
   assertFalse(text.contains("COD TO COLLECT"))
   assertFalse(text.contains("PAYMENT PENDING"))
   assertFalse(text.contains("Outstanding:"))
   ui.runOnIdle{vm.deliveryReportOrderId=stop.orderId}
   ui.waitUntil(20000){ui.onAllNodesWithContentDescription("Delivery Report 460011").fetchSemanticsNodes().isNotEmpty()}
   ui.onNodeWithContentDescription("Delivery Report 460011").assertExists()
   ui.onAllNodesWithText("Share Report").onLast().assertIsEnabled()
   ui.onNodeWithText("Close").performClick()
  }
  assertReportPreview("COD")
  val packet=SellerPaymentPacket("SG-DELIVERY-PAYMENT-1","B-QA922","a".repeat(64),listOf(SellerPaymentRow(1,"QA-1","S270101001","PAYNOW",5500,5500,true,"2027-01-01T02:01:00Z")))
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
  assertBothPages("PayNow")
  ui.runOnIdle{
   assertEquals(route.id,vm.route!!.id);assertEquals(route.stops[1],vm.route!!.stops[1])
   assertEquals(route.geometry,vm.route!!.geometry)
  }
  val saved=runBlocking{vm.repo.decode(vm.repo.dao.route(route.id)!!)}
  assertTrue(sellerConfirmedPaid(saved.stops[0].order))
  assertEquals(0L,sellerOutstanding(saved.stops[0].order!!))
  val correction=packet.copy(rows=listOf(packet.rows[0].copy(receivedCents=300,confirmed=false,changedAt="2027-01-01T02:02:00Z")))
  runBlocking{assertTrue(Repository(app).dao.applyPaymentPacket(route.id,"sellerQA",sellerGson.toJson(correction).toByteArray()))}
  ui.waitUntil(20000){vm.route?.stops?.firstOrNull()?.order?.let{sellerOutstanding(it)==5200L&&!sellerConfirmedPaid(it)}==true}
  assertBothPages("PayNow")
  assertReportPreview("PAYNOW")
  // Click the exact entry point on both screens. Emulator has no WhatsApp installed;
  // verify the fallback chooser and the editable intent URI, never send a real message.
  for(page in listOf("Route","Delivery")){
   ui.runOnIdle{vm.screen=page}
   ui.waitUntil(20000){ui.onAllNodesWithText("Send message").fetchSemanticsNodes().isNotEmpty()}
   ui.onNodeWithText("Send message").performClick()
   ui.onNodeWithText("Review order details").assertExists()
   ui.onNodeWithText("Review in WhatsApp").performClick()
   ui.onNodeWithText("Choose WhatsApp").assertExists()
   val latest=vm.route!!.stops.first()
   val draft=deliveryWhatsAppMessageDraft(latest)!!
   assertTrue(draft.contains("💰 *Payment method: PayNow*"))
   assertFalse(draft.contains("payment pending",ignoreCase=true))
   assertFalse(draft.contains("verify with seller",ignoreCase=true))
   assertFalse(draft.contains("Original Order Details"))
   assertFalse(draft.contains("dispatch snapshot"))
   assertTrue(draft.contains("=================================\n" + latest.order!!.originalMessage))
   for(choice in WhatsAppChoice.entries){
    assertEquals(draft,customerWhatsAppIntent(latest.order!!.phoneNumber!!,choice,draft).data!!.getQueryParameter("text"))
   }
   ui.onNodeWithText("Cancel").performClick()
  }
  val corrected=runBlocking{vm.repo.decode(vm.repo.dao.route(route.id)!!)}
  assertEquals(5200L,sellerOutstanding(corrected.stops[0].order!!))
  assertFalse(sellerConfirmedPaid(corrected.stops[0].order))
  ui.onNodeWithText("PAID",useUnmergedTree=true).assertDoesNotExist()
  ui.onNodeWithContentDescription("PayNow",useUnmergedTree=true).assertExists()
  ui.runOnIdle{assertEquals(route.stops[1],vm.route!!.stops[1])}
  // Summary preview of a seller route must have precisely the old visible fields.
  val finished=corrected.copy(stops=corrected.stops.map{it.copy(status="DELIVERED",completedAt="2027-01-01T11:00:00")},
   current=corrected.stops.size,reviewedFinishedAt="2027-01-01T11:00:00",summarySavedAt="2027-01-01T11:00:00",cashOnHand="55",remark="Synthetic summary")
  val savedSummary=runBlocking{
   vm.repo.save(finished)
   requireNotNull(vm.repo.dao.route(finished.id))
  }
  ui.runOnIdle{vm.open(savedSummary)}
  ui.waitUntil(20000){ui.onAllNodesWithText("Delivery Report Summary").fetchSemanticsNodes().isNotEmpty()}
  ui.onNodeWithText("Remark: Synthetic summary").assertExists()
  for(text in listOf("Runner COD (expected)","Runner PayNow (legacy estimate)","Seller receipts at delivery","Payment note:")){
   ui.onNodeWithText(text,substring=true).assertDoesNotExist()
  }
  ui.onNodeWithText("Close").performClick()
 }
}
