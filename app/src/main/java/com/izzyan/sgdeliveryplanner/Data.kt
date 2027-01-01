package com.izzyan.sgdeliveryplanner

import android.content.Context
import androidx.room.*
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.HttpException
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Url
import java.util.concurrent.TimeUnit
import java.time.LocalDateTime

private inline fun checkPlanning(condition: Boolean, message: () -> String) {
 if (!condition) throw PlannerError(message())
}

@Entity(tableName="places") data class CachedPlace(@PrimaryKey val postal: String, val json: String, val saved: Long)
@Entity(tableName="routes") data class SavedRoute(@PrimaryKey val id: String, val json: String, val created: String)
@Entity(tableName="legs") data class CachedLeg(@PrimaryKey val key: String, val json: String, val saved: Long)
@Dao interface PlannerDao {
 @Query("SELECT * FROM places WHERE postal=:postal") suspend fun place(postal:String): CachedPlace?
 @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun place(p:CachedPlace)
 @Query("SELECT * FROM legs WHERE `key`=:key") suspend fun leg(key:String): CachedLeg?
 @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun leg(l:CachedLeg)
 @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun save(r:SavedRoute)
 @Query("SELECT * FROM routes ORDER BY created DESC") fun history(): Flow<List<SavedRoute>>
 @Query("SELECT * FROM routes ORDER BY created DESC") suspend fun allHistoryForBackup(): List<SavedRoute>
 /** Blocking restore entry points: HistoryBackup calls these only on Dispatchers.IO. */
 @Insert(onConflict=OnConflictStrategy.IGNORE) fun insertRestoredRoutes(rows: List<SavedRoute>): List<Long>
 @Transaction
 fun restoreRoutesWithMetadata(rows: List<SavedRoute>, saveMetadata: () -> Unit): List<Long> {
  val inserted=insertRestoredRoutes(rows)
  saveMetadata() // An exception rolls back every inserted route.
  return inserted
 }
 @Transaction
 suspend fun savePreservingSellerPayment(plan:Plan):Plan {
  val saved=route(plan.id)?.let{PlanJson.decode(it.json)}
  val merged=mergeSellerPayments(plan,saved)
  save(SavedRoute(merged.id,PlanJson.encode(merged),merged.created));return merged
 }
 @Transaction
 suspend fun applyPaymentPacket(id:String,workspace:String,raw:ByteArray):Boolean{
  val saved=route(id)?:return false
  val old=PlanJson.decode(saved.json);val updated=applySellerPayment(old,workspace,readSellerPayment(raw))
  if(updated!=old)save(SavedRoute(updated.id,PlanJson.encode(updated),updated.created))
  return true
 }
 @Query("DELETE FROM routes WHERE id IN (:ids)") suspend fun deleteRoutes(ids:List<String>)
 @Query("SELECT * FROM routes WHERE id=:id") suspend fun route(id:String): SavedRoute?
}
@Database(entities=[CachedPlace::class,SavedRoute::class,CachedLeg::class],version=1,exportSchema=false)
abstract class PlannerDb: RoomDatabase() { abstract fun dao(): PlannerDao }
interface Api {
 @GET suspend fun get(@Url url:String): JsonObject
}
fun createRoutingApi(baseUrl:String="https://router.project-osrm.org/"): Api =
 Retrofit.Builder().baseUrl(baseUrl).client(
  OkHttpClient.Builder().connectTimeout(15,TimeUnit.SECONDS).readTimeout(45,TimeUnit.SECONDS).build()
 ).addConverterFactory(GsonConverterFactory.create()).build().create(Api::class.java)

/** Postal lookup errors with precise affected postals, not guesses from message text. */
data class PostalLookupFailure(val postalCode: String, val reason: String)
class PostalResolutionException(val failures: List<PostalLookupFailure>) : PlannerError(
    "Could not find ${failures.size} postal code(s) in the saved Singapore index. Review the affected orders or choose their locations on the map."
)

// WorkManager and the foreground ViewModel run in the app's default process.
// Share one Room open-helper and invalidation tracker for that process.  Separate
// repositories still isolate their other state, but a worker's committed write must
// invalidate the active route's Flow immediately without a binder rendezvous.
private object PlannerDatabases {
 private val instances=java.util.WeakHashMap<Context,PlannerDb>()
 @Synchronized fun forContext(context:Context):PlannerDb{
  val app=context.applicationContext
  return instances.getOrPut(app){Room.databaseBuilder(app,PlannerDb::class.java,"planner.db").build()}
 }
}
class Repository(context:Context) {
 private val gson=Gson()
 val dao=PlannerDatabases.forContext(context).dao()
 private val api=createRoutingApi()
 private val offlinePostals=OfflinePostalIndex(context)
 private val offlineApp = context.applicationContext

