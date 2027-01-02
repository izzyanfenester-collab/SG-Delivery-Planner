package com.izzyan.sgdeliveryplanner

import java.time.Instant
import java.math.BigDecimal
import com.google.gson.JsonParser

internal const val RUNNER_PAYMENT_STAGING_PROJECT="sg-delivery-payment-922-test"
internal fun runnerPaymentTesting(packageName:String)=packageName.endsWith(".testing.b922") || packageName.endsWith(".testing.b923") || packageName.endsWith(".testing.b924") || packageName.endsWith(".testing.b925") || packageName.endsWith(".testing.b926") || packageName.endsWith(".testing.b927")
internal fun requireRunnerPaymentProject(packageName:String,project:String){
 if(runnerPaymentTesting(packageName))require(project==RUNNER_PAYMENT_STAGING_PROJECT){"TESTING pairs only with the isolated payment test workspace."}
}

data class SellerPaymentState(val payment:String,val expectedCents:Long,val receivedCents:Long,val confirmed:Boolean,val changedAt:String)
data class SellerCollectionSnapshot(val payment:String,val cents:Long,val sellerReceivedCents:Long)
internal data class SellerPaymentRow(val seq:Int,val id:String,val awb:String,val payment:String,val expectedCents:Long,val receivedCents:Long,val confirmed:Boolean,val changedAt:String)
internal data class SellerPaymentPacket(val format:String,val batchId:String,val routeSha256:String,val rows:List<SellerPaymentRow>)
internal data class SellerCollectionRow(val id:String,val awb:String,val seq:Int,val payment:String,val cents:Long,val sellerReceivedCents:Long)
internal fun readSellerPayment(raw:ByteArray):SellerPaymentPacket {
 require(raw.size in 1..65536){"Invalid payment payload size"}
 val root=JsonParser.parseString(raw.toString(Charsets.UTF_8)).asJsonObject
 // Reject missing and incorrectly typed fields before Gson can turn them into false/zero.
 require(root.keySet()==setOf("format","batchId","routeSha256","rows"))
 fun string(o:com.google.gson.JsonObject,k:String):String {val v=o.getAsJsonPrimitive(k);require(v.isString);return v.asString}
 require(string(root,"format")=="SG-DELIVERY-PAYMENT-1")
 require(liveId.matches(string(root,"batchId"))&&liveSha.matches(string(root,"routeSha256")))
 val rows=root.getAsJsonArray("rows");require(rows.size() in 1..100)
 rows.forEach{e->
  val r=e.asJsonObject
  require(r.keySet()==setOf("seq","id","awb","payment","expectedCents","receivedCents","confirmed","changedAt"))
  for(k in listOf("seq","expectedCents","receivedCents")){
   val v=r.getAsJsonPrimitive(k);require(v.isNumber&&v.asString.matches(Regex("[0-9]+"))&&v.asString.toLongOrNull()!=null)
  }
  require(r.getAsJsonPrimitive("seq").asLong in 1..100)
  require(r.getAsJsonPrimitive("expectedCents").asLong in 0..9_999_999_999L)
  require(r.getAsJsonPrimitive("receivedCents").asLong in 0..r.getAsJsonPrimitive("expectedCents").asLong)
  require(r.getAsJsonPrimitive("confirmed").isBoolean)
  require(liveId.matches(string(r,"id"))&&string(r,"awb").matches(Regex("[A-Z0-9. -]{1,32}"))&&string(r,"payment") in setOf("COD","PAYNOW","PAYLATER"))
  val at=string(r,"changedAt"); require(at.endsWith("Z"));Instant.parse(at)
 }
 val x=sellerGson.fromJson(root,SellerPaymentPacket::class.java)
 require(x.rows.map{it.seq}.distinct().size==x.rows.size&&x.rows.map{it.id}.distinct().size==x.rows.size&&x.rows.map{it.awb}.distinct().size==x.rows.size)
 return x
}
internal fun effectivePayment(order:CustomerOrder?):String?=order?.sellerPayment?.payment?:order?.paymentStatus
internal fun sellerConfirmedPaid(order:CustomerOrder?):Boolean=order?.sellerPayment?.let{it.confirmed&&it.receivedCents==it.expectedCents}==true
internal fun originalCents(order:CustomerOrder):Long=order.parcelPrice?.movePointRight(2)?.longValueExact()?:0
internal fun sellerOutstanding(order:CustomerOrder):Long=order.sellerPayment?.let{(it.expectedCents-it.receivedCents).coerceAtLeast(0)}?:originalCents(order)
internal fun sellerPaymentLabel(order:CustomerOrder?):String?{
 if(order?.sellerAwb==null)return null
 return when{
  sellerConfirmedPaid(order)&&effectivePayment(order)=="PAYNOW"->null
  sellerConfirmedPaid(order)->"NO COLLECTION"
  effectivePayment(order)=="PAYNOW"->"PAYMENT PENDING"
  effectivePayment(order)=="COD"->"COD TO COLLECT: S$"+BigDecimal.valueOf(sellerOutstanding(order),2).toPlainString()
  effectivePayment(order)=="PAYLATER"->"PAYLATER · seller collection pending"
  else->null
 }
}
internal fun sellerPaymentChangedAfterDelivery(order:CustomerOrder?):Boolean{
 val saved=order?.sellerCollection?:return false
 val current=order.sellerPayment?:return false
 return saved.payment!=current.payment||saved.sellerReceivedCents!=current.receivedCents
}
internal fun sellerOutstandingLabel(order:CustomerOrder?):String?{
 if(order?.sellerAwb==null||sellerConfirmedPaid(order)||effectivePayment(order)=="COD")return null
 return "Outstanding: S$"+BigDecimal.valueOf(sellerOutstanding(order),2).toPlainString()
}
internal fun collectionSnapshot(order:CustomerOrder,legacy:Boolean=false):SellerCollectionSnapshot{
 val payment=effectivePayment(order).orEmpty();val seller=order.sellerPayment
 // Prior versions infer expected collection from payment mode. Preserve this inference for
 // already-delivered parcels rather than retroactively rewriting the runner's recorded collection.
 return SellerCollectionSnapshot(payment,if(seller==null&&legacy)originalCents(order) else when(payment){
  "COD"->sellerOutstanding(order)
  // A seller-managed PayNow or PayLater pending amount is not runner collection.
  else->0
 },seller?.receivedCents?:0)
}
internal fun sellerCollections(plan:Plan):List<SellerCollectionRow> = plan.stops.mapIndexedNotNull{i,s->
 val o=s.order?:return@mapIndexedNotNull null
 if(normalizedStatus(s.status)!="DELIVERED"||o.sellerAwb==null)return@mapIndexedNotNull null
 val c=o.sellerCollection?:collectionSnapshot(o,legacy=true)
 SellerCollectionRow(s.orderId,o.sellerAwb,i+1,c.payment,c.cents,c.sellerReceivedCents)
}
internal fun applySellerPayment(plan:Plan,workspace:String,x:SellerPaymentPacket):Plan {
 require(plan.sellerWorkspace==null||plan.sellerWorkspace==workspace){"Payment workspace mismatch"}
 require(plan.sellerBatchId==x.batchId&&plan.sellerRouteSha==x.routeSha256){"Payment route checksum mismatch"}
 val next=plan.stops.toMutableList()
 for(row in x.rows){
  val i=row.seq-1;require(i in next.indices)
  val s=next[i];val o=requireNotNull(s.order)
  require(s.orderId==row.id&&o.orderId==row.id&&o.sellerAwb==row.awb&&o.sellerSequence==row.seq){"Payment parcel identity mismatch"}
  require(row.expectedCents==originalCents(o)){"Payment amount differs from immutable route"}
  val fresh=SellerPaymentState(row.payment,row.expectedCents,row.receivedCents,row.confirmed,row.changedAt)
  val old=o.sellerPayment
  if(old!=null){
   val cmp=Instant.parse(fresh.changedAt).compareTo(Instant.parse(old.changedAt))
   if(cmp<0)continue
   if(cmp==0){require(fresh.copy(changedAt=old.changedAt)==old){"Conflicting seller payment at same revision"};continue}
  }
  next[i]=s.copy(order=o.copy(sellerPayment=fresh,sellerCollection=o.sellerCollection?:if(normalizedStatus(s.status)=="DELIVERED")collectionSnapshot(o,legacy=true)else null))
 }
 return plan.copy(stops=next)
}
/** Merge only the cloud-owned fields into a local snapshot. Never overwrite local progress,
 * photos, geometry or the saved original order. Room serialization protects concurrent writers. */
internal fun mergeSellerPayments(local:Plan,saved:Plan?,freeze:Boolean=true):Plan {
 if(saved==null||local.sellerBatchId==null||local.id!=saved.id||local.sellerRouteSha!=saved.sellerRouteSha)return local
 return local.copy(stops=local.stops.map{s->
  val o=s.order?:return@map s
  val old=saved.stops.firstOrNull{it.orderId==s.orderId&&it.order?.sellerAwb==o.sellerAwb}?:return@map s
  val persisted=old.order?:return@map s
  val payment=listOfNotNull(persisted.sellerPayment,o.sellerPayment).maxByOrNull{Instant.parse(it.changedAt)}
  val merged=o.copy(sellerPayment=payment,sellerCollection=persisted.sellerCollection?:o.sellerCollection)
  val snapshot=merged.sellerCollection?:if(freeze&&normalizedStatus(s.status)=="DELIVERED"){if(normalizedStatus(old.status)=="DELIVERED")collectionSnapshot(persisted,legacy=true)else collectionSnapshot(merged)}else null
  s.copy(order=merged.copy(sellerCollection=snapshot))
 })
}
