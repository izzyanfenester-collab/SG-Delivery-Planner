package com.izzyan.sgdeliveryplanner

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** Safely export/restore archive using the Android document picker, never broad file permissions. */
@Composable
fun BackupRestoreActions(vm:PlannerViewModel) {
    var restoreConfirmation by remember { mutableStateOf(false) }
    val create=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if(uri!=null) vm.exportHistory(uri)
    }
    val open=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) vm.restoreHistory(uri)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(onClick={create.launch("SG-Delivery-History-"+LocalDate.now()+".zip")},
            enabled=!vm.busy, modifier=Modifier.weight(1f).heightIn(min=48.dp)) { Text("Backup All History") }
        OutlinedButton(onClick={restoreConfirmation=true},enabled=!vm.busy,
            modifier=Modifier.weight(1f).heightIn(min=48.dp)) { Text("Restore Backup") }
    }
    Text("Your backup ZIP includes route history, customer details, proof photos and Payment records. Keep it private; it is not encrypted.",
        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    if(vm.backupNotice.isNotBlank()) Text(vm.backupNotice,style=MaterialTheme.typography.bodyMedium)
    if(restoreConfirmation) AlertDialog(
        onDismissRequest={restoreConfirmation=false},
        title={Text("Restore SG Delivery Backup?")},
        text={Text("Restore routes, proof photos and Payment records from your backup ZIP. Existing routes and payments will be preserved without overwriting them. Older backup ZIPs are also supported.")},
        confirmButton={Button(onClick={
            restoreConfirmation=false
            open.launch(arrayOf("application/zip","application/x-zip-compressed","application/octet-stream"))
        }) { Text("Choose Backup") }},
        dismissButton={TextButton(onClick={restoreConfirmation=false}){Text("Cancel")}}
    )
}

/** Route history is displayed as a read-only snapshot; the active route stays untouched. */
@Composable
fun HistoryViewOnly(plan: Plan, onSaveSummary: suspend (Plan) -> Boolean = { false }, onClose: () -> Unit) {
    var reportIndex by remember(plan.id) { mutableStateOf<Int?>(null) }
    var summaryReport by remember(plan.id) { mutableStateOf(false) }
    HistoryViewV6(
        plan = plan,
        onClose = onClose,
        onReport = { index -> reportIndex = index },
        onSummaryReport = { summaryReport = true }
    )
    reportIndex?.let { index -> HistoryReportImageDialog(plan, index) { reportIndex = null } }
    if (summaryReport) HistoryReportImageDialog(plan, null, onSaveSummary) { summaryReport = false }
}

