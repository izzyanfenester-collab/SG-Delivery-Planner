package com.izzyan.sgdeliveryplanner

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class PlannerViewModel @JvmOverloads constructor(app: Application, private val exchangeRateProvider: ExchangeRateProvider = OnlineExchangeRateProvider()) : AndroidViewModel(app) {
    val repo = Repository(app)
    internal val liveService=RunnerLiveService(app,repo)
    internal var livePaired by mutableStateOf(false)
        private set
    internal var liveStatus by mutableStateOf("Not paired")
        private set
    internal var liveBusy by mutableStateOf(false)
        private set
    private var livePollJob:kotlinx.coroutines.Job?=null
    private var liveFailureCount=0
    private var liveRetryAt=0L
    private fun startLivePolling(){
        if(livePollJob?.isActive==true)return
        livePollJob=viewModelScope.launch{while(livePaired){syncLive();kotlinx.coroutines.delay(if(activeRoute!=null)25_000L else 60_000L)}}
    }
    internal fun pairLive(code:String){
        if(liveBusy)return
        liveBusy=true
        viewModelScope.launch{
            try{liveService.pair(code);livePaired=true;liveStatus="Paired with seller"}
            catch(e:CancellationException){throw e}
            catch(e:Exception){liveStatus="Pairing failed: "+(e.message?:"Try again")}
            finally{liveBusy=false}
            if(livePaired)startLivePolling()
        }
    }
    internal fun unpairLive(){
        if(liveBusy||!livePaired)return
        liveBusy=true
        viewModelScope.launch{
            try{
                liveService.unpair();livePaired=false;livePollJob?.cancel();livePollJob=null
                liveRetryAt=0L;liveFailureCount=0;liveStatus=liveService.stateNotice()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){liveStatus="Unpair not completed: "+(e.message?:"Retry when online")}
            finally{liveBusy=false}
        }
    }
    internal fun syncLive(){
        if(liveBusy||!livePaired||android.os.SystemClock.elapsedRealtime()<liveRetryAt)return
        liveBusy=true
        viewModelScope.launch{
            try{
                val ids=liveService.sync();liveFailureCount=0;liveRetryAt=0L
                if(ids.isNotEmpty())notice="New seller route received · exact AWB sequence"
                // A background worker may have persisted this route before the app opens.
                // Never displace another active delivery or interrupt a report.
                if(activeRoute==null&&!busy&&screen=="Home"){
                    val selected=ids.firstOrNull()?:liveService.receivedUnstarted().firstOrNull()
                    val saved=selected?.let{repo.dao.route(it)}?.let(repo::decode)
                    if(saved!=null&&activeDeliveryPlan(saved)!=null){
                        check(prefs.edit().putString("active",saved.id).commit())
                        route=saved;screen="Route"
                        notice="Seller route ready · exact AWB sequence"
                    }
                }
            }catch(e:CancellationException){throw e}
            catch(_:Exception){liveFailureCount=(liveFailureCount+1).coerceAtMost(5);liveRetryAt=android.os.SystemClock.elapsedRealtime()+30_000L*(1L shl liveFailureCount) /* Durable progress remains for retry. */}
            finally{
                // The DB is authoritative, including after a background worker finishes
                // immediately before this foreground refresh or after process restoration.
                runCatching { refreshDisplayedSellerPayment() }
                liveStatus=liveService.stateNotice();liveBusy=false
            }
        }
    }
    private suspend fun refreshDisplayedSellerPayment(){
        val active=route?.takeIf{it.sellerBatchId!=null}?.id
        val preview=reportPreview?.takeIf{it.sellerBatchId!=null}?.id
        for(id in listOfNotNull(active,preview).distinct()){
            val saved=repo.dao.route(id)?.let(repo::decode)?:continue
            route?.takeIf{it.id==id}?.let{current->route=mergeSellerPayments(current,saved,freeze=false)}
            reportPreview?.takeIf{it.id==id}?.let{current->reportPreview=mergeSellerPayments(current,saved,freeze=false)}
        }
    }
    private fun wakeLive(){if(livePaired)runCatching{enqueueRunnerLive(getApplication())};if(livePaired)syncLive()}
    private val offlineMaps = OfflineMapPackageManager(app)
    internal var offlineMapStatus by mutableStateOf(offlineMaps.status())
        private set
    var offlineMapBusy by mutableStateOf(false)
        private set
    var offlineMapProgress by mutableStateOf("")
        private set

    fun downloadOrUpdateOfflineMaps() {
        if (offlineMapBusy) return
        offlineMapBusy = true
        offlineMapProgress = "Checking Singapore road package…"
        viewModelScope.launch {
            try {
                val changed = offlineMaps.checkAndUpdate { offlineMapProgress = it }
                offlineMapStatus = offlineMaps.status()
                offlineMapProgress = if (changed) "Singapore offline roads installed." else "Offline Singapore roads already up to date."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                offlineMapStatus = offlineMaps.status()
                offlineMapProgress = "Map update failed: " + (e.message ?: "Try again when online.")
            } finally {
                offlineMapBusy = false
            }
        }
    }

    private val prefs = app.getSharedPreferences("settings", 0)
    private val locationSettings = StartLocationSettings(app)
    internal val navigationPreferences = NavigationPreferences(app)
    internal val whatsappPreferences = WhatsAppPreferences(app)
    var deliveryReportOrderId by mutableStateOf<String?>(null)
    private val navigation = ScreenHistory()
    private var currentScreen by mutableStateOf("Home")
    private val singapore = ZoneId.of("Asia/Singapore")
    var draftOrders by mutableStateOf<List<CustomerOrder>>(runCatching {
        com.google.gson.Gson().fromJson(prefs.getString("draftCustomerOrders", "[]"), Array<CustomerOrder>::class.java).toList()
    }.getOrDefault(emptyList())); private set
    var proofRequest by mutableStateOf<ProofRequest?>(null)
    var importOrdersDialog by mutableStateOf(false)
    var failedRoutePostalChecks by mutableStateOf<List<PostalLookupFailure>>(emptyList())
        private set
    var reviewFailedRoutePostals by mutableStateOf(false)

    fun updatePostalInput(value: String) {
        if (busy) return
        input = value
        failedRoutePostalChecks = emptyList()
        reviewFailedRoutePostals = false
        persist()
    }

    fun correctFailedRoutePostalOrder(orderId: String, editedText: String): String? {
        if (busy) return "Wait until route checking has finished."
        val result = correctRoutePostalOrder(planningOrders(), orderId, editedText)
        val orders = result.updatedOrders ?: return result.error ?: "Could not update this order."
        draftOrders = orders
        input = orders.joinToString("\n") { it.postalCode }
        val remainingPostals = orders.map { it.postalCode }.toSet()
        failedRoutePostalChecks = failedRoutePostalChecks.filter { it.postalCode in remainingPostals }
        persist()
        notice = "Updated ${result.changedOrder?.customerName?.takeIf { it.isNotBlank() } ?: "order"}: ${result.changedOrder?.postalCode}. Retry Optimize Route to verify every postal code."
        message = ""
        return null
    }


    internal fun ordersBeforeImport(): List<CustomerOrder> =
        if (parseInput(input).invalid.isEmpty()) planningOrders() else emptyList()
    fun importOrders(orders: List<CustomerOrder>, failed: Int = 0) {
        if (busy) return
        val existing=ordersBeforeImport()
        if (existing.size + orders.size > 50) { message = "Routes support at most 50 deliveries. Select fewer orders."; return }
        // Raw chat and invalid manual tokens can never leak through the import path.
        draftOrders = existing + orders
        input = draftOrders.joinToString("\n") { it.postalCode }
        failedRoutePostalChecks = emptyList(); reviewFailedRoutePostals = false
        persist(); importOrdersDialog = false; message = ""
        notice = "${orders.size} orders imported.\nDuplicate postals preserved.\n$failed ${if(failed==1) "order" else "orders"} failed."
    }
    fun clearPostalCodes() { input = ""; draftOrders = emptyList(); failedRoutePostalChecks = emptyList(); reviewFailedRoutePostals = false; persist() }
    internal fun planningOrders(): List<CustomerOrder> {
        if (draftOrders.isEmpty()) return parseInput(input).valid.map { CustomerOrder(postalCode = it) }
        val queues = draftOrders.groupBy { it.postalCode }.mapValues { it.value.toMutableList() }
        return input.trim().split(Regex("[\\s,;]+")).filter { it.matches(Regex("[0-9]{6}")) }.map { code ->
            val queue = queues[code]
            if (queue.isNullOrEmpty()) CustomerOrder(postalCode = code) else queue.removeAt(0)
        }
    }
    fun saveProof(request: ProofRequest, uri: android.net.Uri, captureFile: java.io.File? = null) {
        if (busy) { captureFile?.delete(); return }
        busy = true
        viewModelScope.launch {
            val store = OrderProofStore(getApplication())
            var newId: String? = null
            try {
                withContext(Dispatchers.IO) { newId = store.import(uri, request.kind) }
                val current = route?.takeIf { it.id == request.routeId } ?: error("Route changed. Open the correct order and try again.")
                val old = current.stops.single { it.orderId == request.orderId }.order
                val updated = updateOrderProof(current,request.orderId,request.kind,requireNotNull(newId),LocalDateTime.now(singapore).toString())
                route = mergeSellerPayments(repo.save(updated),route,freeze=false); wakeLive()
                newId = null
                val oldId = if (request.kind == ProofKind.PAYMENT) old?.paymentProofFileId else old?.proofFileId
                if (updated.stops.none { it.order?.paymentProofFileId == oldId || it.order?.proofFileId == oldId }) {
                    withContext(Dispatchers.IO) { store.delete(oldId) }
                }
                newId = null; notice = "Proof saved."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = englishError(e,"Proof could not be saved. Your existing proof is retained.") }
            finally { newId?.let { store.delete(it) }; captureFile?.delete(); busy = false }
        }
    }
    var input by mutableStateOf(prefs.getString("input", "")!!)
    var screen: String
        get() = currentScreen
        set(value) { navigation.navigate(value); currentScreen = navigation.current }
    val canGoBack: Boolean get() { currentScreen; return navigation.canGoBack }
    var selectedStartLocation by mutableStateOf(locationSettings.selected())
        private set
    var selectedEndLocation by mutableStateOf(locationSettings.selectedEnd())
        private set
    var locationPickerTarget by mutableStateOf("START")
        private set
    var savedHome by mutableStateOf(locationSettings.home())
        private set
    // Keep the last route snapshot for Summary/report/proof actions. Active
    // Route and Delivery must use activeRoute, not this report snapshot.
    var route by mutableStateOf<Plan?>(null)
    internal val activeRoute: Plan? get() = activeDeliveryPlan(route)

    private fun clearCompletedSelection(plan: Plan) {
        if (activeDeliveryPlan(plan) == null && prefs.getString("active", null) == plan.id)
            prefs.edit().remove("active").apply()
    }
    var reportPreview by mutableStateOf<Plan?>(null)
        private set
    var busy by mutableStateOf(false)
    var message by mutableStateOf("")
    var notice by mutableStateOf("")
    var service by mutableStateOf(prefs.getInt("service", 8))
    var startMinute by mutableStateOf(prefs.getInt("start", 600))
    var deliveryDate by mutableStateOf(
        runCatching { LocalDate.parse(prefs.getString("deliveryDate", null)) }.getOrNull() ?: LocalDate.now(singapore)
    )
        private set

    fun selectDeliveryDate(date: LocalDate) {
        if (busy) return
        deliveryDate = date
        persist()
    }

    fun scheduledStart(): LocalDateTime = deliveryDate.atStartOfDay().plusMinutes(startMinute.toLong())
    var traffic by mutableStateOf(prefs.getString("traffic", "Normal")!!)
    // Previous Light/System choices are ignored; the app now runs exclusively in Dark mode.
    var theme by mutableStateOf("Dark")
    var endpoint by mutableStateOf(prefs.getString("endpoint", "https://router.project-osrm.org")!!)
    var latestExchangeRate by mutableStateOf(normalizedExchangeRate(prefs.getString("exchangeRate", "3.60")!!) ?: "3.60")
        private set
    var rateBusy by mutableStateOf(false)
        private set
    var rateNotice by mutableStateOf("")
        private set
    val history = repo.dao.history()
    private val paymentLedger = PaymentLedger(app)
    var paymentRecords by mutableStateOf(paymentLedger.read())
        private set
    var backupNotice by mutableStateOf("")

    fun exportHistory(destination: android.net.Uri) {
        if (busy) return
        busy = true
        backupNotice = "Preparing private backup..."
        viewModelScope.launch {
            try {
                val result = HistoryBackup(getApplication(), repo.dao).export(destination)
                backupNotice = "Backup saved: "+result.routes+" routes, "+result.photos+" proof photos, "+
                    result.payments+" payment records."+
                    (if(result.missing>0) " Warning: "+result.missing+" older proof photos are missing." else "")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { backupNotice = "Backup failed: "+(e.message ?: "Could not save ZIP.") }
            finally { busy = false }
        }
    }

    fun restoreHistory(source: android.net.Uri) {
        if (busy) return
        busy = true
        backupNotice = "Checking and restoring backup..."
        viewModelScope.launch {
            try {
                val result = HistoryBackup(getApplication(), repo.dao).restore(source)
                savedHome = locationSettings.home()
                // Payments were written by the restore service; refresh observable Compose state.
                paymentRecords = paymentLedger.read()
                backupNotice = "Restore complete: "+result.restored+" new routes, "+
                    result.skipped+" existing routes unchanged, "+result.photos+" proof photos, "+
                    result.payments+" payment records added."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { backupNotice = "Restore failed: "+(e.message ?: "Invalid backup.") }
            finally { busy = false }
        }
    }

    fun refreshExchangeRate() {
        if (rateBusy) return
        rateBusy = true
        rateNotice = "Updating SGD → MYR rate…"
        viewModelScope.launch {
            try {
                latestExchangeRate = requireNotNull(normalizedExchangeRate(exchangeRateProvider.finalSgdMyrRate()))
                prefs.edit().putString("exchangeRate", latestExchangeRate).apply()
                rateNotice = ""
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { rateNotice = "Online rate unavailable. Your saved/manual rate is still available." }
            finally { rateBusy = false }
        }
    }

    fun deleteHistory(ids: Set<String>) {
        if (busy || ids.isEmpty()) return
        busy = true
        viewModelScope.launch {
            try {
                repo.dao.deleteRoutes(ids.toList())
                if (route?.id in ids) { route = null; reportPreview = null }
                if (prefs.getString("active", null) in ids) prefs.edit().remove("active").apply()
                notice = "Selected history deleted."
                message = ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = englishError(e, "Could not delete selected history. Please try again.") }
            finally { busy = false }
        }
    }

    init {
        // Room invalidation covers the background worker as well as foreground polling.
        viewModelScope.launch {
            // A normal independently optimized route has no cloud payment overlay.
            // Avoid activating the database invalidation service until a seller route
            // or seller report is actually selected, and unsubscribe when leaving it.
            snapshotFlow{
                route?.takeIf{it.sellerBatchId!=null}?.id to reportPreview?.takeIf{it.sellerBatchId!=null}?.id
            }.collectLatest{(active,preview)->
                if(active!=null||preview!=null)history.collect { records ->
                    route?.takeIf{it.id==active}?.let { current ->
                        records.firstOrNull{it.id==current.id}?.let { record ->
                            val merged=mergeSellerPayments(current,repo.decode(record),freeze=false)
                            if(merged!=current)route=merged
                        }
                    }
                    reportPreview?.takeIf{it.id==preview}?.let{current->records.firstOrNull{it.id==current.id}?.let{record->
                        val merged=mergeSellerPayments(current,repo.decode(record),freeze=false)
                        if(merged!=current)reportPreview=merged
                    }}
                }
            }
        }
        viewModelScope.launch {
            livePaired=liveService.paired();liveStatus=liveService.stateNotice()
            if(livePaired){runCatching{scheduleRunnerLive(getApplication())};startLivePolling()}
        }
        viewModelScope.launch {
            val active = prefs.getString("active", null)
            if (active != null) busy = true
            try {
                active?.let { id ->
                    repo.dao.route(id)?.let { saved ->
                        val restored = repo.decode(saved)
                        if (activeDeliveryPlan(restored) == null) {
                            // Older installs can still have a completed active pointer.
                            // Keep the Room record; never resume that trip at startup.
                            clearCompletedSelection(restored)
                        } else {
                            route = restored
                            screen = if (restored.stops.any { it.reviewedAt != null }) "Delivery" else if(restored.sellerBatchId!=null) "Route" else "Home"
                        }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = englishError(e, "Could not restore your saved route. Try opening it from History.") }
            finally { busy = false }
        }
    }

    /** Append-only payment history: Save records the selected Home date and calculated RM total. */
    fun savePayment(record: PaymentRecord): Boolean {
        if (busy) return false
        return try {
            if (!paymentLedger.append(record)) {
                message = "Could not save your payment. Please try again."
                false
            } else {
                paymentRecords = paymentLedger.read()
                message = ""
                notice = "Payment saved: " + record.date + " · RM " + record.grandTotalPaymentRm
                true
            }
        } catch (e: Exception) {
            message = englishError(e, "Could not save your payment. Please try again.")
            false
        }
    }

    /** Edit a saved payment without touching its neighboring entries or route history. */
    fun revisePayment(index: Int, expected: PaymentRecord, updated: PaymentRecord): Boolean {
        if (busy) return false
        return try {
            if (!paymentLedger.replaceAt(index, expected, updated)) {
                message = "Could not update payment. Please try again."
                false
            } else {
                paymentRecords = paymentLedger.read()
                message = ""
                notice = "Payment updated: " + updated.date + " · RM " + updated.grandTotalPaymentRm
                true
            }
        } catch (e: Exception) {
            message = englishError(e, "Payment update failed. No records were changed.")
            false
        }
    }

    /** UI must request explicit confirmation before invoking this deletion. */
    fun deletePayment(index: Int, expected: PaymentRecord): Boolean {
        if (busy) return false
        return try {
            if (!paymentLedger.deleteAt(index, expected)) {
                message = "Could not delete payment. Please try again."
                false
            } else {
                paymentRecords = paymentLedger.read()
                message = ""
                notice = "Payment removed: " + expected.date
                true
            }
        } catch (e: Exception) {
            message = englishError(e, "Payment deletion failed. No records were changed.")
            false
        }
    }

    fun persist() {
        prefs.edit().apply {
            if (draftOrders.isEmpty()) remove("draftCustomerOrders")
            else putString("draftCustomerOrders",com.google.gson.Gson().toJson(draftOrders))
        }.apply()
        prefs.edit().putInt("service", service).putInt("start", startMinute)
            .putString("traffic", traffic).putString("theme", theme)
            .putString("endpoint", endpoint).putString("input", input)
            .putString("deliveryDate", deliveryDate.toString()).apply()
    }

    fun goBack() {
        if (!busy) currentScreen = navigation.back()
    }

    fun goLocationPicker(target: String = "START") {
        if (!busy) {
            locationPickerTarget = if (target == "END") "END" else "START"
            screen = "LocationPicker"
        }
    }

    fun selectEndLastDelivery() {
        if (busy) return
        try {
            locationSettings.selectEndLastDelivery()
            selectedEndLocation = EndLocationSelection()
            message = ""
        } catch (e: Exception) { message = englishError(e, "Could not save the end location. Please try again.") }
    }

    fun selectEndLocation(location: StartLocation) {
        if (busy) return
        try {
            locationSettings.selectEndLocation(location)
            selectedEndLocation = EndLocationSelection(false, location)
            message = ""
        } catch (e: Exception) { message = englishError(e, "Could not save the end location. Please try again.") }
    }

    fun confirmPickedLocation(location: StartLocation) {
        if (locationPickerTarget == "END") selectEndLocation(location) else selectStartLocation(location)
    }

    fun selectStartLocation(location: StartLocation) {
        if (busy) return
        try {
            locationSettings.select(location)
            selectedStartLocation = location
            message = ""
        } catch (e: Exception) { message = englishError(e, "Could not save the start location. Please try again.") }
    }

    fun saveHome(location: StartLocation) {
        if (busy) return
        try {
            val home = locationSettings.saveHome(location)
            savedHome = home
            message = ""
            notice = "Home saved. Start and End unchanged."
        } catch (e: Exception) { message = englishError(e, "Could not save your Home location. Please try again.") }
    }

    fun useHome() {
        if (busy) return
        val home = savedHome
        if (home == null) message = "No Home location saved. Choose a location on the map, then tap Set Home."
        else selectStartLocation(home)
    }

    fun closeReportPreview() { reportPreview = null }

    internal var sellerPreview by mutableStateOf<SellerImport?>(null)
    fun previewSellerFile(uri: android.net.Uri) {
        if(busy)return
        busy=true;message=""
        viewModelScope.launch {
            try{sellerPreview=withContext(Dispatchers.IO){readSellerFile(getApplication(),uri)}}
            catch(e:CancellationException){throw e}
            catch(e:Exception){message="Invalid seller route: "+(e.message?:"Choose a valid route file.")}
            finally{busy=false}
        }
    }
    internal fun confirmSellerRoute(x:SellerImport) {
        if(busy)return
        busy=true;message="";notice=""
        viewModelScope.launch {
            try {
                val id="seller-"+x.route.batchId
                val exact=repo.dao.allHistoryForBackup().filter{r->val p=repo.decode(r);p.sellerBatchId==x.route.batchId&&p.sellerRouteSha==x.digest}
                require(exact.size<=1){"More than one matching seller route. Open the correct batch in History."}
                val existing=exact.singleOrNull()?:repo.dao.route(id)
                val selected=if(existing!=null){
                    val p=repo.decode(existing)
                    require(p.sellerRouteSha==x.digest){"This batch already exists with a different seller route. Existing progress is protected."}
                    val areas=sellerAreaIndex(getApplication(),p.stops.filter{missingSellerArea(it.place.area)}.map{it.place.postal})
                    val enriched=enrichSellerAreas(p,areas)
                    if(enriched!=p)repo.save(enriched)
                    enriched
                }else{
                    val areas=sellerAreaIndex(getApplication(),x.route.parcels.map{it.postal})
                    val p=createSellerPlan(x,scheduledStart(),service,traffic,latestExchangeRate,areas)
                    repo.save(p);p
                }
                sellerPreview=null
                if(activeDeliveryPlan(selected)==null){reportPreview=selected;screen="Summary";return@launch}
                check(prefs.edit().putString("active",selected.id).commit()){"Could not save active route."}
                route=selected;deliveryReportOrderId=null;reportPreview=null
                screen="Route";notice="Seller route imported. AWB order locked. No optimization performed."
            }catch(e:CancellationException){throw e}
            catch(e:Exception){message=e.message?:"Could not import route."}
            finally{busy=false}
        }
    }

    fun optimize() {
        if (busy) return
        val parsed = parseInput(input)
        if (parsed.invalid.isNotEmpty() || parsed.valid.isEmpty()) {
            message = if (parsed.invalid.isEmpty()) "Enter at least one six-digit Singapore postal code."
                else "Use six digits for each Singapore postal code. Check these entries: ${parsed.invalid.joinToString()}"
            return
        }
        val orders = planningOrders()
        if (orders.size > 50) { message = "Routes support at most 50 deliveries."; return }
        failedRoutePostalChecks = emptyList()
        reviewFailedRoutePostals = false
        val routeStart = scheduledStart()
        persist()
        refreshExchangeRate()
        busy = true
        notice = ""
        viewModelScope.launch {
            try {
                val planned = if (!hasValidatedNetwork(getApplication())) {
                    // Airplane mode: never contact the network; fail clearly if graph absent.
                    repo.planOffline(
                        parsed.valid, routeStart, service, traffic,
                        selectedStartLocation, orders, selectedEndLocation
                    ) { message = it }
                } else {
                    try {
                        repo.plan(
                            parsed.valid, routeStart, service, traffic, endpoint,
                            selectedStartLocation, orders, selectedEndLocation
                        ) { message = it }
                    } catch (failure: Exception) {
                        if (failure is CancellationException) throw failure
                        val transientNetworkFailure =
                            failure is java.io.IOException ||
                                (failure is retrofit2.HttpException && failure.code() >= 500)
                        if (!transientNetworkFailure || offlineMaps.graphFile() == null) throw failure
                        message = "Online routing unavailable. Switching to installed offline Singapore roads…"
                        repo.planOffline(
                            parsed.valid, routeStart, service, traffic,
                            selectedStartLocation, orders, selectedEndLocation
                        ) { message = it }
                    }
                }
                val withRate = planned.copy(exchangeRate = latestExchangeRate)
                repo.save(withRate)
                route = withRate
                prefs.edit().putString("active", planned.id).apply()
                screen = "Route"
                message = ""
            } catch (e: CancellationException) { throw e }
            catch (e: PostalResolutionException) {
                failedRoutePostalChecks = e.failures
                reviewFailedRoutePostals = true
                message = formattedPostalFailures(e.failures) + "\nTap Review Failed Orders to correct or retry."
            }
            catch (e: RoutingPostalException) {
                failedRoutePostalChecks = e.failures
                reviewFailedRoutePostals = true
                message = formattedPostalFailures(e.failures) + "\nAddress lookup succeeded, but these roads could not be matched by the routing server. Tap Review Failed Orders."
            }
            catch (e: Exception) { message = englishError(e, "Could not plan your route. Check your internet connection and postal codes, then try again.") }
            finally { busy = false }
        }
    }

    /** Resume the exact persisted route selected in History.
     *
     * All delivery/proof mutations already save to Room before changing route
     * state, and busy blocks switching during those writes. Never save the
     * previous in-memory snapshot here: doing so could overwrite newer data.
     */
    fun continueSavedRoute(routeId: String, destination: String = "Delivery") {
        if (busy) return
        if (proofRequest != null) {
            message = "Finish or cancel the open proof photo action before switching routes."
            return
        }
        busy = true
        message = ""
        notice = ""
        viewModelScope.launch {
            try {
                val selected = loadPersistedRouteForDelivery(repo.dao, routeId)
                // Commit the active pointer first. If storage rejects the change,
                // leave the old visible route and its active ID untouched.
                check(prefs.edit().putString("active", selected.id).commit()) {
                    "Could not select the saved route. Your current route is unchanged."
                }
                route = selected
                deliveryReportOrderId = null
                reportPreview = null
                screen = if (destination == "Route") "Route" else "Delivery"
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                message = englishError(e,
                    "Could not continue the saved route. Your active delivery was not changed.")
            } finally { busy = false }
        }
    }

    fun open(record: SavedRoute) {
        if (busy) return
        try {
            val selected = repo.decode(record)
            if (activeDeliveryPlan(selected) == null) {
                // Completed History is view-only; never replace another active trip.
                reportPreview = selected
                clearCompletedSelection(selected)
                return
            }
            route = selected
            prefs.edit().putString("active", record.id).apply()
            message = ""
            notice = ""
            screen = "Summary"
        } catch (e: Exception) { message = englishError(e, "Could not open this saved route. Please try another route from History.") }
    }

    fun progress(action: String, holdReason: String? = null, holdNote: String? = null) {
        if (busy) return
        val planned = activeRoute ?: return
        if (planned.current !in planned.stops.indices) { screen = "Summary"; return }
        val actionTime = LocalDateTime.now().toString()
        busy = true
        message = ""
        notice = ""
        viewModelScope.launch {
            try {
                val updated = reviewStop(planned, action, actionTime, holdReason, holdNote)
                // Persist before advancing the visible stop so a failed save does not lose a delivery action.
                route = mergeSellerPayments(repo.save(updated),route,freeze=false)
                wakeLive()
                // Delivery completion and report updates are intentionally silent.
                if (activeDeliveryPlan(updated) == null) {
                    clearCompletedSelection(updated)
                    screen = "Summary"
                }
                if (action == "DELIVERED" || action == "ON_HOLD") deliveryReportOrderId = planned.stops[planned.current].orderId
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = englishError(e, "Could not save your delivery progress. Please try again.") }
            finally { busy = false }
        }
    }

    fun revisit(index: Int) {
        if (busy) return
        val planned = route ?: return
        if (index !in planned.stops.indices) return
        // A completed trip may only be explicitly revisited for an unresolved
        // stop from its final Summary, as supported by the existing workflow.
        if (activeDeliveryPlan(planned) == null &&
            (screen != "Summary" || normalizedStatus(planned.stops[index].status) == "DELIVERED")) return
        busy = true
        viewModelScope.launch {
            try {
                // A delivered card opens for viewing/navigation without invalidating its saved summary.
                val updated = if (normalizedStatus(planned.stops[index].status) == "DELIVERED") {
                    planned.copy(current = index)
                } else {
                    val stops = planned.stops.toMutableList()
                    stops[index] = stops[index].copy(reviewedAt = null)
                    planned.copy(stops = stops, current = index, reviewedFinishedAt = null)
                }
                route = mergeSellerPayments(repo.save(updated),route,freeze=false)
                wakeLive()
                if (activeDeliveryPlan(updated) != null) {
                    prefs.edit().putString("active", updated.id).apply()
                    screen = "Delivery"
                } else {
                    clearCompletedSelection(updated)
                    screen = "Summary"
                }
                message = ""
                notice = ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = englishError(e, "Could not reopen this delivery stop. Please try again.") }
            finally { busy = false }
        }
    }

    suspend fun saveHistoricalSummary(updated: Plan): Boolean {
        return try {
            val existing = repo.dao.route(updated.id) ?: return false
            val decoded = repo.decode(existing)
            if (decoded.id != updated.id || decoded.stops.size != updated.stops.size) return false
            val cash = normalizedCurrency(updated.cashOnHand) ?: return false
            if ((cash.toBigDecimalOrNull()?.signum() ?: -1) < 0) return false
            val taxRm = updated.historicalTaxRm?.let { normalizedCurrency(it) ?: return false }
            if (taxRm != null && (taxRm.toBigDecimalOrNull()?.signum() ?: -1) < 0) return false
            repo.save(decoded.copy(cashOnHand = cash, historicalTaxRm = taxRm, remark = updated.remark.trim().take(1000), summarySavedAt=if(decoded.sellerBatchId!=null) LocalDateTime.now(singapore).toString() else decoded.summarySavedAt));wakeLive()
            true
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
    }

    fun saveSummary(cash: String, tax: String, rate: String = route?.exchangeRate ?: latestExchangeRate, remark: String = route?.remark.orEmpty()) {
        if (busy) return
        val planned = route ?: return
        val normalizedCash = normalizedCurrency(cash)
        val normalizedTax = normalizedCurrency(tax)
        val normalizedRate = normalizedExchangeRate(rate)
        if (normalizedCash == null || normalizedTax == null || normalizedRate == null) {
            message = "Enter cash and tax amounts of zero or more in SGD, with up to two decimal places, and a positive exchange rate up to 100."
            return
        }
        busy = true
        reportPreview = null
        viewModelScope.launch {
            try {
                val updated = planned.copy(cashOnHand = normalizedCash, tax = normalizedTax, historicalTaxRm = null,
                    exchangeRate = normalizedRate, remark = remark.trim().take(1000),
                    summarySavedAt = LocalDateTime.now().toString())
                val saved = repo.save(updated)
                latestExchangeRate = normalizedRate
                prefs.edit().putString("exchangeRate", normalizedRate).apply()
                route = mergeSellerPayments(saved,route,freeze=false)
                wakeLive()
                clearCompletedSelection(saved)
                message = ""
                notice = "Summary saved."
                reportPreview = mergeSellerPayments(saved,route,freeze=false)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = englishError(e, "Could not save your summary. Please try again.") }
            finally { busy = false }
        }
    }
}
