package com.izzyan.sgdeliveryplanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.*
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.*
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val CONFIG909="https://raw.githubusercontent.com/izzyanfenester-collab/SG-Delivery-Planner/feature/build-909-lta-live-traffic-testing/traffic909/endpoint.json"
// Only the project's authenticated GitHub HTTPS configuration may select a
// backend, and only SG Delivery service origins are accepted. Redirects are disabled.
internal fun trafficOrigin912(candidate:String):String {
    require(candidate.matches(Regex("""https://sg-delivery-[a-z0-9-]+\.onrender\.com""")))
    return candidate
}
internal fun registrationRequest912(base:String,code:String?):Request.Builder {
    val origin=trafficOrigin912(base)
    val path=if(code==null)"/v1/registration" else "/v1/activate"
    val builder=Request.Builder().url(origin+path)
    if(code!=null){
        require(code.matches(Regex("[0-9a-f]{32}")))
        builder.post(ByteArray(0).toRequestBody()).header("X-Activation",code)
    }
    return builder
}
private const val ALIAS909="sg-traffic-909"
private fun ByteArray.url909()=Base64.encodeToString(this,Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)

internal object Identity909 {
    @Synchronized fun identity():KeyPair {
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        if(store.containsAlias(ALIAS909))
            return KeyPair(store.getCertificate(ALIAS909).publicKey,store.getKey(ALIAS909,null) as PrivateKey)
        return KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore").apply{
            initialize(KeyGenParameterSpec.Builder(ALIAS909,KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).build())
        }.generateKeyPair()
    }
    fun fingerprint()=MessageDigest.getInstance("SHA-256").digest(identity().public.encoded)
        .joinToString(""){"%02x".format(it.toInt() and 255)}
    fun sign(request:Request.Builder,path:String,code:String?=null) {
        val key=identity()
        val time=System.currentTimeMillis().toString()
        val nonce=UUID.randomUUID().toString().replace("-","")
        val proof=Signature.getInstance("SHA256withECDSA").run {
            initSign(key.private)
            val payload=if(code==null)"GET\n$path\n$time\n$nonce" else {
                val digest=MessageDigest.getInstance("SHA-256").digest(code.toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}
                "POST\n$path\n$time\n$nonce\n$digest"
            }
            update(payload.toByteArray())
            sign().url909()
        }
        request.header("X-Device",key.public.encoded.url909()).header("X-Nonce",nonce)
            .header("X-Time",time).header("X-Proof",proof)
    }
}
internal data class Snapshot909<T>(val data:T,val time:Long,val etag:String,val count:Int)
internal class TrafficClient909(private val productionAllowed:Boolean=true) {
    private val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .readTimeout(210,TimeUnit.SECONDS).callTimeout(260,TimeUnit.SECONDS).retryOnConnectionFailure(false).build()
    private var url=""
    private var until=0L
    @Synchronized private fun server():String {
        require(productionAllowed){"Production live traffic is disabled in B922 TESTING."}
        val now=System.currentTimeMillis()
        if(now>=until) {
            until=now+60000
            url=""
            http.newBuilder().callTimeout(20,TimeUnit.SECONDS).build()
                .newCall(Request.Builder().url(CONFIG909).build()).execute().use{r->
                require(r.isSuccessful)
                val source= requireNotNull(r.body).source()
                require(!source.request(4097))
                val candidate=JsonParser.parseString(source.readUtf8()).asJsonObject["url"].asString
                url=trafficOrigin912(candidate)
                until=now+900000
            }
        }
        return url.ifBlank{error("Traffic service unavailable")}
    }
    suspend fun registration911(code:String?):String=withContext(Dispatchers.IO){
        val path=if(code==null)"/v1/registration" else "/v1/activate"
        val base=server()
        val builder=registrationRequest912(base,code)
        Identity909.sign(builder,path,code)
        // Free-tier cold starts may take longer than the configuration fetch.
        val auth=http.newBuilder().callTimeout(90,TimeUnit.SECONDS).build()
        auth.newCall(builder.build()).execute().use{r->
            when(r.code){
                204->requireNotNull(r.header("X-Registration")).also{require(it=="legacy" || it.toLongOrNull()!=null)}
                403->"required".also{require(r.header("X-Registration")==it)}
                410->"revoked".also{require(r.header("X-Registration")==it)}
                422->"invalid"
                else->error("Service unavailable")
            }
        }
    }
    suspend fun <T> fetch(feed:String,old:Snapshot909<T>?,parse:(com.google.gson.JsonArray)->T):Snapshot909<T> =
        withContext(Dispatchers.IO) {
            val path="/v1/$feed"
            val builder=Request.Builder().url(server()+path)
            Identity909.sign(builder,path)
            if(old!=null) builder.header("If-None-Match",old.etag)
            http.newCall(builder.build()).execute().use{r->
                val stamp=r.header("X-Accessed")!!.toLong()
                val count=r.header("X-Records")!!.toInt()
                val tag=r.header("ETag")!!
                require(stamp>0 && stamp<=System.currentTimeMillis()+5000 && stamp>=(old?.time?:0L))
                if(r.code==304 && old!=null && old.etag==tag && old.count==count)return@withContext old.copy(time=stamp)
                require(r.code==200 && count in 0..300000)
                val source=r.body!!.source()
                require(!source.request(24000001))
                val rows=JsonParser.parseString(source.readUtf8()).asJsonArray
                require(rows.size()==count && (feed=="incidents" || count>0))
                Snapshot909(parse(rows),stamp,tag,count)
            }
        }
    suspend fun image(address:String):Bitmap=withContext(Dispatchers.IO){
        val url=address.toHttpUrl()
        require(url.isHttps && url.port==443 && (url.host.endsWith(".gov.sg") ||
            url.host.matches(Regex("""dm-traffic-camera-itsc\.s3([.-]ap-southeast-1)?\.amazonaws\.com"""))))
        http.newCall(Request.Builder().url(url).build()).execute().use{r->
            require(r.isSuccessful)
            val source=r.body!!.source()
            require(!source.request(3000001))
            val raw=source.readByteArray()
            val info=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeByteArray(raw,0,raw.size,info)
            require(info.outWidth in 1..4096 && info.outHeight in 1..3072)
            requireNotNull(BitmapFactory.decodeByteArray(raw,0,raw.size))
        }
    }
}

