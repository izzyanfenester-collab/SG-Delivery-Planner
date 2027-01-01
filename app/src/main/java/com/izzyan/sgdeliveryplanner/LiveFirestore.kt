package com.izzyan.sgdeliveryplanner

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import org.json.JSONArray
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.net.URLEncoder
import java.time.Instant

internal const val LIVE_CHUNK=192*1024
internal const val LIVE_MAX=8*1024*1024
internal val liveId=Regex("[A-Za-z0-9_-]{1,128}")
internal val liveSha=Regex("[0-9a-f]{64}")
internal data class LiveProject(val project:String,val apiKey:String) {
 init{require(project.matches(Regex("[a-z][a-z0-9-]{4,29}"))&&apiKey.matches(Regex("[A-Za-z0-9_-]{1,150}"))){"Invalid Firebase configuration"}}
}
internal data class LivePair(val config:LiveProject,val invite:String)
internal fun parseLivePair(code:String):LivePair {
 require(code.startsWith("SGLIVE1.")&&code.length<=1000){"Invalid seller pairing code"}
 val j=JSONObject(Base64.getUrlDecoder().decode(code.removePrefix("SGLIVE1.")).toString(Charsets.UTF_8))
 val invite=j.getString("invite");require(invite.matches(Regex("[0-9a-f]{32}"))){"Invalid seller pairing code"}
 return LivePair(LiveProject(j.getString("project"),j.getString("apiKey")),invite)
}
internal data class LiveAuth(val uid:String,val refresh:String,val token:String="",val until:Long=0)
internal data class LivePacket(val id:String,val kind:String,val batch:String,val published:String,val size:Int,val parts:Int,val purged:Boolean=false)
internal class LiveHttpException(val code:Int):Exception("Cloud sync request failed ($code)")
internal fun liveField(type:String,value:Any)=JSONObject().put(type,value)
internal fun liveFields(vararg pairs:Pair<String,JSONObject>)=JSONObject().apply{pairs.forEach{put(it.first,it.second)}}
internal fun liveString(value:String)=liveField("stringValue",value)
internal fun liveInteger(value:Int)=liveField("integerValue",value.toString())
internal fun liveBoolean(value:Boolean)=liveField("booleanValue",value)
internal fun liveTime(value:String)=liveField("timestampValue",value)
internal fun liveBinary(value:ByteArray)=liveField("bytesValue",Base64.getEncoder().encodeToString(value))
internal fun JSONObject.fieldText(name:String,type:String):String=getJSONObject(name).getString(type)
internal class LiveFirestore(
 val cfg:LiveProject, var auth:LiveAuth?, private val saveAuth:(LiveAuth)->Unit,
 private val authBase:String="https://identitytoolkit.googleapis.com/v1",
 private val tokenBase:String="https://securetoken.googleapis.com/v1",
 private val fsBase:String="https://firestore.googleapis.com/v1",
 private val http:OkHttpClient=OkHttpClient.Builder().connectTimeout(15,TimeUnit.SECONDS)
   .readTimeout(30,TimeUnit.SECONDS).callTimeout(40,TimeUnit.SECONDS).followRedirects(false).build()
){
 private val root="projects/${cfg.project}/databases/(default)/documents"
 private fun req(method:String,url:String,token:String="",body:String?=null,mime:String="application/json"):String{
  val rb=Request.Builder().url(url)
  if(token.isNotBlank())rb.header("Authorization","Bearer $token")
  rb.method(method,body?.toRequestBody(mime.toMediaType()))
  http.newCall(rb.build()).execute().use{r->
   if(!r.isSuccessful)throw LiveHttpException(r.code)
   val data=r.body?.byteStream()?.use{input->val output=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192);var n:Int
    while(input.read(buffer).also{n=it}>0){require(output.size()+n<=16*1024*1024){"Cloud response too large"};output.write(buffer,0,n)}
    output.toString("UTF-8")}.orEmpty()
   return data
  }
 }
 private fun persistAuth(a:LiveAuth){require(liveId.matches(a.uid)&&a.token.isNotBlank()&&a.refresh.isNotBlank());saveAuth(a);auth=a}
 fun anonymous(){
  if(auth!=null)return
  val j=JSONObject(req("POST","$authBase/accounts:signUp?key=${cfg.apiKey}",body=JSONObject().put("returnSecureToken",true).toString()))
  persistAuth(LiveAuth(j.getString("localId"),j.getString("refreshToken"),j.getString("idToken"),System.currentTimeMillis()+55*60*1000))
 }
 fun token():String{
  val a=requireNotNull(auth){"Pair Live Sync first"}
  if(a.token.isNotEmpty()&&System.currentTimeMillis()<a.until)return a.token
  val j=JSONObject(req("POST","$tokenBase/token?key=${cfg.apiKey}",body="grant_type=refresh_token&refresh_token="+URLEncoder.encode(a.refresh,"UTF-8"),mime="application/x-www-form-urlencoded"))
  require(j.getString("user_id")==a.uid){"Cloud account changed"}
  val fresh=LiveAuth(a.uid,j.getString("refresh_token"),j.getString("id_token"),System.currentTimeMillis()+55*60*1000)
  persistAuth(fresh);return fresh.token
 }
 private fun fs(method:String,path:String,body:JSONObject?=null)=req(method,"$fsBase/$root$path",token(),body?.toString())
 private fun get(path:String)=JSONObject(fs("GET","/$path"))
 private fun patch(path:String,fields:JSONObject){fs("PATCH","/$path",JSONObject().put("fields",fields))}
 private fun commit(writes:JSONArray){fs("POST",":commit",JSONObject().put("writes",writes))}
 fun claim(code:String):String{
  require(code.matches(Regex("[0-9a-f]{32}")))
  val d=get("invites/$code");val f=d.getJSONObject("fields")
  val seller=f.fieldText("seller","stringValue");val name=f.fieldText("name","stringValue");val runner=requireNotNull(auth).uid
  require(liveId.matches(seller)&&seller!=runner)
  val claimed=f.fieldText("claimed","stringValue");if(claimed==runner)return seller
  require(claimed.isEmpty()){"Pairing code already used"}
  val updateInvite=JSONObject().put("update",JSONObject().put("name","$root/invites/$code").put("fields",liveFields("claimed" to liveString(runner))))
   .put("updateMask",JSONObject().put("fieldPaths",JSONArray().put("claimed")))
   .put("currentDocument",JSONObject().put("updateTime",d.getString("updateTime")))
  val newMember=JSONObject().put("update",JSONObject().put("name","$root/workspaces/$seller/runners/$runner")
   .put("fields",liveFields("name" to liveString(name),"active" to liveBoolean(true),"invite" to liveString(code))))
   .put("currentDocument",JSONObject().put("exists",false))
  commit(JSONArray().put(updateInvite).put(newMember));return seller
 }
 // Deactivate exactly our own seller membership; the seller retains its mailbox and history.
 private fun membership(seller:String):String{
  val runner=requireNotNull(auth).uid;require(liveId.matches(seller)&&liveId.matches(runner)&&seller!=runner)
  return "workspaces/$seller/runners/$runner"
 }
 fun membershipActive(seller:String):Boolean=get(membership(seller)).getJSONObject("fields").getJSONObject("active").getBoolean("booleanValue")
 fun deactivateMembership(seller:String){
  val path=membership(seller)
  fs("PATCH","/$path?updateMask.fieldPaths=active&currentDocument.exists=true",JSONObject().put("fields",liveFields("active" to liveBoolean(false))))
  check(!membershipActive(seller)){"Seller membership is still active"}
 }
 private fun folder(seller:String,box:String):String{
  val runner=requireNotNull(auth).uid;require(liveId.matches(seller)&&liveId.matches(runner)&&box in setOf("toRunner","toSeller","toRunnerPayment"))
  return "workspaces/$seller/runners/$runner/$box"
 }
 private fun packet(d:JSONObject):LivePacket{
  val f=d.getJSONObject("fields")
  val p=LivePacket(f.fieldText("sha","stringValue"),f.fieldText("kind","stringValue"),f.fieldText("batch","stringValue"),f.fieldText("published","timestampValue"),f.fieldText("size","integerValue").toInt(),f.fieldText("parts","integerValue").toInt(),f.optJSONObject("purged")?.optBoolean("booleanValue",false)?:false)
  require(liveSha.matches(p.id)&&d.getString("name").endsWith("/"+p.id)&&liveId.matches(p.batch)&&p.size in 1..LIVE_MAX&&p.parts==(p.size+LIVE_CHUNK-1)/LIVE_CHUNK)
  Instant.parse(p.published);return p
 }
 fun list(seller:String,since:String,box:String="toRunner"):List<LivePacket>{
  require(box in setOf("toRunner","toRunnerPayment"))
  val parent=folder(seller,box).removeSuffix("/"+box)
  val q=JSONObject().put("from",JSONArray().put(JSONObject().put("collectionId",box)))
   .put("orderBy",JSONArray().put(JSONObject().put("field",JSONObject().put("fieldPath","published")).put("direction","ASCENDING"))).put("limit",500)
  if(since.isNotEmpty()){Instant.parse(since);q.put("where",JSONObject().put("fieldFilter",JSONObject().put("field",JSONObject().put("fieldPath","published")).put("op","GREATER_THAN_OR_EQUAL").put("value",liveTime(since))))}
  val list=JSONArray(fs("POST","/$parent:runQuery",JSONObject().put("structuredQuery",q)))
  return (0 until list.length()).mapNotNull{list.getJSONObject(it).optJSONObject("document")?.let(::packet)}
 }
 fun acknowledgeRoute(seller:String,p:LivePacket,box:String="toRunner"){
  require(box in setOf("toRunner","toRunnerPayment"))
  val path=folder(seller,box)+"/"+p.id
  fs("PATCH","/$path?updateMask.fieldPaths=runnerReceived",JSONObject().put("fields",liveFields("runnerReceived" to liveBoolean(true))))
 }
 fun fetch(seller:String,p:LivePacket,box:String="toRunner"):ByteArray{
  require((box=="toRunner"&&p.kind=="route"||box=="toRunnerPayment"&&p.kind=="payment")&&p.size in 1..LIVE_MAX&&p.parts==(p.size+LIVE_CHUNK-1)/LIVE_CHUNK&&liveSha.matches(p.id))
  val folder=folder(seller,box)+"/"+p.id;val out=java.io.ByteArrayOutputStream(p.size)
  for(i in 0 until p.parts){val f=get("$folder/chunks/$i").getJSONObject("fields")
   val b=Base64.getDecoder().decode(f.fieldText("data","bytesValue"));require(b.size in 1..LIVE_CHUNK&&out.size()+b.size<=p.size);out.write(b)}
  val bytes=out.toByteArray();require(bytes.size==p.size&&sellerSHA(bytes)==p.id){"Cloud route checksum mismatch"};return bytes
 }
 fun send(seller:String,kind:String,batch:String,body:ByteArray):String{
  require(kind in setOf("result","summary")&&liveId.matches(batch)&&body.size in 1..LIVE_MAX)
  val id=sellerSHA(body);val path=folder(seller,"toSeller")+"/"+id
  val parts=(body.size+LIVE_CHUNK-1)/LIVE_CHUNK
  fun existing():Boolean=try{val p=packet(get(path));require(p.id==id&&p.kind==kind&&p.batch==batch&&p.size==body.size&&p.parts==parts);true}catch(e:LiveHttpException){if(e.code==404)false else throw e}
  if(existing())return id
  for(i in 0 until parts)patch("$path/chunks/$i",liveFields("data" to liveBinary(body.copyOfRange(i*LIVE_CHUNK,minOf(body.size,(i+1)*LIVE_CHUNK)))))
  val fields=liveFields("kind" to liveString(kind),"batch" to liveString(batch),"sha" to liveString(id),"size" to liveInteger(body.size),"parts" to liveInteger(parts))
  val write=JSONObject().put("update",JSONObject().put("name","$root/$path").put("fields",fields))
   .put("currentDocument",JSONObject().put("exists",false)).put("updateTransforms",JSONArray().put(JSONObject().put("fieldPath","published").put("setToServerValue","REQUEST_TIME")))
  try{commit(JSONArray().put(write))}catch(e:Exception){if(!existing())throw e}
  return id
 }
}
