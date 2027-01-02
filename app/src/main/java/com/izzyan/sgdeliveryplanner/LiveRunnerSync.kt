package com.izzyan.sgdeliveryplanner

import android.content.Context
import android.graphics.Bitmap
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.Base64
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class RunnerLiveState(
 var config:LiveProject?=null,var uid:String="",var refresh:String="",var seller:String="",var pendingInvite:String="",
 var cursor:String="",var seen:MutableSet<String> = linkedSetOf(),var routes:MutableMap<String,String> = linkedMapOf(),
 var sent:MutableMap<String,String> = linkedMapOf(),var last:String="",var notice:String="Not paired",
 var owners:MutableMap<String,String> = linkedMapOf(),var unpairPending:Boolean=false,
 var paymentCursor:String="",var paymentSeen:MutableSet<String> = linkedSetOf()
)
// Auth refresh token never enters Room route/history backup. Encrypt app-private state using Android Keystore.
internal class RunnerLiveStorage(private val context:Context){
 private val file=AtomicFile(File(context.noBackupFilesDir,"live-sync-state"))
 private val alias="sg-live-sync-v1"
 private fun key():SecretKey {
  val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  return ks.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
   init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
  }.generateKey()
 }
 fun load():RunnerLiveState{
  if(!file.baseFile.exists())return RunnerLiveState()
  val j=JSONObject(file.readFully().toString(Charsets.UTF_8))
  val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.getDecoder().decode(j.getString("iv"))))
  val raw=cipher.doFinal(Base64.getDecoder().decode(j.getString("data")))
  return requireNotNull(sellerGson.fromJson(raw.toString(Charsets.UTF_8),RunnerLiveState::class.java))
 }
 fun save(state:RunnerLiveState){
  val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
  val raw=cipher.doFinal(sellerGson.toJson(state).toByteArray())
  val j=JSONObject().put("iv",Base64.getEncoder().encodeToString(cipher.iv)).put("data",Base64.getEncoder().encodeToString(raw)).toString().toByteArray()
  val out=file.startWrite();try{out.write(j);file.finishWrite(out)}catch(e:Exception){file.failWrite(out);throw e}
 }
}
// Route keys cannot collide when different sellers happen to use the same batch number.
internal fun liveScopedRouteId(seller:String,batch:String):String{
 require(liveId.matches(seller)&&liveId.matches(batch))
 return "seller-"+sellerSHA("$seller/$batch".toByteArray(Charsets.UTF_8))
}
internal fun detachedLiveState(s:RunnerLiveState):RunnerLiveState{
 val owners=s.owners.toMutableMap()
 s.routes.keys.forEach{owners[it]=s.seller}
 return RunnerLiveState(owners=owners,notice="Unpaired · History and Payment preserved")
}
internal fun verifyCompletedForUnpair(plans:List<Plan>){
 require(plans.all{savedDeliveryStatus(it)==SavedDeliveryStatus.COMPLETED}){"Finish all assigned deliveries before unpairing; your current routes are protected."}
}
internal data class LiveResultUpload(val manifest:SellerResultManifest,val files:Map<String,String>)
internal data class LiveSummaryUpload(val batchId:String,val routeSha256:String,val at:String,val delivered:Int,val onHold:Int,val pending:Int,val total:Int,
 val codCents:Long,val payNowCents:Long,val payLaterCents:Long,val cashOnHand:String,val remark:String,val report:String, val paymentSyncVersion:Int?=null,val sellerDirectCents:Long?=null,val collections:List<SellerCollectionRow>?=null)