 /** Plan only with the installed on-device directed Singapore road graph. */
 suspend fun planOffline(
  codes: List<String>, start: LocalDateTime, service: Int, mode: String,
  location: StartLocation, orders: List<CustomerOrder>,
  endSelection: EndLocationSelection, progress: (String) -> Unit
 ): Plan {
  val file = OfflineMapPackageManager(offlineApp).graphFile()
   ?: throw PlannerError("Offline Singapore road package is not installed. Open Settings to download it while online.")
  return withContext(Dispatchers.IO) {
   OfflineRoadGraph.open(file).use { graph ->
    val planned = OfflineRoutePlanner(graph, this@Repository::resolve).plan(
     codes, start, service, mode, location, orders, endSelection, progress
    )
    save(planned)
    planned
   }
  }
 }

 suspend fun save(plan:Plan):Plan = dao.savePreservingSellerPayment(plan)
 fun decode(r:SavedRoute): Plan = PlanJson.decode(r.json)
 suspend fun resolve(postal:String):Place {
  val indexed=offlinePostals.find(postal)
  if(indexed!=null) {
   dao.place(CachedPlace(postal,gson.toJson(indexed),System.currentTimeMillis()))
   return indexed
  }
  // A previously confirmed coordinate is still useful if the public source is incomplete.
  val cached=dao.place(postal)?.let { runCatching { gson.fromJson(it.json,Place::class.java) }.getOrNull() }
  if(cached!=null && cached.postal==postal && cached.lat in 1.1..1.6 && cached.lon in 103.5..104.1) return cached
  throw PlannerError("Postal code $postal is not in the saved Singapore index. Check this code or choose its location on the map.")
 }
 suspend fun plan(codes:List<String>,start:LocalDateTime,service:Int,mode:String,endpoint:String,location:StartLocation=woodlandsStartLocation,orders:List<CustomerOrder> = emptyList(),endSelection:EndLocationSelection = EndLocationSelection(false, null),progress:(String)->Unit):Plan = coroutineScope {
  checkPlanning(codes.size in 1..50) { "Plan 1–50 unique stops per route. Split larger lists into separate routes." }
  checkPlanning(endpoint.startsWith("https://")) { "The routing server address must start with https://. Update it in Settings." }
  checkPlanning(location.isValid()) { "Choose a valid start location before planning." }
  checkPlanning(endSelection.isValid()) { "Choose a valid end location before planning." }
  val resolved=codes.mapIndexed { index, code ->
   progress("Checking postal code ${index+1} of ${codes.size}…")
   try { Result.success(resolve(code)) }
   catch(e:CancellationException){throw e}
   catch(e:Exception){ Result.failure<Place>(PlannerError(englishError(e, "Could not find the address. Check the postal code and try again."), e)) }
  }
  val failures=resolved.mapIndexedNotNull { index, result ->
   result.exceptionOrNull()?.let { PostalLookupFailure(codes[index],
    englishError(it, "Could not check this postal code. Please try again.")) }
  }
  if (failures.isNotEmpty()) throw PostalResolutionException(failures)
  progress("Finding road distances and driving times…")
  val destination = if (endSelection.useLastDelivery) null else (endSelection.location ?: location).asPlace()
  val sameAsStart = destination != null && destination.lat == location.latitude && destination.lon == location.longitude
  val customEnd = destination?.takeUnless { sameAsStart }
  val places = listOf(location.asPlace()) + resolved.map { it.getOrThrow() } + listOfNotNull(customEnd)
  val endIndex: Int? = if (endSelection.useLastDelivery) null else if (customEnd == null) 0 else places.lastIndex
  val coordinates=places.joinToString(";") { "${it.lon},${it.lat}" }
  val root=endpoint.trimEnd('/')
  val n=places.size
  val cached=Array(n) { arrayOfNulls<Leg>(n) }
  var complete=true
  for(i in 0 until n) for(j in 0 until n) {
   if(i==j) { cached[i][j]=Leg(0.0,0.0,0.0); continue }
   val record=dao.leg(roadCacheKey(root,places[i],places[j]))
   if(record!=null && System.currentTimeMillis()-record.saved<7L*86400000) cached[i][j]=gson.fromJson(record.json,Leg::class.java) else complete=false
  }
  val meters:Array<DoubleArray>
  val seconds:Array<DoubleArray>
  if(complete) {
   meters=Array(n) { i -> DoubleArray(n) { j -> cached[i][j]!!.km*1000 } }
   seconds=Array(n) { i -> DoubleArray(n) { j -> cached[i][j]!!.baseSeconds } }
  } else {
   val table=try {
     api.get("$root/table/v1/driving/$coordinates?annotations=distance,duration")
    } catch(e:HttpException) {
     if(e.code()==400) {
       val problem = routingHttpFailure(e, places, "distance table")
       progress("Checking which postal code blocks road routing…")
       throw isolateNoRouteIfNeeded(problem, api, root, places + places.first())
     } else throw e
    }
   if(table.get("code")?.asString != "Ok") {
      val problem = routingProblem(table, places, "distance table")
      progress("Checking which postal code blocks road routing…")
      throw isolateNoRouteIfNeeded(problem, api, root, places + places.first())
    }
   fun matrix(name:String):Array<DoubleArray> = Array(n) { i -> DoubleArray(n) { j ->
    val cell=table.getAsJsonArray(name)[i].asJsonArray[j]
    if(cell.isJsonNull) throw noDrivingConnection(places[i],i,places[j],j)
    cell.asDouble.also { checkPlanning(it.isFinite() && it>=0) { "The routing service returned invalid travel information. Please try again." } }
   } }
   meters=matrix("distances"); seconds=matrix("durations")
   for(i in 0 until n) for(j in 0 until n) if(i!=j) dao.leg(CachedLeg(roadCacheKey(root,places[i],places[j]),gson.toJson(Leg(meters[i][j]/1000,seconds[i][j],0.0)),System.currentTimeMillis()))
  }
  val costs=Array(n) { i -> DoubleArray(n) { j -> seconds[i][j]+trafficBuffer(meters[i][j]/1000,seconds[i][j],mode)+meters[i][j]/1000*15 } }
  progress("Improving the delivery order…")
  val order=withContext(Dispatchers.Default) { Optimizer.optimize(costs, endIndex) }
  val path = listOf(0) + order + listOfNotNull(endIndex)
  val actualLegs=path.zipWithNext().map { (a,b) ->
   val key=roadCacheKey(root,places[a],places[b])
   val leg=Leg(meters[a][b]/1000,seconds[a][b],trafficBuffer(meters[a][b]/1000,seconds[a][b],mode))
   dao.leg(CachedLeg(key,gson.toJson(leg),System.currentTimeMillis())); leg
  }
  val legs = if (endSelection.useLastDelivery) actualLegs + Leg(0.0, 0.0, 0.0) else actualLegs
  progress("Loading the route map…")
  val routePlaces=path.map { places[it] }
   val route=try {
    api.get("$root/route/v1/driving/${path.joinToString(";") { "${places[it].lon},${places[it].lat}" }}?overview=full&geometries=geojson&steps=false")
   } catch(e:HttpException) {
    if(e.code()==400) {
       val problem = routingHttpFailure(e, routePlaces, "route map")
       progress("Checking which postal code blocks road routing…")
       throw isolateNoRouteIfNeeded(problem, api, root, routePlaces)
     } else throw e
   }
  if(route.get("code")?.asString != "Ok") {
     val problem = routingProblem(route, routePlaces, "route map")
     progress("Checking which postal code blocks road routing…")
     throw isolateNoRouteIfNeeded(problem, api, root, routePlaces)
   }
  val geometry=route.getAsJsonArray("routes")[0].asJsonObject.getAsJsonObject("geometry").getAsJsonArray("coordinates").map { listOf(it.asJsonArray[0].asDouble,it.asJsonArray[1].asDouble) }
  val scheduled = schedule(order.map { places[it] },legs,start,service,mode,geometry,location,
      endLocation = if (endSelection.useLastDelivery) null else endSelection.location,
      endAtLastDelivery = endSelection.useLastDelivery)
  (if (orders.isEmpty()) scheduled else expandCustomerOrders(scheduled, orders)).also { save(it) }
 }
}