@Composable
private fun ReadOnlyHistoryProof(id:String?,title:String) {
    val context=LocalContext.current
    var enlarge by remember(id) { mutableStateOf(false) }
    val small by produceState<Bitmap?>(initialValue=null,id) {
        value=withContext(Dispatchers.IO) {
            OrderProofStore(context).file(id)?.let { OrderProofStore(context).decode(it,400) }
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
        Text(title,fontWeight=FontWeight.SemiBold)
        if(id==null) Text("Not uploaded",style=MaterialTheme.typography.bodySmall)
        else if(small==null) Text("Proof photo unavailable",style=MaterialTheme.typography.bodySmall)
        else {
            Image(small!!.asImageBitmap(),title,
                Modifier.fillMaxWidth().height(112.dp).clickable{enlarge=true},
                contentScale=ContentScale.Fit)
            TextButton(onClick={enlarge=true}){Text("View Photo")}
        }
    }
    if(enlarge) {
        val large by produceState<Bitmap?>(null,id) {
            value=withContext(Dispatchers.IO) {
                OrderProofStore(context).file(id)?.let { OrderProofStore(context).decode(it,2048) }
            }
        }
        Dialog(onDismissRequest={enlarge=false},properties=DialogProperties(usePlatformDefaultWidth=false)) {
            Column(Modifier.fillMaxSize().background(SGColors.Background).padding(12.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(title,Modifier.weight(1f),color=PremiumGold)
                    TextButton(onClick={enlarge=false}) {Text("Close")}
                }
                large?.let {Image(it.asImageBitmap(),title,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)}
                    ?: Text("Unable to load image.",color=Color.White)
            }
        }
    }
}

/** Both report previews are regenerated on demand using the saved stop and proof file IDs. */
@Composable
private fun HistoryReportImageDialog(plan:Plan,stopIndex:Int?,onSaveSummary: suspend (Plan) -> Boolean = { false },onClose:()->Unit) {
    val context=LocalContext.current
    var report by remember(plan.id,stopIndex) { mutableStateOf<File?>(null) }
    var bitmap by remember(plan.id,stopIndex) { mutableStateOf<Bitmap?>(null) }
    var error by remember(plan.id,stopIndex) { mutableStateOf(false) }
    var shareFallback by remember(plan.id,stopIndex) { mutableStateOf<WhatsAppImageShareFallbackRequest?>(null) }
    var currentPlan by remember(plan.id,stopIndex) { mutableStateOf(plan) }
    var editing by remember(plan.id,stopIndex) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var date by remember(plan.id) { mutableStateOf(plan.summaryDateOverride ?: plan.deliveryDate.toString()) }
    var start by remember(plan.id) { mutableStateOf((plan.summaryStartOverride ?: plan.start).take(16)) }
    var finish by remember(plan.id) { mutableStateOf((plan.summaryFinishOverride ?: deliverySummary(plan).finish).take(16)) }
    var total by remember(plan.id) { mutableStateOf((plan.summaryTotalParcelOverride ?: plan.stops.size).toString()) }
    var delivered by remember(plan.id) { mutableStateOf((plan.summaryDeliveredOverride ?: deliverySummary(plan).delivered).toString()) }
    var hold by remember(plan.id) { mutableStateOf((plan.summaryOnHoldOverride ?: deliverySummary(plan).onHold).toString()) }
    var skipped by remember(plan.id) { mutableStateOf((plan.summarySkippedOverride ?: deliverySummary(plan).skipped).toString()) }
    var pending by remember(plan.id) { mutableStateOf((plan.summaryPendingOverride ?: deliverySummary(plan).pending).toString()) }
    var km by remember(plan.id) { mutableStateOf((plan.summaryTotalKmOverride ?: plan.totalKm).toString()) }
    var cash by remember(plan.id) { mutableStateOf(plan.cashOnHand) }
    var tax by remember(plan.id) { mutableStateOf(plan.tax) }
    var rate by remember(plan.id) { mutableStateOf(plan.exchangeRate) }
    var remark by remember(plan.id) { mutableStateOf(plan.remark) }
    LaunchedEffect(currentPlan,stopIndex) {
        try {
            val result=withContext(Dispatchers.IO) {
                val file=if(stopIndex==null) generateSummaryReportImage(context,currentPlan)
                    else generateSingleDeliveryReport(context,plan.stops[stopIndex],stopIndex)
                file to BitmapFactory.decodeFile(file.absolutePath)
            }
            report=result.first;bitmap=result.second
        } catch(e:kotlinx.coroutines.CancellationException){throw e}
        catch(_:Exception){error=true}
    }
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Column(Modifier.fillMaxSize().background(SGColors.Background).padding(12.dp)) {
            Text(if(stopIndex==null)"Delivery Report Summary" else "Delivery Report",
                color=PremiumGold,style=MaterialTheme.typography.titleMedium)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                bitmap?.let{Image(it.asImageBitmap(),"Historical report",Modifier.fillMaxWidth(),contentScale=ContentScale.FillWidth)}
                    ?: Text(if(error)"Could not generate old report." else "Preparing history report…",color=Color.White)
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick=onClose,modifier=Modifier.weight(0.8f)){Text("Close")}
                if (stopIndex == null) {
                    OutlinedButton(onClick={ editing = true }, enabled=!saving,
                        modifier=Modifier.weight(1.1f)){Text("Edit Summary")}
                }
                Button(onClick={
                    report?.let { file ->
                        try {
                            require(file.isFile && file.canRead() && file.length()>0L) {
                                "Historical report image is unavailable."
                            }
                            val send=singleDeliveryShareIntent(context,file)
                            if(stopIndex==null) {
                                // The saved historical summary's PNG is reused as displayed:
                                // do not re-open or mutate the completed delivery route.
                                shareFallback=openDefaultWhatsAppImageShare(
                                    context,send,"Share Historical Summary Report")
                            } else {
                                // Existing individual historical Delivery Report flow untouched.
                                context.startActivity(Intent.createChooser(send,"Share Historical Report"))
                            }
                        } catch(_:Exception) {
                            android.widget.Toast.makeText(context,
                                "The saved report could not be shared. Please try again.",
                                android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                },enabled=report!=null,modifier=Modifier.weight(1f)){Text("Share Report")}
            }
        }
    }
    if(editing && stopIndex==null) AlertDialog(
        onDismissRequest={editing=false}, title={Text("Edit Delivery Report Summary")},
        text={ Column(Modifier.heightIn(max=520.dp).verticalScroll(rememberScrollState()), verticalArrangement=Arrangement.spacedBy(6.dp)) {
            @Composable fun field(label:String,value:String,onChange:(String)->Unit){ OutlinedTextField(value,onChange,label={Text(label)},singleLine=true,modifier=Modifier.fillMaxWidth()) }
            field("Date (YYYY-MM-DD)",date){date=it}; field("Start (YYYY-MM-DDTHH:MM)",start){start=it}; field("Finish (YYYY-MM-DDTHH:MM)",finish){finish=it}
            field("Total Parcel",total){total=it}; field("Delivered",delivered){delivered=it}; field("On Hold",hold){hold=it}; field("Skipped",skipped){skipped=it}; field("Pending",pending){pending=it}; field("Total KM",km){km=it}; field("Cash on Hand (SGD)",cash){cash=it}; field("Tax (SGD)",tax){tax=it}; field("Rate",rate){rate=it}; field("Remark",remark){remark=it}
        } },
        confirmButton={Button(enabled=!saving,onClick={
            val counts=listOf(total,delivered,hold,skipped,pending).map { it.toIntOrNull() }
            val valid=runCatching { java.time.LocalDate.parse(date); java.time.LocalDateTime.parse(start); java.time.LocalDateTime.parse(finish) }.isSuccess && counts.all { it!=null && it>=0 } && counts.all { it!=null } && counts.drop(1).sumOf { it!! }==counts[0] && km.toDoubleOrNull()?.let { it>=0 && it.isFinite() }==true && normalizedCurrency(cash)!=null && normalizedCurrency(tax)!=null && normalizedExchangeRate(rate)!=null
            if(!valid){android.widget.Toast.makeText(context,"Check date, time, parcel totals and numeric values.",android.widget.Toast.LENGTH_LONG).show()} else {
                val updated=currentPlan.copy(summaryDateOverride=date,summaryStartOverride=start,summaryFinishOverride=finish,summaryTotalParcelOverride=counts[0],summaryDeliveredOverride=counts[1],summaryOnHoldOverride=counts[2],summarySkippedOverride=counts[3],summaryPendingOverride=counts[4],summaryTotalKmOverride=km.toDouble(),cashOnHand=normalizedCurrency(cash)!!,tax=normalizedCurrency(tax)!!,exchangeRate=normalizedExchangeRate(rate)!!,remark=remark.trim().take(1000),summarySavedAt=java.time.LocalDateTime.now().toString())
                saving=true; scope.launch { val ok=runCatching { onSaveSummary(updated) }.getOrDefault(false); saving=false; if(ok){currentPlan=updated;editing=false}else android.widget.Toast.makeText(context,"Could not save changes. Please try again.",android.widget.Toast.LENGTH_LONG).show() }
            }
        }){Text(if(saving)"Saving…" else "Save Changes")}}, dismissButton={TextButton(onClick={editing=false}){Text("Cancel")}}
    )
    shareFallback?.let { request ->
        WhatsAppImageShareFallbackDialog(request) { shareFallback=null }
    }
}