internal fun liveProofCopy(store:OrderProofStore,id:String):ByteArray{
 val file=store.file(id)?:error("Saved proof is missing")
 if(file.length() in 1..(220*1024))return file.readBytes()
 val bitmap=store.decode(file,1280)?:error("Proof cannot be read")
 try{
  for(q in listOf(85,70,55,40)){val out=java.io.ByteArrayOutputStream();check(bitmap.compress(Bitmap.CompressFormat.JPEG,q,out));if(out.size()<=256*1024)return out.toByteArray()}
  val reduced=Bitmap.createScaledBitmap(bitmap,maxOf(1,bitmap.width/2),maxOf(1,bitmap.height/2),true)
  try{val out=java.io.ByteArrayOutputStream();check(reduced.compress(Bitmap.CompressFormat.JPEG,70,out));require(out.size()<=256*1024){"Proof exceeds automatic transfer limit; use manual share"};return out.toByteArray()}
  finally{if(reduced!==bitmap)reduced.recycle()}
 }finally{bitmap.recycle()}
}
internal fun liveSummary(plan:Plan,legacy:Boolean=plan.stops.none{it.order?.sellerPayment!=null}):LiveSummaryUpload?{
 if(activeDeliveryPlan(plan)!=null)return null
 val time=sellerResultTime(plan.summarySavedAt?:plan.reviewedFinishedAt?:plan.actualCompletion);if(time.isEmpty())return null
 val delivered=plan.stops.filter{normalizedStatus(it.status)=="DELIVERED"}
 val hold=plan.stops.count{normalizedStatus(it.status)=="ON_HOLD"}
 // Seller .21 predates the payment mailbox and validates the legacy totals
 // against the immutable dispatched route, not the runner's collected funds.
 // Without an overlay, transmit the exact old wire contract and report text.
 val collections=if(legacy)null else sellerCollections(plan)
 fun total(payment:String)=if(legacy)delivered.filter{it.order?.paymentStatus==payment}.sumOf{it.order?.parcelPrice?.movePointRight(2)?.longValueExact()?:0}
   else requireNotNull(collections).filter{it.payment==payment}.sumOf{it.cents}
 return LiveSummaryUpload(requireNotNull(plan.sellerBatchId),requireNotNull(plan.sellerRouteSha),time,delivered.size,hold,plan.stops.size-delivered.size-hold,
 plan.stops.size,total("COD"),total("PAYNOW"),total("PAYLATER"),plan.cashOnHand,plan.remark.take(1000),buildSummaryReport(plan).take(4096),if(legacy)null else 1,collections?.sumOf{it.sellerReceivedCents},collections)
}
internal fun liveSummaryPayload(plan:Plan,lastSent:String?):ByteArray?{
 val summary=liveSummary(plan)?:return null
 fun bytes(x:LiveSummaryUpload)=sellerGson.toJson(x).toByteArray(Charsets.UTF_8)
 val raw=bytes(summary)
 if(sellerSHA(raw)==lastSent)return null
 // Build 926 and earlier appended settlement metadata to the free-text report.
 // Retain the old digest as a deduplication alias so a formatting upgrade alone
 // never overwrites an already-accepted summary at the same timestamp.
 if(summary.paymentSyncVersion!=null&&lastSent!=null){
  val previous=summary.copy(report=buildSummaryReport(plan,true).take(4096))
  if(sellerSHA(bytes(previous))==lastSent)return null
 }
 // An existing legacy report already accepted at exactly this saved timestamp
 // cannot be replaced by another payload just because a late seller payment
 // snapshot arrived after delivery. An explicit summary save advances time.
 if(summary.paymentSyncVersion!=null&&lastSent!=null&&sellerSHA(bytes(requireNotNull(liveSummary(plan,legacy=true))))==lastSent)return null
 return raw
}
internal class RunnerLiveService(private val context:Context,private val repo:Repository){
 companion object{private val mutex=Mutex(); @Volatile private var cachedAuth:LiveAuth?=null}
 private val storage=RunnerLiveStorage(context)
 suspend fun paired():Boolean=withContext(Dispatchers.IO){runCatching{storage.load().seller.isNotBlank()}.getOrDefault(false)}
 suspend fun receivedUnstarted():List<String> = withContext(Dispatchers.IO){mutex.withLock{
  val state=storage.load();state.routes.keys.mapNotNull{id->repo.dao.route(id)?.let(repo::decode)?.takeIf{savedDeliveryStatus(it)==SavedDeliveryStatus.NOT_STARTED}}.sortedBy{it.start}.map{it.id}
 }}
 suspend fun stateNotice():String=withContext(Dispatchers.IO){runCatching{storage.load().notice}.getOrDefault("Live Sync storage unavailable; manual import still works")}
 private fun client(state:RunnerLiveState):LiveFirestore{
  val config=requireNotNull(state.config);requireRunnerPaymentProject(context.packageName,config.project)
  return LiveFirestore(config,state.uid.takeIf{it.isNotBlank()}?.let{uid->cachedAuth?.takeIf{it.uid==uid&&it.refresh==state.refresh}?:LiveAuth(uid,state.refresh)},{a->
   state.uid=a.uid;state.refresh=a.refresh;storage.save(state);cachedAuth=a
  })
 }
 suspend fun pair(code:String)=withContext(Dispatchers.IO){mutex.withLock{
  val pair=parseLivePair(code.trim());requireRunnerPaymentProject(context.packageName,pair.config.project);val s=storage.load()
  require(s.seller.isBlank()){"Already paired. Existing routes protected."}
  // Retain identity after successful anonymous sign-in even if invite claim response is interrupted.
  if(s.config!=null)require(s.config==pair.config){"Existing pending pairing uses another Firebase project"}
  s.config=pair.config;s.pendingInvite=pair.invite;storage.save(s)
  val c=client(s);c.anonymous()
  s.seller=c.claim(pair.invite);s.pendingInvite="";s.notice="Paired · ready for assigned routes";storage.save(s)
  scheduleRunnerLive(context)
 }}
 suspend fun unpair()=withContext(Dispatchers.IO){mutex.withLock{
  val s=storage.load()
  require(s.seller.isNotBlank()){"Not paired"}
  val c=client(s)
  // A confirmed revoke is sufficient after a prior interrupted disconnect.
  // If already revoked externally, preserve manual export access; never erase history.
  val active=c.membershipActive(s.seller)
  if(active){
   s.unpairPending=false;storage.save(s)
   syncLocked(s)
   require(!s.notice.contains("proof waiting")){"Proof still waiting. Retry sync or use Share Results before switching."}
   require(!s.notice.contains("payment waiting")&&!s.notice.contains("payment update waiting")){"A seller payment update is unresolved. Retry sync before switching."}
  }
  val plans=s.routes.map{(id,digest)->
   val p=repo.dao.route(id)?.let(repo::decode)?:error("Assigned route missing; restore History before unpairing.")
   require(p.sellerRouteSha==digest&& (p.sellerWorkspace==null||p.sellerWorkspace==s.seller)){"Assigned route ownership mismatch"}
   p
  }
  verifyCompletedForUnpair(plans)
  if(active){
   require(plans.all{liveSummary(it)!=null}){"Save all batch summaries before unpairing."}
   // Persist the transition before the server-side change. A crash cannot silently resume syncing a deactivated membership.
   s.unpairPending=true;s.notice="Disconnect requested · waiting for confirmation";storage.save(s)
   try{client(s).deactivateMembership(s.seller)}catch(e:LiveHttpException){
    if(e.code==403&&c.membershipActive(s.seller)){
     s.unpairPending=false;s.notice="Seller must revoke this runner first; sync data retained";storage.save(s)
     error("Seller must revoke this runner in Live Auto Sync, then tap Unpair again.")
    }
    if(c.membershipActive(s.seller))throw e
   }
  }
  val cleared=detachedLiveState(s)
  if(!active&&!s.unpairPending)cleared.notice="Unpaired · if seller revoked access, share unsent reports manually from History"
  storage.save(cleared);cachedAuth=null
  WorkManager.getInstance(context).cancelUniqueWork("seller-live-periodic")
  WorkManager.getInstance(context).cancelUniqueWork("seller-live-send")
 }}
 suspend fun sync():List<String> = withContext(Dispatchers.IO){mutex.withLock{syncLocked(storage.load())}}
 private suspend fun syncLocked(s:RunnerLiveState):List<String>{
  if(s.seller.isBlank()||s.unpairPending)return emptyList()
  val c=client(s);val newIds=mutableListOf<String>();var proofPending=false
  return try{
   // Only immutable published headers. Receive and persist before acknowledging cursor.
   for(p in c.list(s.seller,s.cursor)){
    if(p.published==s.cursor&&p.id in s.seen)continue
    require(p.kind=="route")
    if(p.purged){
     if(p.published!=s.cursor){s.cursor=p.published;s.seen.clear()}
     s.seen.add(p.id);storage.save(s);continue
    }
    val x=readSellerRoute(c.fetch(s.seller,p))
    require(x.route.batchId==p.batch){"Route batch does not match"}
    val legacyId="seller-"+x.route.batchId
    val legacy=repo.dao.route(legacyId)?.let(repo::decode)
    val routeId=if(legacyId in s.routes || s.owners[legacyId]==s.seller ||
     (legacy!=null && s.owners[legacyId]==null && legacy.sellerWorkspace==null && legacy.sellerRouteSha==x.digest)) legacyId
     else liveScopedRouteId(s.seller,x.route.batchId)
    val prev=repo.dao.route(routeId)
    if(prev!=null){val plan=repo.decode(prev);require(plan.sellerRouteSha==x.digest &&
     (plan.sellerWorkspace==null||plan.sellerWorkspace==s.seller) &&
     (s.owners[routeId]==null||s.owners[routeId]==s.seller)){"Existing route checksum or owner conflict. Manual progress protected."}}
    else{
     val areas=sellerAreaIndex(context,x.route.parcels.map{it.postal})
     val prefs=context.getSharedPreferences("settings",0)
     val start=java.time.LocalDate.now().atStartOfDay().plusMinutes(prefs.getInt("start",600).toLong())
     val plan=createSellerPlan(x,start,prefs.getInt("service",8),prefs.getString("traffic","Normal")?:"Normal",prefs.getString("exchangeRate","3.60")?:"3.60",areas).copy(id=routeId,sellerWorkspace=s.seller)
     // Insert only if absent, so a concurrent manual import never loses status.
     repo.dao.insertRestoredRoutes(listOf(SavedRoute(plan.id,PlanJson.encode(plan),plan.created)))
     val saved=repo.dao.route(routeId)?:error("Could not persist incoming route")
     require(repo.decode(saved).sellerRouteSha==x.digest && repo.decode(saved).sellerWorkspace==s.seller){"Conflicting route already saved"}
     newIds.add(routeId)
    }
    // ACK only after the exact route is confirmed in Room. Retry after interrupted ACK.
    c.acknowledgeRoute(s.seller,p)
    if(p.published!=s.cursor){s.cursor=p.published;s.seen.clear()}
    s.seen.add(p.id);s.routes[routeId]=x.digest;s.owners[routeId]=s.seller;storage.save(s)
   }
   // Old production rules do not recognize this separate mailbox. Do not block existing
   // route/result sync; keep payment cursor intact and clearly report its unavailable status.
   var paymentWarning=""
   try{
    for(p in c.list(s.seller,s.paymentCursor,"toRunnerPayment")){
     if(p.published==s.paymentCursor&&p.id in s.paymentSeen)continue
     require(p.kind=="payment")
     if(!p.purged){
      require(p.parts==1&&p.size<=65536)
      val raw=c.fetch(s.seller,p,"toRunnerPayment")
      val x=readSellerPayment(raw);require(x.batchId==p.batch)
      val id=s.routes.entries.singleOrNull{it.value==x.routeSha256}?.key
      if(id==null){paymentWarning=" · payment waiting for matching route";break}
      require(s.owners[id]==s.seller)
      if(!repo.dao.applyPaymentPacket(id,s.seller,raw)){paymentWarning=" · payment waiting for matching saved route";break}
      c.acknowledgeRoute(s.seller,p,"toRunnerPayment")
     }
     if(p.published!=s.paymentCursor){s.paymentCursor=p.published;s.paymentSeen.clear()}
     s.paymentSeen.add(p.id);storage.save(s)
    }
   }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){
    paymentWarning=if(e is LiveHttpException&&e.code==403) " · payment sync unavailable on this server" else " · payment update waiting for review/retry"
   }
   // Durable Room history is the outbox. Compare per-row immutable content hashes after each locally committed update,
   // so after airplane mode, process death, or reboot the same result resumes without duplicate status/proofs.
   for((id,digest) in s.routes.toMap()){
    val plan=repo.dao.route(id)?.let(repo::decode)?:continue
    require(plan.sellerRouteSha==digest && (plan.sellerWorkspace==null||plan.sellerWorkspace==s.seller) && (s.owners[id]==null||s.owners[id]==s.seller)){"Saved route owner mismatch; sync stopped"}
    val batch=requireNotNull(plan.sellerBatchId)
    for((i,stop) in plan.stops.withIndex()){
     val order=stop.order?:continue
     val status=normalizedStatus(stop.status)
     if(status=="PENDING"&&order.proofFileId==null&&order.paymentProofFileId==null)continue
     val time=sellerResultTime(if(status=="DELIVERED")stop.completedAt else stop.reviewedAt)
     val reason=listOfNotNull(stop.holdReason,stop.holdNote).joinToString(" · ")
     val row=SellerResultRow(i+1,stop.orderId,requireNotNull(order.sellerAwb),status,time,reason,emptyList())
     fun payload(r:SellerResultRow,photos:Map<String,String> = emptyMap())=sellerGson.toJson(LiveResultUpload(SellerResultManifest("SG-DELIVERY-RESULTS-1",batch,digest,listOf(r)),photos)).toByteArray()
     fun sendIfNew(slot:String,kind:String,raw:ByteArray){
      val h=sellerSHA(raw);if(s.sent[slot]==h)return
      c.send(s.seller,kind,batch,raw);s.sent[slot]=h;storage.save(s)
     }
     sendIfNew("$id/${i+1}/status","result",payload(row))
     val proofs=mutableListOf<SellerProofResult>();val images=linkedMapOf<String,String>()
     val store=OrderProofStore(context)
     val proofVersion=sellerSHA((listOf(status,time,reason,order.proofFileId,order.proofUploadedAt,order.paymentProofFileId,order.paymentProofUploadedAt).joinToString("\u001f")).toByteArray())
     val proofSlot="$id/${i+1}/proof-version"
     if(s.sent[proofSlot]==proofVersion)continue
     fun include(photo:String?,at:String?,kind:String){
      if(photo==null)return
      val b=liveProofCopy(store,photo);val h=sellerSHA(b);val t=sellerResultTime(at);require(t.isNotBlank())
      proofs.add(SellerProofResult(h,kind,t));images[h]=Base64.getEncoder().encodeToString(b)
     }
     try{
      include(order.proofFileId,order.proofUploadedAt,"Delivery");include(order.paymentProofFileId,order.paymentProofUploadedAt,"Payment")
      if(proofs.isNotEmpty())sendIfNew("$id/${i+1}/proof","result",payload(row.copy(proofs=proofs),images))
      s.sent[proofSlot]=proofVersion;storage.save(s)
     }catch(e:LiveHttpException){throw e}catch(e:Exception){proofPending=true}
    }
    val slot="$id/summary"
    liveSummaryPayload(plan,s.sent[slot])?.let{raw->
     val h=sellerSHA(raw);c.send(s.seller,"summary",batch,raw);s.sent[slot]=h;storage.save(s)
    }
   }
   s.last=java.time.Instant.now().toString();s.notice=if(proofPending)"Connected · proof waiting or use manual Share Results" else "Connected · last sync "+s.last;s.notice+=paymentWarning;storage.save(s);newIds
  }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){
   s.notice="Waiting to sync · "+(e.message?:"Retry when online");storage.save(s);throw e
  }
 }
}
internal fun scheduleRunnerLive(context:Context){
 val constraints=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
 val periodic=PeriodicWorkRequestBuilder<RunnerLiveWorker>(15,TimeUnit.MINUTES).setConstraints(constraints).build()
 WorkManager.getInstance(context).enqueueUniquePeriodicWork("seller-live-periodic",ExistingPeriodicWorkPolicy.KEEP,periodic)
 enqueueRunnerLive(context)
}
internal fun enqueueRunnerLive(context:Context){
 val req=OneTimeWorkRequestBuilder<RunnerLiveWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
  .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.SECONDS).build()
 WorkManager.getInstance(context).enqueueUniqueWork("seller-live-send",ExistingWorkPolicy.KEEP,req)
}
class RunnerLiveWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){
 override suspend fun doWork():Result=try{
  val service=RunnerLiveService(applicationContext,Repository(applicationContext));if(service.paired())service.sync();Result.success()
 }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:Exception){Result.retry()}
}