private fun com.google.gson.JsonArray.point909(i:Int)=GpsPoint(get(i).asDouble,get(i+1).asDouble).also{
    require(it.lat in 1.1..1.6 && it.lon in 103.5..104.3)
}
internal fun parseSpeeds909(rows:com.google.gson.JsonArray)=Network909(rows.map{item->
    val r=item.asJsonArray
    Link909(r[0].asString,r[1].asString,r[2].asInt,r[3].asInt,r[4].asDouble,r[5].asDouble,r.point909(6),r.point909(8))
})
internal fun parseSites909(rows:com.google.gson.JsonArray,camera:Boolean)=rows.map{item->
    val r=item.asJsonArray
    if(camera)Site909(r[0].asString,"Traffic camera",r.point909(1),"",r[3].asString)
    else Site909(r[0].asString,r[1].asString,r.point909(2),r[4].asString)
}

internal class Feed909<T>(private val key:String,val interval:Long,private val parser:(com.google.gson.JsonArray)->T) {
    var snapshot by mutableStateOf<Snapshot909<T>?>(null)
        private set
    val time get()=snapshot?.time?:0L
    val data get()=snapshot?.data
    private var failed by mutableStateOf(false)
    private var next=0L
    private var retry=15000L
    var busy by mutableStateOf(false)
        private set
    fun valid(now:Long)=!failed && fresh909(time,now,interval)
    suspend fun refresh(client:TrafficClient909) {
        if(busy || System.currentTimeMillis()<next)return
        busy=true
        try {
            val value=client.fetch(key,snapshot,parser)
            if(value.time>0 && value.time>=time)snapshot=value
            require(fresh909(value.time,System.currentTimeMillis(),interval))
            failed=false
            retry=15000L
            next=time+interval
        } catch(e:CancellationException){throw e}
        catch(e:Exception) {
            android.util.Log.w("Traffic909", "Refresh failed: $key (${e.javaClass.simpleName})")
            failed=true
            next=System.currentTimeMillis()+retry
            retry=(retry*2).coerceAtMost(interval)
        } finally { busy=false }
    }
}
internal class LiveTraffic909(context:Context) {
    private val connection=context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    var connected by mutableStateOf(false)
        private set
    fun updateConnection(){
        connected=runCatching {
            connection?.getNetworkCapabilities(connection.activeNetwork)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true
        }.getOrDefault(false)
    }
    private val prefs=context.getSharedPreferences("traffic909",Context.MODE_PRIVATE)
    private val testing=runnerPaymentTesting(context.packageName)
    var enabled by mutableStateOf(!testing&&prefs.getBoolean("enabled",true))
        private set
    var showCameras by mutableStateOf(false)
    val client=TrafficClient909(productionAllowed=!testing)
    val speeds=Feed909("speeds",300000L,::parseSpeeds909)
    val incidents=Feed909("incidents",120000L){parseSites909(it,false)}
    val cameras=Feed909("cameras",60000L){parseSites909(it,true)}
    var layerError by mutableStateOf(false)
    var selected by mutableStateOf<String?>(null)
    var outside by mutableStateOf(false)
    var covered by mutableStateOf(false)
    var now by mutableLongStateOf(System.currentTimeMillis())
    var fixAvailable by mutableStateOf(false)
    var impact by mutableStateOf<Impact909?>(null)
    var warning by mutableStateOf<String?>(null)
    val blocked get()=enabled && !outside && impact?.blocked==true
    var device by mutableStateOf("")
    val registration=Registration911(prefs,client).apply{if(testing){state="testing";message="Production registration and live traffic disabled in B922 TESTING only."}}
    val visible get()=registration.state !in listOf("required","revoked") && enabled && !outside && fixAvailable
    val ready get()=visible && connected && covered && speeds.valid(now) && incidents.valid(now)
    val displayNetwork get()=if(visible && fresh909(speeds.time,now,900000)) speeds.data else null
    val sites get()=if(!visible)emptyList() else
        (if(fresh909(incidents.time,now,900000))incidents.data.orEmpty() else emptyList())+
        (if(showCameras && fresh909(cameras.time,now,900000))cameras.data.orEmpty() else emptyList())
    fun setLive(on:Boolean){
        if(testing)return
        enabled=on
        prefs.edit().putBoolean("enabled",on).apply()
        if(!on){selected=null;showCameras=false;impact=null;warning=null;covered=false}
    }
    suspend fun deviceId()=withContext(Dispatchers.IO) { runCatching{Identity909.fingerprint()}.getOrDefault("") }
    suspend fun follow(active:()->Boolean)=coroutineScope {
        launch{
            device=deviceId()
            while(isActive){
                if(device.isNotBlank() && connected && enabled && active())registration.check(device)
                delay(1000)
            }
        }
        launch{while(isActive){if(connected && visible && active())speeds.refresh(client); delay(1000)}}
        launch{while(isActive){if(connected && visible && active())incidents.refresh(client); delay(1000)}}
    }
}
